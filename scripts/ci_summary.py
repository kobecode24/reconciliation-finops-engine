#!/usr/bin/env python3
"""The results of "mvn verify" for one module as a table: scripts/ci_summary.py api-gateway"""
import csv
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

target = Path(sys.argv[1], "target")
suites = [ET.parse(file).getroot() for file in sorted(target.glob("surefire-reports/TEST-*.xml"))]  # written by our own build
count = {name: sum(int(suite.get(name, 0)) for suite in suites) for name in ("tests", "failures", "errors", "skipped")}
seconds = sum(float(suite.get("time", "0").replace(",", "")) for suite in suites)

covered = missed = 0
report = target / "site/jacoco/jacoco.csv"
if report.exists():
    with report.open() as file:
        for row in csv.DictReader(file):
            covered += int(row["LINE_COVERED"])
            missed += int(row["LINE_MISSED"])
coverage = f"{covered / (covered + missed):.1%}" if covered + missed else "not measured"

print(f"### {sys.argv[1]}\n")
print("| Tests | Failed | Skipped | Seconds | Covered lines |\n|---|---|---|---|---|")
print(f"| {count['tests']} | {count['failures'] + count['errors']} | {count['skipped']} | {seconds:.0f} | {coverage} |\n")
for suite in suites:
    for case in suite.iter("testcase"):
        if case.find("failure") is not None or case.find("error") is not None:
            print(f"- **Failed:** `{case.get('classname')}.{case.get('name')}`")
