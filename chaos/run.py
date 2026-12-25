#!/usr/bin/env python3
"""Breaks one part of the cluster after the other while files are being processed, and checks that nothing is
lost or doubled. Results: docs/chaos-report.md

    chaos/run.py [worker kafka postgres machine network storage]

A failure has passed when nothing is lost and everything has healed afterwards, see not_healed() in cluster.py. One thing does
not heal alone, and the result says so if it happened, see build_diverged_copies_again().
Needs the cluster of "make cluster". Changes nothing outside of it.

The files are real: payments of the City of Chicago to organizations, from its books. There is only this one side, so they are
imported and not matched. The first time they are downloaded, see samples/real-volume/chicago.
"""
import csv
import functools
import io
import json
import pathlib
import subprocess
import sys
import time
import urllib.error
from decimal import Decimal

from cluster import BUILT_AGAIN, Client, kubectl, node_of, primary, sql, wait_until_healed

REAL = pathlib.Path(__file__).resolve().parent.parent / "samples/real-volume"
sys.path.insert(0, str(REAL))
from slices import Slices  # noqa: E402

FILES, ROWS = 6, 20_000


@functools.cache
def slices():
    source = REAL / "chicago"
    if not list(source.glob("out/rows-*.csv")):
        subprocess.run([sys.executable, str(source / "prepare.py")], check=True)
    return Slices(ROWS, source / "out")


def statement(number):
    """The same payments for the same number, and none of them in two files."""
    return slices().file(number)


def total(content):
    return sum(Decimal(row["amount"]) for row in csv.DictReader(io.StringIO(content.decode())))


def process_files_while(break_it):
    """Uploads files, breaks something as soon as the first one is being processed, and waits for all."""
    client = Client()
    account = client.post("/accounts", {"name": f"Chaos {time.time():.0f}", "currency": "USD"})["id"]
    batches = [client.upload(f"chaos-{i}.csv", statement(i), account, side="ERP") for i in range(FILES)]
    unfinished = sql(f"SELECT count(*) FROM reconciliation_batches WHERE account_id = '{account}' AND status <> 'IMPORTED'")
    broken = time.time()
    break_it()
    late = client.upload("chaos-late.csv", statement(FILES), account, side="ERP")  # does it still accept work?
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
        # Real payments can look the same, so every row has the number that it had in the download
        "rows doubled": int(sql(f"SELECT count(*) - count(DISTINCT raw_data->>'row') FROM transactions WHERE {where}")),
        "sum of the amounts": str(Decimal(sql(f"SELECT sum(amount) FROM transactions WHERE {where}")).quantize(Decimal("0.01"))),
        "sum expected": str(sum(total(statement(i)) for i in range(FILES + 1)).quantize(Decimal("0.01"))),
        "files in the audit log": int(sql(audited)),
        "events left in the outbox": int(sql("SELECT count(*) FROM outbox_events")),
    }
    result["passed"] = (result["files imported"] == result["files"] == result["files in the audit log"]
                        and result["rows"] == result["rows expected"] and not result["rows doubled"] and not result["events left in the outbox"]
                        and result["sum of the amounts"] == result["sum expected"])
    return result


def docker(*args):
    return subprocess.run(["docker", *args], check=True, capture_output=True, text=True).stdout.strip()


def kill(*selector):
    kubectl("delete", "pod", *selector, "--force", "--grace-period=0")


def worker():
    """All workers die in the middle of the imports."""
    return process_files_while(lambda: kill("-l", "app=reconciliation-worker"))


def kafka():
    """One of three Kafka brokers is killed."""
    return process_files_while(lambda: kill("finops-broker-2"))


def postgres():
    """The main copy of the database is killed, and another one takes over."""
    old = primary()
    result = process_files_while(lambda: kill(old))
    result["database moved"] = f"{old} -> {primary()}"
    return result


