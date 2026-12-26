#!/usr/bin/env python3
"""Attacks the running system with OWASP ZAP: SQL injection, scripts, paths, commands and about 110 other checks.

zap/scan.py [api|dashboard]. Needs the local system with a high rate limit, only ever on test data:
    RATE_LIMIT_PER_MINUTE=1000000 make up build services
    docker compose --profile dashboard up -d --build --wait dashboard

ZAP fills ids and texts with made-up values, which the API refuses with 400 before anything interesting happens. So the
scan gets the contracts with real ids and valid examples in them, and it fails if most answers are 400 anyway.
"""
import json
import os
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "k6"))
from prepare import GATEWAY, login, request  # noqa: E402

IMAGE = "finops-zap"  # from the Dockerfile in this folder
DASHBOARD = os.environ.get("DASHBOARD_URL", "http://localhost:5173")
OUT = ROOT / "zap" / "out"


def real_ids(token):
    get = lambda path: request("GET", f"{GATEWAY}/api/v1{path}", token)
    if not get("/runs?size=1")["content"]:
        request("POST", f"{GATEWAY}/api/v1/synthesize", token, {"format": "CSV", "size": 200, "seed": 1})
        while not get("/runs?size=1")["content"] or not get("/breaks?status=OPEN&size=1")["content"]:
            time.sleep(1)
    run = min((r for r in get("/runs?size=100")["content"] if r["open"] and r["matched"]), key=lambda r: r["open"] + r["matched"])
    items = get(f"/breaks?status=OPEN&runId={run['id']}&size=20")["content"]
    pending = get("/review/pending?size=1")["content"]
    return {
        "run": run["id"], "account": run["accountId"], "break": items[0]["id"], "transaction": items[0]["transactionId"],
        "logical": items[0]["logicalTransactionId"], "pair": [item["transactionId"] for item in items[:2]],
        "match": get(f"/runs/{run['id']}/matches?size=1")["content"][0]["id"],
        "review": pending[0]["id"] if pending else run["id"], "batch": get("/batches?size=1")["content"][0]["id"],
        "rules": get("/rules")}


def contract(ids):
    """The three contracts in one, with an example for every parameter and body."""
    merged = json.loads((ROOT / "contracts/openapi/gateway.json").read_text())
    for name in ("worker", "audit"):
        other = json.loads((ROOT / f"contracts/openapi/{name}.json").read_text())
        merged["paths"].update(other["paths"])
        merged["components"]["schemas"].update(other["components"]["schemas"])
    merged["servers"] = [{"url": GATEWAY}]

    kinds = {"runs": "run", "breaks": "break", "review": "review", "batches": "batch", "transactions": "transaction", "history": "logical"}
    values = {"matchId": ids["match"], "runId": ids["run"], "accountId": ids["account"], "page": 0, "size": 20, "status": "OPEN",
              "search": "a", "from": "2026-01-01", "to": "2026-12-31", "assignee": "somebody", "reason": "NO_CANDIDATE",
              "overdue": False, "asOf": "2026-12-01T00:00:00Z", "action": "CREATE", "entityType": "Account",
              "entityId": ids["account"], "actor": "somebody"}
    rules = ids["rules"][0] if isinstance(ids["rules"], list) else ids["rules"]
    rules = rules.get("rules", rules)
    text = {"note": "a note", "reason": "a reason"}
    bodies = {
        "/batches/initiate": {"filename": "a.csv", "sizeBytes": 100, "accountId": ids["account"], "side": "BANK"},
        # A new name for every scan: names of the one before would be refused, which looks like a reaction to an attack
        "/accounts": {"name": f"Scan {time.time():.0f}", "number": "1", "currency": "EUR"},
        "/draft/confirm": {"openingBalance": "0", "closingBalance": "1", "rows": [{"date": "2026-03-01", "amount": "1", "text": "a"}]},
        "/assign": {"assignee": "somebody", "dueDate": "2026-12-31"}, "/close": {"text": "a"}, "/comments": {"text": "a"},
        "/bulk-approve": {"minConfidence": 60, "note": "a"}, "/approve": text, "/reject": text, "/unmatch": text, "/sign-off": text,
        "/rules": {"basedOn": 1, "comment": "a", "rules": rules}, "/preview": {"runId": ids["run"], "rules": rules},
        "/runs": {"accountId": ids["account"], "from": "2026-03-01", "to": "2026-03-31"},
        "/matches": {"transactionIds": ids["pair"], "reason": "a"},
        "/corrections": {"amount": "1", "date": "2026-03-01", "reference": "a", "counterparty": "a", "reason": "a"}}
    for path, operations in merged["paths"].items():
        for operation in operations.values():
            for parameter in operation.get("parameters", []):
                name = parameter["name"]
                value = ids[kinds[path.split("/")[3]]] if name == "id" else values[name]
                if name == "status" and "batches" in path:
                    value = "IMPORTED"
                if name == "status" and "matches" in path:
                    value = "CONFIRMED"
                parameter["example"] = value
                parameter["schema"].pop("default", None)
            for media in operation.get("requestBody", {}).get("content", {}).values():
                media["example"] = next(body for end, body in bodies.items() if path.endswith(end))
                media["schema"] = {"type": "object", "example": media["example"]}
    return merged


