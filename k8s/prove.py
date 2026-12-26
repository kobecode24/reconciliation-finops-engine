#!/usr/bin/env python3
"""Shows that each promise of the platform holds, in the running cluster of "make cluster".

    k8s/prove.py [merge rights canary images mesh network worker scale restore]

Changes go through the Git server of the cluster, as pull requests, and are taken back at the end. What
happens if a part or a whole machine dies: chaos/run.py. Results: k8s/README.md
"""
import base64
import json
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path[:0] = [str(ROOT / "chaos"), str(ROOT / "k8s/platform")]

import access  # noqa: E402
from cluster import API, GIT, UNTRUSTED, Client, call, kubectl, primary, real_payments, secret, sql, status  # noqa: E402

SETTINGS = "k8s/overlays/local/finops/kustomization.yaml"
GATEWAY = "k8s/services/api-gateway.yaml"
RIGHTS = "opa/rights.yaml"


class Git:
    """The Git server inside of the cluster."""

    def __init__(self):
        login = base64.b64encode(f"finops:{secret('gitea', 'admin', 'password')}".encode()).decode()
        self.headers = {"Authorization": f"Basic {login}", "Content-Type": "application/json"}

    def ask(self, method, path, body=None):
        # What changes something is not repeated: if only the answer was late, the branch is already there
        patience = {} if method == "GET" else {"retry": 1, "timeout": 120}
        return call(method, f"{GIT}/api/v1/repos/finops/finops{path}", json.dumps(body).encode() if body else None, self.headers, **patience)

    def read(self, path):
        file = self.ask("GET", f"/contents/{path}?ref=main")
        return base64.b64decode(file["content"]).decode(), file["sha"]

    def merge(self, title, path, change):
        """A pull request with one changed file, merged at once. Returns the time of the merge."""
        text, sha = self.read(path)
        new = change(text)
        assert new != text, f"nothing to change in {path}"
        branch = f"change-{time.time():.0f}"
        self.ask("PUT", f"/contents/{path}", {"message": title, "sha": sha, "branch": "main", "new_branch": branch,
                                              "content": base64.b64encode(new.encode()).decode()})
        number = self.ask("POST", "/pulls", {"title": title, "head": branch, "base": "main"})["number"]
        self.ask("POST", f"/pulls/{number}/merge", {"Do": "merge", "delete_branch_after_merge": True})
        return time.time()


def wait(what, check, seconds=600):
    end = time.time() + seconds
    while time.time() < end:
        result = check()
        if result:
            return result
        time.sleep(1)
    raise TimeoutError(f"waited {seconds} s for {what}")


def pods(app):
    names = kubectl("get", "pods", "-l", f"app={app}", "--field-selector=status.phase=Running", "-o", "jsonpath={.items[*].metadata.name}")
    return sorted(names.split())


def rollout(field):
    return kubectl("get", "rollout", "api-gateway", "-o", f"jsonpath={{.status.{field}}}")


def merge():
    """6.4 A merge is running in the cluster by itself, and a change by hand is put back."""
    git = Git()
    replicas = lambda: kubectl("get", "deployment", "dashboard", "-o", "jsonpath={.status.readyReplicas}")
    before = replicas()
    merged = git.merge("Three dashboards", "k8s/services/dashboard.yaml", lambda text: text.replace("replicas: 2", "replicas: 3"))
    try:
        wait("three dashboards", lambda: replicas() == "3")
        live = time.time() - merged
        kubectl("scale", "deployment/dashboard", "--replicas=1")
        by_hand = time.time()
        wait("the change to be put back", lambda: kubectl("get", "deployment", "dashboard", "-o", "jsonpath={.spec.replicas}") == "3")
        return {"running after seconds": round(live), "change by hand put back after seconds": round(time.time() - by_hand),
                "passed": before == "2"}
    finally:
        git.merge("Two dashboards", "k8s/services/dashboard.yaml", lambda text: text.replace("replicas: 3", "replicas: 2"))


