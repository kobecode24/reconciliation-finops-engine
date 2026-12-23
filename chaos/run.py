#!/usr/bin/env python3
"""Breaks one part of the cluster after the other while files are being processed, and checks that nothing is
lost or doubled. Results: docs/chaos-report.md

    chaos/run.py [worker kafka postgres network storage]

Needs the cluster of chaos/kind.yaml with "make cluster". Kills pods in the namespace finops only.
"""
import json
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

GATEWAY, KEYCLOAK, STORAGE = "http://localhost:18080/api/v1", "http://localhost:18081", "http://localhost:19000"
CONTEXT, NODE = "kind-finops", "finops-control-plane"
FILES, ROWS = 6, 20_000


def kubectl(*args, stdin=None):
    result = subprocess.run(["kubectl", "--context", CONTEXT, "-n", "finops", *args], input=stdin, capture_output=True, text=True)
    if result.returncode:
        raise RuntimeError(result.stderr)
    return result.stdout.strip()


def sql(query):
    return kubectl("exec", "postgres-0", "--", "psql", "-U", "finops", "-tAc", query)


def call(method, url, body=None, headers=None, retry=300):
    """Repeats what fails, as a user would. A changed Host header reaches the services under their name in the cluster."""
    for attempt in range(retry):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, body, headers or {}, method=method), timeout=10) as response:
                data = response.read()
                return json.loads(data) if data[:1] in (b"{", b"[") else data
        except urllib.error.HTTPError as error:
            if error.code < 500 and error.code != 404 or attempt == retry - 1:
                raise
        except (urllib.error.URLError, ConnectionError, TimeoutError):
            if attempt == retry - 1:
                raise
        time.sleep(1)


def token(user="maker"):
    form = urllib.parse.urlencode({"grant_type": "password", "client_id": "finops-dashboard", "username": user, "password": user + "123", "scope": "openid"})
    return call("POST", f"{KEYCLOAK}/realms/finops/protocol/openid-connect/token", form.encode(), {"Host": "keycloak:8080"})["access_token"]


class Client:
    def __init__(self):
        self.headers = {"Authorization": f"Bearer {token()}", "Content-Type": "application/json"}

    def post(self, path, body=None):
        return call("POST", GATEWAY + path, json.dumps(body or {}).encode(), self.headers)

    def get(self, path):
        return call("GET", GATEWAY + path, headers=self.headers)

    def upload(self, name, content, account):
        ticket = self.post("/batches/initiate", {"filename": name, "sizeBytes": len(content), "accountId": account, "side": "BANK"})
        address = urllib.parse.urlsplit(ticket["presignedUrl"])
        call("PUT", f"{STORAGE}{address.path}?{address.query}", content, {"Host": address.netloc}, retry=5)
        self.post(f"/batches/{ticket['batchId']}/confirm")
        return ticket["batchId"]


def statement(number):
    return ("date,amount,reference\n" + "\n".join(f"2026-03-{1 + i % 28:02},{i + 1}.{number:02},R{number}-{i}" for i in range(ROWS))).encode()


def process_files_while(break_it):
    """Uploads files, breaks something as soon as the first one is being processed, and waits for all."""
    client = Client()
    account = client.post("/accounts", {"name": f"Chaos {time.time():.0f}", "currency": "EUR"})["id"]
    batches = [client.upload(f"chaos-{i}.csv", statement(i), account) for i in range(FILES)]
    unfinished = sql(f"SELECT count(*) FROM reconciliation_batches WHERE account_id = '{account}' AND status <> 'IMPORTED'")
    broken = time.time()
    break_it()
    late = client.upload("chaos-late.csv", statement(FILES), account)  # does it still accept work?
    states = {}
    while len(states) < FILES + 1 and time.time() - broken < 600:
        for batch in [*batches, late]:
            state = client.get(f"/batches/{batch}")["status"]
            if state in ("IMPORTED", "FAILED"):
                states[batch] = state
        time.sleep(1)
    recovered = time.time() - broken
    audited = (f"SELECT count(DISTINCT entity_id) FROM audit_log WHERE event_type = 'BATCH_IMPORTED' AND entity_id IN "
               f"(SELECT id FROM reconciliation_batches WHERE account_id = '{account}')")
    while time.time() - broken < 900 and (int(sql(audited)) < len(states) or int(sql("SELECT count(*) FROM outbox_events"))):
        time.sleep(1)
    delivered = time.time() - broken
    where = f"batch_id IN (SELECT id FROM reconciliation_batches WHERE account_id = '{account}')"
    result = {
        "files unfinished when it broke": int(unfinished), "all files done after seconds": round(recovered),
        "all events delivered after seconds": round(delivered),
        "files imported": sum(state == "IMPORTED" for state in states.values()), "files": FILES + 1,
        "rows": int(sql(f"SELECT count(*) FROM transactions WHERE {where}")), "rows expected": (FILES + 1) * ROWS,
        "rows doubled": int(sql(f"SELECT count(*) - count(DISTINCT (batch_id, row_number)) FROM transactions WHERE {where}")),
        "files in the audit log": int(sql(audited)),
        "events left in the outbox": int(sql("SELECT count(*) FROM outbox_events")),
    }
    result["passed"] = (result["files imported"] == result["files"] == result["files in the audit log"]
                        and result["rows"] == result["rows expected"] and not result["rows doubled"] and not result["events left in the outbox"])
    return result


