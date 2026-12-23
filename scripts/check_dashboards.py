#!/usr/bin/env python3
"""Runs every query of the dashboards and alerts against Prometheus and lists those without data.

A dashboard with a wrong metric name looks fine and stays empty, which nobody notices. Run it while
the system is in use: scripts/check_dashboards.py [http://localhost:9090]
"""
import json
import sys
import urllib.parse
import urllib.request
from pathlib import Path

URL = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:9090"
JSON = Path(__file__).parent.parent / "monitoring/grafana/provisioning/dashboards/json"


def query(expression):
    expression = expression.replace("$__range", "1h").replace("$__rate_interval", "5m")
    url = f"{URL}/api/v1/query?" + urllib.parse.urlencode({"query": expression})
    try:
        with urllib.request.urlopen(url) as response:
            return len(json.load(response)["data"]["result"]), None
    except urllib.error.HTTPError as error:
        return 0, json.load(error)["error"]


def main():
    empty = broken = total = 0
    for file in sorted(JSON.glob("*.json")):
        for panel in json.loads(file.read_text())["panels"]:
            for target in panel.get("targets", []):
                total += 1
                results, error = query(target["expr"])
                if error:
                    broken += 1
                    print(f"BROKEN  {file.stem}: {panel['title']}: {error}")
                elif not results:
                    empty += 1
                    print(f"empty   {file.stem}: {panel['title']}: {target['expr'][:120]}")
    print(f"{total} queries, {broken} broken, {empty} without data")
    sys.exit(bool(broken))


if __name__ == "__main__":
    main()
