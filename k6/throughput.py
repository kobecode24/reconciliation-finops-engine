#!/usr/bin/env python3
"""How many transactions per second: imports a bank and a ledger file with real rows and matches them in one run.

    k6/throughput.py [rows of both sides together, default 100000]
    k6/throughput.py --generated [rows, default 2000000]

The rows are real on both sides: the largest accounts of samples/real-volume/tse/out, see samples/README.md. But they belong to different
owners and are put into one account here, because no single real one is that large. So the matches mean nothing, only the time does. How right
the matches are, account by account, is what samples/check.py measures. With more than about 100,000 real rows there are too many different
names to compare in one account. A run with a million rows needs generated ones (level 3), whose names are missing.

Needs the local system: make up build services
"""
import csv
import io
import itertools
import json
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

from prepare import GATEWAY, login, request

REAL = Path(__file__).resolve().parent.parent / "samples/real-volume/tse"
COLUMNS = ["row", "date", "amount", "counterparty", "reference"]
MAX_BYTES = 49_000_000  # the gateway takes 50 MB


def cases():
    if not list(REAL.glob("out/*/cases.json")):
        subprocess.run([sys.executable, str(REAL / "cases.py")], check=True)
    for path in sorted(REAL.glob("out/*/cases.json")):
        for case in json.loads(path.read_text())["cases"]:
            yield path.parent / case["folder"], case


def generated(rows):
    """One of ten rows has another date, one of a hundred has no partner. Amounts repeat, references do not."""
    rng = random.Random(1)
    bank, ledger = io.StringIO(), io.StringIO()
    for out in (bank, ledger):
        out.write("date,amount,reference\n")
    for i in range(rows // 2):
        day, amount = rng.randint(1, 28), rng.randint(100, 9_999_999)
        line = f"{amount // 100}.{amount % 100:02},R{i}\n"
        bank.write(f"2026-03-{day:02},{line}")
        ledger.write(f"2026-03-{min(28, day + (i % 10 == 0)):02},{line}" if i % 100 else f"2026-03-{day:02},1.00,X{i}\n")
    return {"BANK": [bank.getvalue().encode()], "ERP": [ledger.getvalue().encode()]}, rows // 2 * 2, "2026-03-01", "2026-03-31"


def files(limit):
    """@return for each side the contents of its files, the number of rows, and the first and the last day"""
    sides, rows, days = {"BANK": [], "ERP": []}, 0, []
    current = {}
    for folder, case in cases():
        if rows >= limit:
            break
        days += [case["from"], case["to"]]
        for side, name in (("BANK", "bank.csv"), ("ERP", "ledger.csv")):
            if side not in current or current[side].tell() > MAX_BYTES * 0.9:
                current[side] = io.StringIO()
                sides[side].append(current[side])
                csv.writer(current[side]).writerow(COLUMNS)
            with (folder / name).open(encoding="utf-8", newline="") as file:
                lines = list(csv.reader(file))[1:]
            csv.writer(current[side]).writerows(lines)
            rows += len(lines)
    return {side: [part.getvalue().encode() for part in parts] for side, parts in sides.items()}, rows, min(days), max(days)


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

    numbers = [int(value) for value in sys.argv[1:] if value.isdigit()]
    real = "--generated" not in sys.argv
    sides, rows, first, last = files(*numbers or [100_000]) if real else generated(*numbers or [2_000_000])
    account = api("POST", "/accounts", {"name": f"Throughput {time.time()}", "currency": "BRL"})["id"]
    start = time.time()
    batches = []
    for side, contents in sides.items():
        for number, content in enumerate(contents):
            ticket = api("POST", "/batches/initiate", {"filename": f"{side}-{number}.csv", "sizeBytes": len(content), "accountId": account, "side": side})
            urllib.request.urlopen(urllib.request.Request(ticket["presignedUrl"], content, method="PUT"))
            api("POST", f"/batches/{ticket['batchId']}/confirm")
            batches.append(ticket["batchId"])
    uploaded = time.time()
    for batch in batches:
        assert (state := wait(f"/batches/{batch}", ("IMPORTED", "FAILED")))["status"] == "IMPORTED", state
    imported = time.time()
    run = api("POST", "/runs", {"accountId": account, "from": first, "to": last})["id"]
    result = wait(f"/runs/{run}", ("COMPLETED", "AWAITING_REVIEW", "FAILED"))
    matched = time.time()
    print(json.dumps({
        "data": "real rows on both sides (level 1), several accounts in one" if real else "generated (level 3)",
        "rows": rows, "megabytes": round(sum(map(len, itertools.chain.from_iterable(sides.values()))) / 1e6),
        "upload_seconds": round(uploaded - start, 1), "import_seconds": round(imported - uploaded, 1),
        "import_rows_per_second": round(rows / (imported - uploaded)),
        "matching_seconds": round(matched - imported, 1), "matching_rows_per_second": round(rows / (matched - imported)),
        "total_rows_per_second": round(rows / (matched - uploaded)),
        "status": result["status"], "matched": result["matched"], "open": result["open"], "error": result.get("errorMessage")}, indent=1))


if __name__ == "__main__":
    main()