def zap(script, target, name, header=None):
    command = ["docker", "run", "--network", "host", "--name", f"finops-zap-{name}", "-v", f"{OUT}:/zap/wrk:rw"]
    if header:
        command += ["-e", "ZAP_AUTH_HEADER_VALUE"]
    # Silent: only the rules in the image, nothing is downloaded
    command += [IMAGE, script, "-t", target, "-c", "rules.tsv", "-r", f"{name}.html", "-J", f"{name}.json", "-z", "-silent"]
    if script == "zap-api-scan.py":
        command += ["-f", "openapi"]
    result = subprocess.run(command, env=os.environ | {"ZAP_AUTH_HEADER_VALUE": header or ""}, capture_output=True, text=True)
    print("\n".join(line for line in result.stdout.splitlines() if not line.startswith("PASS")))
    if result.returncode:
        print(result.stderr, file=sys.stderr)
    subprocess.run(["docker", "container", "remove", f"finops-zap-{name}"], capture_output=True)
    return result.returncode


def answers():
    """How often the API gave which status code, from the metrics of the gateway."""
    counts = {}
    with urllib.request.urlopen(f"{GATEWAY}/actuator/prometheus") as response:
        for line in response.read().decode().splitlines():
            if line.startswith("http_server_requests_seconds_count") and "/actuator" not in line:
                status = line.split('status="')[1][:3]
                counts[status] = counts.get(status, 0) + float(line.rsplit(" ", 1)[1])
    return counts


def main():
    what = sys.argv[1:] or ["api", "dashboard"]
    subprocess.run(["docker", "build", "--quiet", "--tag", IMAGE, str(ROOT / "zap")], check=True)
    OUT.mkdir(exist_ok=True)
    OUT.chmod(0o777)  # ZAP runs as another user in its container
    (OUT / "rules.tsv").write_text((ROOT / "zap/rules.tsv").read_text())
    failed = False
    if "api" in what:
        token = login("finops", "finops-dashboard", "admin", "admin123")
        (OUT / "contract.json").write_text(json.dumps(contract(real_ids(token))))
        before = answers()
        failed |= zap("zap-api-scan.py", "contract.json", "api", f"Bearer {token}") != 0
        counts = {status: count - before.get(status, 0) for status, count in answers().items()}
        print("Answers by status code:", {status: int(count) for status, count in sorted(counts.items()) if count})
        refused = (counts.get("400", 0) + counts.get("401", 0) + counts.get("429", 0)) / sum(counts.values())
        errors = sum(count for status, count in counts.items() if status == "500")
        if refused > 0.8 or errors:
            print(f"{refused:.0%} of the requests were refused, {errors:.0f} ended in an internal error")
            failed = True
    if "dashboard" in what:
        failed |= zap("zap-baseline.py", DASHBOARD, "dashboard") != 0
    sys.exit(failed)


if __name__ == "__main__":
    main()
