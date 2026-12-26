#!/usr/bin/env python3
"""Fills the demo with real payments of three accounts, through the same API as the dashboard.

The files are real on both sides, see samples/real-pairs/tse: what the bank reported, and what the owner of the account declared.
The user "maker" uploads them and starts the runs, "checker" decides. Both know something that the system does not: the registration
number of every company. So they decide rightly, and every note is true.

The demo starts it by itself. It also fills any other installation that has the users of the project and no data yet:

    demo/load.py --url https://finops.localhost:8443 --login https://login.finops.localhost:8443/realms/finops --insecure
"""
import argparse
import csv
import http.client
import json
import os
import ssl
import sys
import time
import urllib.parse
from collections import defaultdict
from datetime import date, timedelta
from decimal import Decimal
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("--url", default=os.getenv("ORIGIN"), help="address of the dashboard")
parser.add_argument("--login", help="address of the realm, normally <url>/auth/realms/finops")
parser.add_argument("--connect", help="host:port that is really called, for a container that cannot reach the public address")
parser.add_argument("--insecure", action="store_true", help="accept certificates that nobody trusts")
OPTIONS = parser.parse_args()
if not OPTIONS.url:
    parser.error("--url is missing")
URL = OPTIONS.url.rstrip("/")
LOGIN = (OPTIONS.login or f"{URL}/auth/realms/finops").rstrip("/")
# The demo has a client for this script. Elsewhere the one of the dashboard allows it too
SECRET = os.getenv("LOADER_SECRET")
CLIENT = {"client_id": "demo-loader", "client_secret": SECRET} if SECRET else {"client_id": "finops-dashboard"}

SAMPLES = Path(os.getenv("SAMPLES") or Path(__file__).resolve().parent.parent / "samples/real-pairs/tse")
KNOWN = json.loads((SAMPLES / "cases.json").read_text())
FIRST_MONTH, SECOND_MONTH, SECOND_ACCOUNT, OTHER_COMPANY = KNOWN["cases"][:4]


def password(name: str) -> str:
    return os.getenv(name.upper().replace("-", "_") + "_PASSWORD") or f"{name}123"


def connection(url: urllib.parse.SplitResult) -> http.client.HTTPConnection:
    if OPTIONS.connect:
        return http.client.HTTPConnection(OPTIONS.connect, timeout=60)
    # Browsers know the names below .localhost, Python does not
    host = "127.0.0.1" if url.hostname.endswith(".localhost") else url.hostname
    if url.scheme == "http":
        return http.client.HTTPConnection(host, url.port, timeout=60)
    tls = ssl.create_default_context()
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    if OPTIONS.insecure:
        tls.check_hostname, tls.verify_mode = False, ssl.CERT_NONE
    secure = http.client.HTTPSConnection(host, url.port or 443, timeout=60, context=tls)
    plain = http.client.HTTPConnection(host, url.port or 443, timeout=60)
    plain.connect()
    secure.sock = tls.wrap_socket(plain.sock, server_hostname=url.hostname)  # the server chooses by this name
    return secure


def send(method: str, address: str, body: bytes | None = None, headers: dict | None = None) -> bytes:
    url = urllib.parse.urlsplit(address)
    forwarded = {"X-Forwarded-Proto": url.scheme} if OPTIONS.connect else {}
    server = connection(url)
    server.request(method, url.path + (f"?{url.query}" if url.query else ""), body, {"Host": url.netloc, **forwarded, **(headers or {})})
    response = server.getresponse()
    content = response.read()
    server.close()
    if response.status >= 300:
        raise RuntimeError(f"{method} {url.netloc}{url.path}: {response.status} {content.decode(errors='replace')[:500]}")
    return content


class User:
    def __init__(self, name: str) -> None:
        self.name = name
        form = {"grant_type": "password", **CLIENT, "username": name, "password": password(name), "scope": "openid"}
        token = json.loads(send("POST", f"{LOGIN}/protocol/openid-connect/token",
                                urllib.parse.urlencode(form).encode(), {"Content-Type": "application/x-www-form-urlencoded"}))
        self.headers = {"Authorization": f"Bearer {token['access_token']}", "Content-Type": "application/json"}

    def get(self, path: str):
        return json.loads(send("GET", f"{URL}/api/v1{path}", headers=self.headers))

    def post(self, path: str, body: dict | None = None):
        content = send("POST", f"{URL}/api/v1{path}", json.dumps(body or {}).encode(), self.headers)
        return json.loads(content) if content else None


def wait(what: str, ready, seconds: int = 180):
    for _ in range(seconds):
        result = ready()
        if result:
            return result
        time.sleep(1)
    sys.exit(f"Gave up after {seconds} seconds: {what}")


class Case:
    """One month: the files, and what is known about each row but not told to the system."""

    def __init__(self, case: dict) -> None:
        self.case = case
        self.period = case["from"][:7]
        with (SAMPLES / case["folder"] / "answers.csv").open(encoding="utf-8", newline="") as file:
            self.answers = {(row["side"], int(row["row"])): row for row in csv.DictReader(file)}

    def same_company(self, match: dict) -> bool:
        return len({self.answers[member["side"], member["rowNumber"]]["partner"] for member in match["members"]}) == 1


def upload(user: User, account: str, side: str, name: str, data: bytes) -> str:
    ticket = user.post("/batches/initiate", {"filename": name, "sizeBytes": len(data), "accountId": account, "side": side})
    send("PUT", ticket["presignedUrl"], data)
    user.post(f"/batches/{ticket['batchId']}/confirm")

    def imported():
        # The worker knows the file as soon as it has read the message
        batch = next((b for b in user.get("/batches?size=50")["content"] if b["id"] == ticket["batchId"]), {})
        if batch.get("status") == "FAILED":
            sys.exit(f"{name}: {batch['errorMessage']}")
        return batch.get("status") == "IMPORTED"
    wait(f"import of {name}", imported)
    print(f"  {user.name} uploaded {name}")
    return ticket["batchId"]