def raw(path):
    """The status for a path that is sent exactly as it is, or "page" for the dashboard, which everybody may load."""
    secure = UNTRUSTED.wrap_socket(socket.create_connection(("127.0.0.1", 8443), 10), server_hostname="finops.localhost")
    with secure:
        secure.sendall(f"GET {path} HTTP/1.1\r\nHost: finops.localhost:8443\r\nConnection: close\r\n\r\n".encode())
        answer = b"".join(iter(lambda: secure.recv(65536), b"")).decode(errors="replace")
    return "page" if "<title>FinOps" in answer else int(answer.split()[1])


def rights():
    """6.8 A change of the rights blocks a call without a release, and no pod restarts."""
    git, client = Git(), Client("auditor")
    ask = lambda: status("GET", f"{API}/runs", client.headers)
    before, running = ask(), {app: pods(app) for app in ("opa", "api-gateway", "reconciliation-api")}
    # Ways to write the same address, without signing in
    detours = ["//api/v1/runs", "/./api/v1/runs", "/x/../api/v1/runs", "/%61pi/v1/runs", "/API/v1/runs", "/api//v1/runs"]
    past_the_rules = [path for path in detours if raw(path) not in (401, 404, "page")]
    line = "  # Everybody in an organization sees"
    blocked = '  - { path: "/api/v1/runs{,/**}", methods: [GET], roles: [admin] } # only for the proof\n'
    merged = git.merge("Only admins see runs", RIGHTS, lambda text: text.replace(line, blocked + line))
    try:
        wait("the call to be refused", lambda: ask() == 403)
        seconds = time.time() - merged
    finally:
        git.merge("Everybody sees runs again", RIGHTS, lambda text: text.replace(blocked, ""))
    same = running == {app: pods(app) for app in running}
    wait("the call to work again", lambda: ask() == 200)
    return {"before": before, "after": 403, "refused after seconds": round(seconds), "no pod restarted": same,
            "ways around the rules": past_the_rules, "passed": before == 200 and same and not past_the_rules}


def canary():
    """6.5 A bad version gets a part of the traffic, is measured, and goes away alone."""
    git = Git()
    answers, running = Counter(), True

    def use(client):  # slower than the limit of 600 calls a minute for each user
        while running:
            if time.time() > client.until:
                client.renew()
            answers[status("GET", f"{API}/accounts", client.headers)] += 1
            time.sleep(0.15)

    good = rollout("stableRS")
    users = [threading.Thread(target=use, args=(Client(name),)) for name in ("maker", "checker", "auditor")]
    for user in users:
        user.start()
    # Starts and says that it is healthy, but reaches no other service
    bad = "            - { name: WORKER_BASE_URL, value: http://nowhere:8081 }\n"
    place = "            - { name: SPRING_PROFILES_ACTIVE, value: prod }\n"
    merged = git.merge("A bad version", GATEWAY, lambda text: text.replace(place, place + bad, 1))
    try:
        wait("the new version", lambda: rollout("currentPodHash") != good and rollout("canary.weights.canary.weight") not in ("", "0"))
        started, most = time.time(), 0

        def gone():
            nonlocal most
            most = max(most, int(rollout("canary.weights.canary.weight") or 0))
            return rollout("abort") == "true"
        wait("the rollback", gone)
        seconds = time.time() - started
        time.sleep(5)
        at_rollback = Counter(answers)
        time.sleep(20)
        later = answers - at_rollback
    finally:
        running = False
        for user in users:
            user.join()
        git.merge("The good version", GATEWAY, lambda text: text.replace(bad, ""))
        wait("the good version", lambda: rollout("phase") == "Healthy" and rollout("currentPodHash") == good)
    failed = sum(count for code, count in answers.items() if code != 200)
    failed_later = sum(count for code, count in later.items() if code != 200)
    return {"seconds from merge to first traffic": round(started - merged), "highest share of the traffic in percent": most,
            "taken back after seconds": round(seconds), "answers": dict(answers), "failed calls": failed,
            "failed calls after the rollback": failed_later, "still the good version": rollout("stableRS") == good,
            "passed": failed > 0 and not failed_later and rollout("stableRS") == good and most < 100}


