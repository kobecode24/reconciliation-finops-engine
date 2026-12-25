#!/usr/bin/env python3
"""Imports the files of prepare.py into a running system and measures rows, seconds and memory.

    python3 samples/real-volume/import.py samples/real-volume/<name>/out

It imports only, it reconciles nothing. The memory is the largest resident size of the worker that Linux
has noted (VmHWM), so start the services again before a run that should count.
"""
import argparse
import json
import pathlib
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "samples"))
from reconcile import Api, upload  # noqa: E402


def worker_memory():
    """Megabytes, or None if the worker does not run on this machine with scripts/services.sh."""
    try:
        pid = (ROOT / "logs" / "reconciliation-worker.pid").read_text().strip()
        status = pathlib.Path(f"/proc/{pid}/status").read_text()
        return int(status.split("VmHWM:")[1].split()[0]) // 1024
    except (OSError, IndexError):
        return None


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("folder", type=pathlib.Path)
    parser.add_argument("--side", choices=("BANK", "ERP"), help="default: what source.json says")
    parser.add_argument("--currency", help="default: what source.json says")
    options = parser.parse_args()
    source = options.folder / "source.json"
    facts = json.loads(source.read_text(encoding="utf-8")) if source.exists() else {}
    side, currency = options.side or facts.get("side", "BANK"), options.currency or facts.get("currency", "EUR")
    files = sorted(options.folder.glob("*.csv"))
    if not files:
        sys.exit(f"No CSV files in {options.folder}")
    expected = [sum(1 for _ in file.open("rb")) - 1 for file in files]  # prepare.py writes one line for each row

    api = Api()
    account = api.call("POST", "/accounts", {"name": f"Real volume {time.strftime('%F %T')}", "currency": currency})["id"]
    start = time.time()
    batches = [upload(api, account, file, side) for file in files]
    uploaded = time.time()
    states = [api.wait(f"/batches/{batch}", ("IMPORTED", "FAILED")) for batch in batches]
    done = time.time()

    wrong = False
    for file, rows, state in zip(files, expected, states):
        problem = state.get("errorMessage") if state["status"] == "FAILED" else None
        found = 0 if problem else state["totalRecords"]
        wrong |= found != rows
        print(f"{'ok   ' if found == rows else 'WRONG'} {file.name}: {found:,} of {rows:,} rows" + (f", refused: {problem}" if problem else ""))
    print(json.dumps({"files": len(files), "rows": sum(expected), "megabytes": round(sum(f.stat().st_size for f in files) / 1e6),
                      "upload_seconds": round(uploaded - start, 1), "import_seconds": round(done - uploaded, 1),
                      "worker_memory_mb": worker_memory()}))
    sys.exit(wrong)


if __name__ == "__main__":
    main()