def machine():
    """A whole machine is switched off, the one with the main copy of the database, and stays off until the work is done."""
    old = primary()
    node = node_of(old)
    lost = kubectl("get", "pods", "-A", "--field-selector", f"spec.nodeName={node}", "-o", "name").splitlines()
    try:
        result = process_files_while(lambda: docker("stop", "-t", "0", node))
        result["machine"], result["pods that were on it"] = node, len(lost)
        result["database moved"] = f"{old} -> {primary()}"
        return result
    finally:
        docker("start", node)
        kubectl("wait", "--for=condition=Ready", f"node/{node}", "--timeout=300s")
        kubectl("wait", "--for=condition=Ready", "cluster/postgres", "--timeout=600s")


def network():
    """The workers are cut off from everything for 40 seconds, but keep running."""
    def cut():
        # In the firewall of the nodes: a network policy would let open connections live
        pods = kubectl("get", "pods", "-l", "app=reconciliation-worker", "-o",
                       'jsonpath={range .items[*]}{.spec.nodeName} {.status.podIP}{"\\n"}{end}').splitlines()
        rules = [(node, [flag, address, "-j", "DROP"]) for node, address in (pod.split() for pod in pods) for flag in ("-s", "-d")]
        for node, rule in rules:
            docker("exec", node, "iptables", "-I", "FORWARD", *rule)
        try:
            time.sleep(35)
            hits = sum(int(line.split()[0]) for node in {node for node, _ in rules}
                       for line in docker("exec", node, "iptables", "-nvxL", "FORWARD").splitlines()[2:] if "DROP" in line)
            assert hits, "nothing was held back, so the workers were not cut off"
        finally:
            for node, rule in rules:
                docker("exec", node, "iptables", "-D", "FORWARD", *rule)
    return process_files_while(cut)


def storage():
    """The storage is full: uploads are refused, nothing half-finished is left, and it goes on when there is space."""
    def limit(*command):
        kubectl("exec", "minio-0", "--", "sh", "-ec", 'mc alias set here http://minio:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD" >/dev/null; mc '
                + " ".join(command))
    client = Client()
    account = client.post("/accounts", {"name": f"Chaos {time.time():.0f}", "currency": "USD"})["id"]
    before = client.upload("before.csv", statement(1), account, side="ERP")
    client.wait_for(f"/batches/{before}", ("IMPORTED", "FAILED"))
    limit("quota set here/finops-batches --size 1KiB")
    time.sleep(2)
    try:
        client.upload("refused.csv", statement(2), account, side="ERP")
        refused = None
    except urllib.error.HTTPError as error:
        refused = f"{error.code} {error.read().decode(errors='replace').split('<Code>')[-1].split('<')[0]}"
    finally:
        limit("quota clear here/finops-batches")
    time.sleep(2)
    after = client.upload("after.csv", statement(3), account, side="ERP")
    states = [client.wait_for(f"/batches/{batch}", ("IMPORTED", "FAILED")) for batch in (before, after)]
    count = int(sql(f"SELECT count(*) FROM reconciliation_batches WHERE account_id = '{account}'"))
    return {"upload to the full storage": refused, "files before and after": states, "files known": count,
            "passed": bool(refused) and states == ["IMPORTED"] * 2 and count == 2}


SCENARIOS = {function.__name__: function for function in (worker, kafka, postgres, machine, network, storage)}


def main():
    failed = 0
    for name in sys.argv[1:] or SCENARIOS:
        print(f"{name}: {SCENARIOS[name].__doc__.splitlines()[0]}", flush=True)
        wait_until_healed()
        result = SCENARIOS[name]()
        result["everything healed, seconds later"] = wait_until_healed()
        if BUILT_AGAIN:
            result["copies of the database built again, which needs a person"] = list(BUILT_AGAIN)
            BUILT_AGAIN.clear()
        failed += not result["passed"]
        print(json.dumps(result, indent=2), flush=True)
    sys.exit(failed)


if __name__ == "__main__":
    main()
