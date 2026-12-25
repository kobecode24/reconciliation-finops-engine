#!/usr/bin/env python3
"""Reconciles real bank statements with the real books of the same organizations in a running system, and compares
every match with answers that the system does not see. Level 1, see README.md.

    python3 samples/check.py samples/real-pairs/tse                          # small, the files are in Git
    python3 samples/check.py samples/real-volume/tse/out --cases 500         # the 500 largest organizations
    python3 samples/check.py ... --hide-references                           # without the numbers on the bank statement

There are two answers. "Proven": the document number and the registration number of the company are the same on both sides,
so the two belong together. If the system takes a twin instead (same company, day and amount), that is right too: which of two
equal payments is which cannot matter. "Same company": only the registration number is the same, so the company is right, and it
can still be another payment. For some bookings the bank names nobody, there it is unknown who is right.
GATEWAY and KEYCLOAK name another system than the local one.
"""
import argparse
import csv
import json
import os
import pathlib
import random
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor

FILES = {"BANK": "bank.csv", "ERP": "ledger.csv"}

GATEWAY = os.environ.get("GATEWAY", "http://localhost:8080")
KEYCLOAK = os.environ.get("KEYCLOAK", "http://localhost:8180")
USER = "maker"


class Api:
    def __init__(self):
        self.login()

    def login(self):
        form = urllib.parse.urlencode({"grant_type": "password", "client_id": "finops-dashboard", "username": USER,
                                       "password": USER + "123", "scope": "openid"}).encode()
        address = f"{KEYCLOAK}/realms/finops/protocol/openid-connect/token"
        with urllib.request.urlopen(address, form) as response:
            self.token = json.load(response)["access_token"]
            self.renew_at = time.time() + 60

    def call(self, method, path, body=None):
        if time.time() > self.renew_at:
            self.login()
        request = urllib.request.Request(f"{GATEWAY}/api/v1{path}", json.dumps(body).encode() if body is not None else None,
                                         {"Authorization": f"Bearer {self.token}", "Content-Type": "application/json"}, method=method)
        try:
            with urllib.request.urlopen(request) as response:
                text = response.read()
                return json.loads(text) if text else None
        except urllib.error.HTTPError as error:
            if error.code != 429:
                raise
            time.sleep(int(error.headers["Retry-After"]))  # more requests in this minute than one user may send
            return self.call(method, path, body)

    def wait(self, path, states):
        while True:
            try:
                state = self.call("GET", path)
                if state["status"] in states:
                    return state
            except urllib.error.HTTPError as error:
                # 404: the worker has not heard of the file yet. The others: it starts again
                if error.code not in (404, 502, 503, 504):
                    raise
            time.sleep(1)


def upload(api, account, file, side):
    ticket = api.call("POST", "/batches/initiate",
                      {"filename": file.name, "sizeBytes": file.stat().st_size, "accountId": account, "side": side})
    with file.open("rb") as content:
        request = urllib.request.Request(ticket["presignedUrl"], content, {"Content-Length": str(file.stat().st_size)}, method="PUT")
        urllib.request.urlopen(request).close()
    api.call("POST", f"/batches/{ticket['batchId']}/confirm")
    return ticket["batchId"]


def read(path):
    with path.open(encoding="utf-8", newline="") as file:
        return list(csv.DictReader(file))


def without_references(path, folder):
    rows = read(path)
    copy = folder / f"{path.parent.name}-{path.name}"
    with copy.open("w", encoding="utf-8", newline="") as file:
        writer = csv.DictWriter(file, rows[0].keys(), lineterminator="\n")
        writer.writeheader()
        writer.writerows({**row, "reference": ""} for row in rows)
    return copy


def reconcile(api, folder, case, currency, hide, temporary):
    """@return the matches of the system as lists of (side, row), with the rule that found them"""
    files = {side: folder / case["folder"] / name for side, name in FILES.items()}
    name = f"{case['name']} {case['folder']} {time.strftime('%F %T')}{' without references' if hide else ''}"
    account = api.call("POST", "/accounts", {"name": name, "currency": currency})["id"]
    batches = [upload(api, account, without_references(file, temporary) if hide and side == "BANK" else file, side) for side, file in files.items()]
    for batch in batches:
        state = api.wait(f"/batches/{batch}", ("IMPORTED", "FAILED"))
        if state["status"] == "FAILED":
            raise SystemExit(f"{case['name']} was refused: {state.get('errorMessage')}")
    run = api.call("POST", "/runs", {"accountId": account, "from": case["from"], "to": case["to"]})["id"]
    state = api.wait(f"/runs/{run}", ("COMPLETED", "AWAITING_REVIEW", "FAILED"))
    if state["status"] == "FAILED":
        raise SystemExit(f"The run of {case['name']} failed: {state.get('errorMessage')}")

    # The system counts the rows of the file, the answers know them by their name
    rows = {side: [row["row"] for row in read(file)] for side, file in files.items()}
    matches, page = [], 0
    while True:
        answer = api.call("GET", f"/runs/{run}/matches?size=200&page={page}")
        matches += [{"rule": match["rule"], "model": match["model"], "discrepancy": match["discrepancy"],
                     "rows": [(member["side"], rows[member["side"]][member["rowNumber"] - 1]) for member in match["members"]]}
                    for match in answer["content"]]
        page += 1
        if page >= answer.get("page", answer)["totalPages"]:
            return matches