POD = """
apiVersion: v1
kind: Pod
metadata: {{ name: {name}, namespace: {namespace}, labels: {{ app: {name} }} }}
spec:
  securityContext: {{ runAsNonRoot: true, runAsUser: 1000, seccompProfile: {{ type: RuntimeDefault }} }}
  containers:
    - name: main
      image: {image}
      command: [sleep, "3600"]
      resources: {{ requests: {{ cpu: 1m, memory: 1Mi }} }}
      securityContext: {{ allowPrivilegeEscalation: false, capabilities: {{ drop: [ALL] }} }}
"""


def images():
    """6.9 Only images that we have signed can start in our namespace."""
    def start(image):
        answer = kubectl("apply", "--dry-run=server", "-f", "-", stdin=POD.format(name="proof", namespace="finops", image=image), check=False)
        return "starts" if answer.returncode == 0 else answer.stderr.split("failed: ")[-1].split(";")[0].strip()
    signed = kubectl("get", "deployment", "dashboard", "-o", "jsonpath={.spec.template.spec.containers[0].image}")
    # The same image with one more label is another image, and nobody signed that one
    subprocess.run(["docker", "build", "-q", "-t", "localhost:5001/finops/dashboard:unsigned", "-"], check=True, capture_output=True,
                   input=b"FROM localhost:5001/finops/dashboard:local\nLABEL changed=yes\n")
    pushed = subprocess.run(["docker", "push", "localhost:5001/finops/dashboard:unsigned"], check=True, capture_output=True, text=True).stdout
    unsigned = "finops-registry:5000/finops/dashboard@sha256:" + pushed.split("sha256:")[-1][:64]
    result = {"signed": start(signed), "changed and not signed": start(unsigned), "from somewhere else": start("docker.io/library/busybox:1.37"),
              "without a fixed version": start("docker.io/library/redis:latest")}
    # The same for a pod that is already running: another image, and a container for debugging next to it
    pod = pods("dashboard")[0]

    def change(kind, image):
        container = {"image": image, "name": "dashboard" if kind == "containers" else "proof",
                     "securityContext": {"allowPrivilegeEscalation": False, "capabilities": {"drop": ["ALL"]}}}
        if kind == "containers":
            del container["securityContext"]  # cannot be changed any more
        answer = kubectl("patch", "pod", pod, "--dry-run=server", "-p", json.dumps({"spec": {kind: [container]}}),
                         *(["--subresource=ephemeralcontainers"] if kind == "ephemeralContainers" else []), check=False)
        return "allowed" if answer.returncode == 0 else answer.stderr.split("failed: ")[-1].split(";")[0].strip()
    running = {"signed container for debugging": change("ephemeralContainers", signed),
               "running pod gets a not signed image": change("containers", unsigned),
               "not signed container for debugging": change("ephemeralContainers", unsigned)}
    label = kubectl("label", "pod", pod, "proof=yes", "--dry-run=server", check=False).returncode == 0
    return {**result, **running, "a new label is no problem": label,
            "passed": [answer in ("starts", "allowed") for answer in (*result.values(), *running.values())] == [True, *[False] * 3, True, False, False] and label}


# What a service answers if one speaks to it at all. The first byte is enough
TALK = {"postgres-rw:5432": r"\0\0\0\010\004\322\026\057", "redis:6379": r"PING\r\n",
        **dict.fromkeys(("api-gateway:8080", "reconciliation-api:8081", "audit-service:8083", "notification-service:8082", "dashboard:8080", "keycloak-service:8080", "minio:9000", "synthetic-api:8000", "mailpit:8025", "temporal-ui:8080"), r"GET / HTTP/1.0\r\n\r\n")}
NAMES = {"postgres-rw": "postgres", "keycloak-service": "keycloak"}


def answers(source, address, text, namespace="finops"):
    host, port = address.split(":")
    script = (f"printf '{text}' > /tmp/ask; if command -v nc >/dev/null; then (cat /tmp/ask; sleep 2) | nc -w 3 {host} {port};"
              f" else exec 3<>/dev/tcp/{host}/{port} && cat /tmp/ask >&3 && timeout 3 cat <&3; fi 2>/dev/null | head -c 1 | wc -c")
    shell = "bash" if source.startswith("reconcilia") else "sh"  # their image has no nc
    return kubectl("exec", source, "--", shell, "-c", script, namespace=namespace, check=False).stdout.strip() == "1"