def wait_ready(kind, name):
    kubectl("rollout", "status", f"{kind}/{name}", "--timeout=300s")


def worker():
    """All workers die in the middle of the imports."""
    return process_files_while(lambda: kubectl("delete", "pod", "-l", "app=reconciliation-worker", "--force", "--grace-period=0"))


def kafka():
    """One of three brokers disappears and stays away until the work is done."""
    try:
        return process_files_while(lambda: (kubectl("scale", "statefulset/kafka", "--replicas=2"),
                                            kubectl("delete", "pod", "kafka-2", "--force", "--grace-period=0")))
    finally:
        kubectl("scale", "statefulset/kafka", "--replicas=3")
        wait_ready("statefulset", "kafka")


def postgres():
    """The database is killed. Its data is on a volume, as after a failover."""
    return process_files_while(lambda: kubectl("delete", "pod", "postgres-0", "--force", "--grace-period=0"))


def network():
    """The workers are cut off from everything for 40 seconds, but keep running."""
    def cut():
        # In the firewall of the node: a network policy would let open connections live
        addresses = kubectl("get", "pods", "-l", "app=reconciliation-worker", "-o", "jsonpath={.items[*].status.podIP}").split()
        rules = [[flag, address, "-j", "DROP"] for address in addresses for flag in ("-s", "-d")]
        firewall = lambda action, rule: subprocess.run(["docker", "exec", NODE, "iptables", action, "FORWARD", *rule], check=True)
        for rule in rules:
            firewall("-I", rule)
        try:
            time.sleep(35)
            probe = subprocess.run(["kubectl", "--context", CONTEXT, "-n", "finops", "exec", "deploy/reconciliation-worker", "--",
                                    "timeout", "5", "bash", "-c", "</dev/tcp/postgres/5432"], capture_output=True)
            assert probe.returncode != 0, "the workers still reach the database"
        finally:
            for rule in rules:
                firewall("-D", rule)
    return process_files_while(cut)


def storage():
    """The storage is full: uploads are refused, nothing half-finished is left, and it goes on when there is space."""
    client = Client()
    account = client.post("/accounts", {"name": f"Chaos {time.time():.0f}", "currency": "EUR"})["id"]
    before = client.upload("before.csv", statement(1), account)
    kubectl("exec", "minio-0", "--", "sh", "-c", "head -c 2000000000 /dev/zero > /data/filler 2>/dev/null; true")
    time.sleep(5)
    try:
        client.upload("refused.csv", statement(2), account)
        refused = None
    except urllib.error.HTTPError as error:
        refused = f"{error.code} {error.read().decode(errors='replace').split('<Code>')[-1].split('<')[0]}"
    kubectl("exec", "minio-0", "--", "rm", "/data/filler")
    time.sleep(5)
    after = client.upload("after.csv", statement(3), account)
    states = []
    for batch in (before, after):
        for _ in range(120):
            state = client.get(f"/batches/{batch}")["status"]
            if state in ("IMPORTED", "FAILED"):
                break
            time.sleep(1)
        states.append(state)
    count = int(sql(f"SELECT count(*) FROM reconciliation_batches WHERE account_id = '{account}'"))
    return {"upload to the full storage": refused, "files before and after": states, "files known": count,
            "passed": bool(refused) and states == ["IMPORTED"] * 2 and count == 2}


SCENARIOS = {function.__name__: function for function in (worker, kafka, postgres, network, storage)}


def main():
    failed = 0
    for name in sys.argv[1:] or SCENARIOS:
        print(f"{name}: {SCENARIOS[name].__doc__.splitlines()[0]}", flush=True)
        result = SCENARIOS[name]()
        failed += not result["passed"]
        print(json.dumps(result, indent=2), flush=True)
    sys.exit(failed)


if __name__ == "__main__":
    main()