def judge(folder, case, matches):
    answers = {(row["side"], row["row"]): row for row in read(folder / case["folder"] / "answers.csv")}
    payments = {(side, row["row"]): (side, row["date"], row["amount"], answers[side, row["row"]]["partner"])
                for side, name in FILES.items() for row in read(folder / case["folder"] / name)}

    def twins(some, others):
        return Counter(map(payments.get, some)) == Counter(map(payments.get, others))
    proven = defaultdict(set)
    for key, row in answers.items():
        if row["proof"]:
            proven[row["proof"]].add(key)
    proven = {proof: rows for proof, rows in proven.items() if len({side for side, _ in rows}) == 2}

    count, rules, wrong = Counter(), defaultdict(Counter), []
    found = {}
    for match in matches:
        if match["rule"] == "AI":  # a suggestion is no match until a person has decided, so its rows are still open
            partners = {answers[row]["partner"] for row in match["rows"]}
            count.update(["suggestions", "suggested other company" if len(partners - {""}) > 1 else "suggested, company unknown" if "" in partners else "suggested same company"])
            continue
        partners = {answers[row]["partner"] for row in match["rows"]}
        company = "other company" if len(partners - {""}) > 1 else "company unknown" if "" in partners else "same company"
        rules[match["rule"]].update(["matches", company])
        if company == "other company":
            wrong.append({"case": case["name"], "rule": match["rule"], "why": company, "rows": match["rows"]})
        found.update(dict.fromkeys(match["rows"], match))
    for proof, rows in proven.items():
        groups = {id(found[row]): found[row] for row in rows if row in found}.values()
        together = [match for match in groups if len({side for side, _ in rows & set(match["rows"])}) == 2]
        if together:
            result = "right"
        elif any(twins(match["rows"], rows) for match in groups):
            result = "right"
            count["proven, a twin"] += 1
        elif any(side == "BANK" and (side, row) in found for side, row in rows):
            result = "wrong"
            wrong += [{"case": case["name"], "rule": match["rule"], "why": f"other payment than {proof}", "rows": match["rows"]} for match in groups]
        else:
            result = "open"
        count[f"proven {result}"] += 1
        for match in together[:1]:
            rules[match["rule"]]["proven right"] += 1
    count.update({"proven": len(proven)})
    for numbers in rules.values():
        count.update({name: numbers[name] for name in ("matches", "same company", "other company", "company unknown")})
    for side in FILES:
        rows = [row for row in answers if row[0] == side]
        count[f"{side} rows"] += len(rows)
        count[f"{side} open"] += sum(row not in found for row in rows)
    for match in matches:
        match["case"] = case["name"]
    return count, rules, wrong, [{"case": case["name"], "row": row} for row in answers if row not in found], matches


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("folder", type=pathlib.Path, help="folder with cases.json")
    parser.add_argument("--cases", type=int, help="only the largest ones")
    parser.add_argument("--hide-references", action="store_true", help="leave out the numbers on the bank statement")
    parser.add_argument("--at-once", type=int, default=8, help="reconciliations at the same time (default: %(default)s)")
    options = parser.parse_args()

    known = json.loads((options.folder / "cases.json").read_text())
    cases = known["cases"][:options.cases]
    out = pathlib.Path(__file__).parent / "out"
    out.mkdir(exist_ok=True)
    api = Api()
    start = time.time()

    def work(case):
        return judge(options.folder, case, reconcile(api, options.folder, case, known["currency"], options.hide_references, out))
    count, rules, wrong, still_open, found = Counter(), defaultdict(Counter), [], [], []
    with ThreadPoolExecutor(options.at_once) as pool:
        for part, by_rule, mistakes, rest, matches in pool.map(work, cases):
            count += part
            for rule, numbers in by_rule.items():
                rules[rule] += numbers
            wrong += mistakes
            still_open += rest
            found += matches
    seconds = time.time() - start

    def share(part, whole):
        return f"{part:,} of {whole:,} ({part / whole:.1%})" if whole else "0"
    print(f"{known['source']['name']}, level {known['level']}{', references hidden' if options.hide_references else ''}")
    print(f"{len(cases):,} reconciliations, {count['BANK rows'] + count['ERP rows']:,} rows, {seconds:.0f} s")
    print(f"Proven by a number:  right {share(count['proven right'], count['proven'])}, {count['proven, a twin']:,} of them with an equal twin, "
          f"wrong {count['proven wrong']:,}, open {count['proven open']:,}")
    print(f"All matches:         same company {share(count['same company'], count['same company'] + count['other company'])}, unknown for {count['company unknown']:,} more")
    print(f"Open:                bank {share(count['BANK open'], count['BANK rows'])}, ledger {share(count['ERP open'], count['ERP rows'])}")
    if count["suggestions"]:
        print(f"Suggestions:         {count['suggestions']:,} wait for a person and count as open. Same company in {count['suggested same company']:,}, another one in {count['suggested other company']:,}")
    for rule, numbers in sorted(rules.items()):
        print(f"  {rule:20} {numbers['matches']:>8,} matches, another company in {numbers['other company']:,}")
    generator = random.Random(7)
    result = {"source": known["source"], "level": known["level"], "cases": len(cases), "references hidden": options.hide_references, "seconds": round(seconds),
              "count": dict(count), "rules": rules, "wrong": wrong, "matches, 200 of them": generator.sample(found, min(200, len(found))),
              "open, 100 of them": generator.sample(still_open, min(100, len(still_open)))}
    (out / f"check{'-hidden' if options.hide_references else ''}.json").write_text(json.dumps(result, indent=1) + "\n")


if __name__ == "__main__":
    main()