def network():
    """6.7 Everybody reaches exactly what is in the table (access.py). Notification does not reach the database."""
    sources = ["api-gateway", "reconciliation-api", "reconciliation-worker", "audit-service", "notification-service", "dashboard", "mailpit"]
    open_, refused, wrong = 0, 0, []
    results = {}

    def check(source):
        pod = pods(source)[0]
        for address, text in TALK.items():
            results[source, address] = answers(pod, address, text)
    threads = [threading.Thread(target=check, args=(source,)) for source in sources]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    for (source, address), reached in results.items():
        host, port = address.split(":")
        allowed = source in access.CALLS[NAMES.get(host, host)].get(int(port), [])
        if reached != allowed:  # a busy machine can be slow to answer
            reached = answers(pods(source)[0], address, TALK[address])
        open_, refused = open_ + reached, refused + (not reached)
        if reached != allowed:
            wrong.append(f"{source} -> {address}: {'reached' if reached else 'not reached'}")
    return {"connections tried": len(results), "open": open_, "refused": refused, "not as in the table": wrong,
            "notification reaches the database": results["notification-service", "postgres-rw:5432"],
            "passed": not wrong and not results["notification-service", "postgres-rw:5432"]}


def mesh():
    """6.6 Plain traffic is refused, from another namespace and with our network rules switched off."""
    name = "proof-outside"
    kubectl("create", "namespace", name, check=False)
    kubectl("apply", "-f", "-", stdin=POD.format(name="stranger", namespace=name, image="docker.io/library/busybox:1.37"), namespace=name)
    # Lets everything through at the level of addresses, so that only the mesh is left to refuse. Argo CD leaves it alone
    kubectl("apply", "-f", "-", stdin="""
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata: { name: proof-open-door }
spec: { podSelector: {}, policyTypes: [Ingress], ingress: [{}] }
""")
    try:
        kubectl("wait", "--for=condition=Ready", "pod/stranger", "--timeout=180s", namespace=name)
        time.sleep(3)
        reached = [address for address, text in TALK.items()
                   if answers("stranger", address.replace(":", ".finops:"), text, name)]
        # Counter-check: with a certificate of the mesh and the right name the same database answers
        inside = answers(pods("audit-service")[0], "postgres-rw:5432", TALK["postgres-rw:5432"])
    finally:
        kubectl("delete", "networkpolicy", "proof-open-door")
        kubectl("delete", "namespace", name, "--wait=false")
    return {"services tried without encryption": len(TALK), "answered": reached, "with encryption the database answers": inside,
            "passed": not reached and inside}