def reconcile(user: User, account: str, month: Case) -> str:
    folder = SAMPLES / month.case["folder"]
    upload(user, account, "BANK", f"bank-{month.period}.csv", (folder / "bank.csv").read_bytes())
    upload(user, account, "ERP", f"ledger-{month.period}.csv", (folder / "ledger.csv").read_bytes())
    run = user.post("/runs", {"accountId": account, "from": month.case["from"], "to": month.case["to"]})
    result = wait("matching", lambda: finished(user, run["id"]))
    print(f"  {user.name} started a run: {result['matched']} matched, {result['pending']} to decide, {result['open']} open")
    return run["id"]


def finished(user: User, run: str) -> dict | None:
    result = user.get(f"/runs/{run}")
    if result["status"] == "FAILED":
        sys.exit(f"The run failed: {result['errorMessage']}")
    return result if result["status"] in ("AWAITING_REVIEW", "COMPLETED") else None


def decide(checker: User, run: str, month: Case, keep_suggestions: bool = False) -> None:
    """Approves what belongs to the same company and rejects the rest."""
    for match in checker.get(f"/review/pending?runId={run}&size=100")["content"]:
        if keep_suggestions and match["model"]:
            continue
        name = next(member["counterparty"] for member in match["members"] if member["side"] == "BANK")
        if month.same_company(match):
            checker.post(f"/review/{match['id']}/approve", {"note": "The registration number is the same on both sides"})
            print(f"  {checker.name} approved {name}")
        else:
            checker.post(f"/review/{match['id']}/reject", {"note": "Two companies, the registration numbers are different"})
            print(f"  {checker.name} rejected {name}")


def open_items(user: User, run: str) -> list:
    items, page = [], 0
    while True:
        answer = user.get(f"/breaks?runId={run}&size=100&page={page}")
        items += answer["content"]
        page += 1
        if page >= answer.get("page", answer)["totalPages"]:
            return items


def match_by_hand(user: User, run: str, month: Case, count: int) -> None:
    """What the rules did not dare to match, although the document number and the company are the same."""
    together = defaultdict(list)
    for item in open_items(user, run):
        together[month.answers[item["side"], item["rowNumber"]]["proof"]].append(item)
    together.pop("", None)
    proven = [items for items in together.values() if {item["side"] for item in items} == {"BANK", "ERP"}]
    for items in proven[:count]:
        difference = sum(Decimal(item["amount"]) * (1 if item["side"] == "BANK" else -1) for item in items)
        reason = "Same document number and same registration number" + (f". The bank and the ledger differ by {abs(difference):,.2f}" if difference else "")
        user.post(f"/runs/{run}/matches", {"transactionIds": [item["transactionId"] for item in items], "reason": reason})
        print(f"  {user.name} matched {items[0]['counterparty']} by hand")


def new_account(user: User, case: dict) -> str:
    return user.post("/accounts", {"name": case["name"], "currency": KNOWN["currency"]})["id"]


def acme() -> None:
    maker, checker = User("maker"), User("checker")
    account = new_account(maker, FIRST_MONTH)
    month = Case(FIRST_MONTH)
    first = reconcile(maker, account, month)
    match_by_hand(maker, first, month, 2)
    decide(checker, first, month)
    wait("end of the first run", lambda: maker.get(f"/runs/{first}")["status"] == "COMPLETED")
    left = open_items(checker, first)
    if left:
        checker.post(f"/breaks/{left[0]['id']}/close", {"text": "Nothing on the other side in this month"})
    checker.post(f"/runs/{first}/sign-off", {"note": f"{len(left)} items have nothing on the other side in this month, the rest is settled"})
    print(f"  {checker.name} signed off the first run")

    month = Case(SECOND_MONTH)
    second = reconcile(maker, account, month)
    decide(checker, second, month, keep_suggestions=True)
    match_by_hand(maker, second, month, 1)
    left = open_items(maker, second)
    if left:
        largest = max(left, key=lambda item: abs(Decimal(item["amount"])))
        maker_id = next(user["id"] for user in maker.get("/users") if user["email"].startswith("maker@"))
        maker.post(f"/breaks/{largest['id']}/assign", {"assignee": maker_id, "dueDate": str(date.today() + timedelta(days=5))})
        maker.post(f"/breaks/{largest['id']}/comments", {"text": "Only on one side in this month. Is it in the next one?"})
        checker.post(f"/breaks/{largest['id']}/comments", {"text": "Please look there first, then ask."})
        print(f"  {maker.name} asked about an open item")

    # Here suggestions of the AI wait for a second person, right and wrong ones
    reconcile(maker, new_account(maker, SECOND_ACCOUNT), Case(SECOND_ACCOUNT))


def globex() -> None:
    maker = User("globex-maker")
    reconcile(maker, new_account(maker, OTHER_COMPANY), Case(OTHER_COMPANY))


def names_of_accounts(user: str) -> list:
    return [account["name"] for account in User(user).get("/accounts")]


if OTHER_COMPANY["name"] in names_of_accounts("globex-maker"):
    print("  The sample data is already there")
elif FIRST_MONTH["name"] in names_of_accounts("maker"):
    sys.exit("Loading the sample data was interrupted. Remove the data and start again: make demo-down demo")
else:
    acme()
    globex()
