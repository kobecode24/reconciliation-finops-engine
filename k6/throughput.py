#!/usr/bin/env python3
"""How many transactions per second: imports a bank and a ledger file and matches them.

k6/throughput.py [rows per file, default 1000000]. Needs the local system: make up build services
"""
import io
import json
import random
import sys
import time

from prepare import GATEWAY, login, request
import urllib.error
import urllib.request

ROWS = int(sys.argv[1]) if len(sys.argv) > 1 else 1_000_000


def files():
    """One of ten rows has another date, one of a hundred has no partner. Amounts repeat, references do not."""
    rng = random.Random(1)
    bank, ledger = io.StringIO(), io.StringIO()
    for out in (bank, ledger):
        out.write("date,amount,reference\n")
    for i in range(ROWS):
        day, amount = rng.randint(1, 28), rng.randint(100, 9_999_999)
        line = f"{amount // 100}.{amount % 100:02},R{i}\n"
        bank.write(f"2026-03-{day:02},{line}")
        ledger.write(f"2026-03-{min(28, day + (i % 10 == 0)):02},{line}" if i % 100 else f"2026-03-{day:02},1.00,X{i}\n")
    return bank.getvalue().encode(), ledger.getvalue().encode()


def main():
    token = login("finops", "finops-dashboard", "maker", "maker123")
    api = lambda method, path, body=None: request(method, f"{GATEWAY}/api/v1{path}", token, body)

    def wait(path, states):
        while True:
            try:
                if (state := api("GET", path))["status"] in states:
                    return state
            except urllib.error.HTTPError as error:
                if error.code != 404:  # the worker has not heard of the file yet
                    raise
            time.sleep(0.25)

    bank, ledger = files()
    account = api("POST", "/accounts", {"name": f"Throughput {time.time()}", "currency": "EUR"})["id"]
    start = time.time()
    batches = []
    for side, content in (("BANK", bank), ("ERP", ledger)):
        ticket = api("POST", "/batches/initiate", {"filename": f"{side}.csv", "sizeBytes": len(content), "accountId": account, "side": side})
        urllib.request.urlopen(urllib.request.Request(ticket["presignedUrl"], content, method="PUT"))
        api("POST", f"/batches/{ticket['batchId']}/confirm")
        batches.append(ticket["batchId"])
    uploaded = time.time()
    for batch in batches:
        assert (state := wait(f"/batches/{batch}", ("IMPORTED", "FAILED")))["status"] == "IMPORTED", state
    imported = time.time()
    run = api("POST", "/runs", {"accountId": account, "from": "2026-03-01", "to": "2026-03-31"})["id"]
    result = wait(f"/runs/{run}", ("COMPLETED", "AWAITING_REVIEW", "FAILED"))
    matched = time.time()
    print(json.dumps({
        "rows": 2 * ROWS, "megabytes": round((len(bank) + len(ledger)) / 1e6),
        "upload_seconds": round(uploaded - start, 1), "import_seconds": round(imported - uploaded, 1),
        "import_rows_per_second": round(2 * ROWS / (imported - uploaded)),
        "matching_seconds": round(matched - imported, 1), "matching_rows_per_second": round(2 * ROWS / (matched - imported)),
        "total_rows_per_second": round(2 * ROWS / (matched - uploaded)),
        "status": result["status"], "matched": result["matched"], "open": result["open"], "error": result.get("errorMessage")}, indent=1))


if __name__ == "__main__":
    main()