def worker():
    """6.10 A run waits for its review while an incompatible version of the workflow is released, and still finishes."""
    maker, checker = Client(), Client("checker")
    version = lambda: kubectl("get", "workerdeployment", "reconciliation-worker", "-o", "jsonpath={.status.currentVersion.buildID}")

    def start_run(name):
        account = maker.post("/accounts", {"name": f"{name} {time.time():.0f}", "currency": "EUR"})["id"]
        # The amounts differ, so somebody has to decide
        for side, amount in (("BANK", "100.00"), ("ERP", "150.00")):
            batch = maker.upload(f"{side}.csv", f"date,amount,reference\n2026-03-01,{amount},INV-4711\n".encode(), account, side)
            maker.wait_for(f"/batches/{batch}", ("IMPORTED",))
        run = maker.post("/runs", {"accountId": account, "from": "2026-03-01", "to": "2026-03-31"})["id"]
        maker.wait_for(f"/runs/{run}", ("AWAITING_REVIEW",))
        return run

    def finish(run):
        for proposal in checker.get(f"/review/pending?runId={run}&size=10")["content"]:
            checker.post(f"/review/{proposal['id']}/approve", {"note": "Agreed with the supplier"})
        return maker.wait_for(f"/runs/{run}", ("COMPLETED", "FAILED"))

    old, waiting = version(), start_run("Open review")
    with tempfile.TemporaryDirectory() as copy:
        subprocess.run(f"git ls-files -co --exclude-standard | tar c -T - 2>/dev/null | tar x -C {copy}", shell=True, cwd=ROOT, check=True)
        patch = ROOT / "reconciliation-worker/src/test/resources/workflow/incompatible-change.patch"
        subprocess.run(["patch", "-p1", "-s", "-i", str(patch)], cwd=copy, check=True)
        released = release("reconciliation-worker", copy)
    git = Git()
    merged = git.merge("Another workflow", SETTINGS, lambda text: replace_digest(text, "reconciliation-worker", released))
    try:
        wait("the new version of the worker", lambda: version() not in ("", old), 900)
        seconds, both = time.time() - merged, len({pod.rsplit("-", 2)[0] for pod in pods("reconciliation-worker")})
        states = finish(waiting), finish(start_run("After the release"))
        wait("the old version to have no work left", lambda: "Drained" in kubectl(
            "get", "workerdeployment", "reconciliation-worker", "-o", "jsonpath={.status.deprecatedVersions[*].status}"))
    finally:
        original = next(line.split()[1] for line in (ROOT / "k8s/cluster/.local/images").read_text().splitlines() if line.startswith("reconciliation-worker "))
        git.merge("The workflow as before", SETTINGS, lambda text: replace_digest(text, "reconciliation-worker", original))
    return {"new version current after seconds": round(seconds), "versions at the same time": both, "open review": states[0],
            "new run": states[1], "old version without work": True, "passed": both >= 2 and states == ("COMPLETED", "COMPLETED")}


def replace_digest(text, image, digest):
    lines = [line.rsplit("digest: ", 1)[0] + f"digest: {digest} }}" if f"name: finops/{image}," in line else line for line in text.split("\n")]
    return "\n".join(lines)


def release(image, folder):
    """Builds and signs an image from another folder, with the functions of cluster.sh."""
    script = f'cd "{ROOT}"; SOURCE="{folder}" k8s/cluster.sh image {image}'
    return subprocess.run(["bash", "-c", script], check=True, capture_output=True, text=True).stdout.split()[-1]


def scale():
    """More work brings more workers, on several machines."""
    client = Client()
    rows, files = 20_000, 40
    source, content = real_payments(files, rows)
    account = client.post("/accounts", {"name": f"Scale {time.time():.0f}", "currency": source["currency"]})["id"]
    before = len(pods("reconciliation-worker"))
    batches = [client.upload(f"scale-{n}.csv", content[n], account, side=source["side"], start=False) for n in range(files)]
    done, most, nodes, curve, start = 0, before, 1, [], time.time()
    for batch in batches:  # one after the other as they arrive, two workers would nearly keep up
        client.start(batch)
    while done < files and time.time() - start < 900:
        done = int(sql(f"SELECT count(*) FROM reconciliation_batches WHERE account_id = '{account}' AND status IN ('IMPORTED', 'FAILED')"))
        running = pods("reconciliation-worker")
        if len(running) > most:
            most = len(running)
            nodes = len(set(kubectl("get", "pods", "-l", "app=reconciliation-worker", "-o", "jsonpath={.items[*].spec.nodeName}").split()))
        curve.append((round(time.time() - start), len(running), done))
        time.sleep(3)
    imported = int(sql(f"SELECT count(*) FROM reconciliation_batches WHERE account_id = '{account}' AND status = 'IMPORTED'"))
    return {"data": f"real rows, only the side {source['side']}: {source['name']}",
            "files": len(batches), "imported": imported, "rows": files * rows, "seconds": round(time.time() - start), "workers before": before,
            "most workers": most, "on machines": nodes, "seconds, workers, files done": curve[:: max(1, len(curve) // 12)],
            "passed": imported == files and most > before and nodes > 1}


RESTORED = """
apiVersion: postgresql.cnpg.io/v1
kind: Cluster
metadata: {{ name: postgres-restored }}
spec:
  instances: 1
  imageName: {image}
  storage: {{ size: 5Gi }}
  resources: {{ requests: {{ cpu: 100m, memory: 256Mi }}, limits: {{ memory: 1Gi }} }}
  postgresql: {{ parameters: {{ max_connections: "250" }} }}
  bootstrap: {{ recovery: {{ source: before, recoveryTarget: {{ targetTime: "{moment}" }} }} }}
  externalClusters:
    - name: before
      plugin: {{ name: barman-cloud.cloudnative-pg.io, parameters: {{ barmanObjectName: backups, serverName: postgres }} }}
"""


def restore():
    """The database as it was before a mistake, from the backup in the file storage."""
    count = "SELECT count(*) FROM transactions"
    sql("DROP TABLE IF EXISTS proof; CREATE TABLE proof AS SELECT 'precious' AS text")
    before = sql(count)
    time.sleep(2)
    moment = sql("SELECT to_char(now() AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.MS') || '+00'")
    time.sleep(2)
    sql("DROP TABLE proof")
    sql("SELECT 1")
    kubectl("exec", primary(), "-c", "postgres", "--", "psql", "-c", "SELECT pg_switch_wal()")
    started = time.time()
    image = kubectl("get", "cluster", "postgres", "-o", "jsonpath={.spec.imageName}")
    manifest = RESTORED.format(moment=moment, image=image)
    rule = network_rule_for_restore()
    kubectl("apply", "-f", "-", stdin=rule + "---" + manifest)
    try:
        wait("the restored database", lambda: kubectl("get", "cluster", "postgres-restored", "-o", "jsonpath={.status.phase}") == "Cluster in healthy state", 1200)
        seconds = time.time() - started
        ask = lambda query: kubectl("exec", "postgres-restored-1", "-c", "postgres", "--", "psql", "finops", "-tAc", query)
        text, after = ask("SELECT text FROM proof"), ask(count)
    finally:
        kubectl("delete", "-f", "-", stdin=rule + "---" + manifest, check=False)
    return {"table that was deleted by mistake": text, "transactions before": before, "transactions restored": after,
            "ready after seconds": round(seconds), "passed": text == "precious" and before == after}


def network_rule_for_restore():
    return """
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata: { name: postgres-restored }
spec:
  podSelector: { matchLabels: { cnpg.io/cluster: postgres-restored } }
  policyTypes: [Ingress, Egress]
  ingress: [{}]
  egress: [{}]
---
apiVersion: security.istio.io/v1
kind: AuthorizationPolicy
metadata: { name: postgres-restored }
spec:
  selector: { matchLabels: { cnpg.io/cluster: postgres-restored } }
  action: ALLOW
  rules: [{ from: [{ source: { principals: [cluster.local/ns/cnpg-system/sa/cnpg-manager] } }] }]
---
apiVersion: security.istio.io/v1
kind: AuthorizationPolicy
metadata: { name: minio-for-restore }
spec:
  selector: { matchLabels: { app: minio } }
  action: ALLOW
  rules: [{ from: [{ source: { principals: [cluster.local/ns/finops/sa/postgres-restored] } }], to: [{ operation: { ports: ["9000"] } }] }]
---
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata: { name: minio-for-restore }
spec:
  podSelector: { matchLabels: { app: minio } }
  policyTypes: [Ingress]
  ingress: [{ from: [{ podSelector: { matchLabels: { cnpg.io/cluster: postgres-restored } } }] }]
"""


PROOFS = {function.__name__: function for function in (merge, rights, canary, images, mesh, network, worker, scale, restore)}


def main():
    signal.signal(signal.SIGTERM, lambda *_: sys.exit("stopped"))  # so that the changes are taken back
    failed = 0
    for name in sys.argv[1:] or PROOFS:
        print(f"{name}: {PROOFS[name].__doc__.splitlines()[0]}", flush=True)
        result = PROOFS[name]()
        failed += not result["passed"]
        print(json.dumps(result, indent=2), flush=True)
    sys.exit(failed)


if __name__ == "__main__":
    main()
