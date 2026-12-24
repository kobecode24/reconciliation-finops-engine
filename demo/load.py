#!/usr/bin/env python3
"""Fills the demo with the work of two months, through the same API as the dashboard.

The user "maker" uploads the files and starts the runs, "checker" decides. All names are invented or
well-known suppliers, and all dates are counted back from today, so the demo never looks old.

The demo starts it by itself. It also fills any other installation that has the users of the project and no data yet:

    demo/load.py --url https://finops.localhost:8443 --login https://login.finops.localhost:8443/realms/finops --insecure
"""
import argparse
import http.client
import json
import os
import ssl
import sys
import time
import urllib.parse
from datetime import date, timedelta
from decimal import Decimal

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
TLS = ssl.create_default_context()
if OPTIONS.insecure:
    TLS.check_hostname, TLS.verify_mode = False, ssl.CERT_NONE
# The demo has a client for this script. Elsewhere the one of the dashboard allows it too
SECRET = os.getenv("LOADER_SECRET")
CLIENT = {"client_id": "demo-loader", "client_secret": SECRET} if SECRET else {"client_id": "finops-dashboard"}

ACCOUNT = "Operating account EUR"
LAST_ACCOUNT = "Globex account GBP"

# Days ago, amount, name on the bank statement, reference or text on it,
#   and the ledger items that belong to it: days ago, amount, name, reference
FIRST_MONTH = [
    (56, "4820.50", "NORTHWIND TRADERS", "INV-20101", [(58, "4820.50", "Northwind Traders", "INV-20101")]),
    (55, "-1260.00", "HANSEN SHIPPING", "RE-7714", [(57, "-1260.00", "Hansen Shipping", "RE-7714")]),
    (52, "2310.75", "SILVERLINE GLASS", "INV-20104", [(54, "2310.75", "Silverline Glass", "INV-20104")]),
    (50, "-89.90", "CLEARPATH TELECOM", "RE-7716", [(51, "-89.90", "Clearpath Telecom", "RE-7716")]),
    (47, "-3150.00", "PAYMENT ALPINE RENT", None, [(48, "-3150.00", "Alpine Rent GmbH", "RE-7718")]),
    (45, "6700.00", "KINGSWAY MOTORS", None, [(49, "2500.00", "Kingsway Motors", "INV-20107"),
                                              (47, "2700.00", "Kingsway Motors", "INV-20109"),
                                              (46, "1500.00", "Kingsway Motors", "INV-20110")]),
    # Too small to ask the model, so a person decides
    (43, "-47.80", "SQ *BLB 4471", None, [(44, "-47.80", "Riverside Catering", "RE-7721")]),
    (40, "-2199.00", "BKR MCHNBAU", None, [(42, "-2199.00", "Becker Maschinenbau", "RE-7723")]),
    (38, "1975.00", "OSPREY AVIATION", "INV-20112", [(39, "1975.00", "Osprey Aviation", "INV-20112")]),
    (33, "-14.90", "ACCOUNT FEE", None, []),
    (None, None, None, None, [(41, "-752.00", "Bright Office", "RE-7722"), (41, "-2180.00", "Weber Haustechnik", "RE-7724")]),
]
SECOND_MONTH = [
    (27, "5240.00", "NORTHWIND TRADERS", "INV-20118", [(29, "5240.00", "Northwind Traders", "INV-20118")]),
    (26, "-1310.00", "HANSEN SHIPPING", "RE-7731", [(28, "-1310.00", "Hansen Shipping", "RE-7731")]),
    (25, "1884.30", "SILVERLINE GLASS", "INV-20119", [(26, "1884.30", "Silverline Glass", "INV-20119")]),
    (24, "3420.00", "TRIDENT MARINE", "INV-20121", [(25, "3420.00", "Trident Marine", "INV-20121")]),
    (22, "-89.90", "CLEARPATH TELECOM", "RE-7733", [(23, "-89.90", "Clearpath Telecom", "RE-7733")]),
    (21, "912.60", "OSPREY AVIATION", "INV-20122", [(23, "912.60", "Osprey Aviation", "INV-20122")]),
    (20, "-3150.00", "PAYMENT ALPINE RENT", None, [(21, "-3150.00", "Alpine Rent GmbH", "RE-7735")]),
    # One payment for three invoices
    (18, "8450.00", "KINGSWAY MOTORS", None, [(24, "3100.00", "Kingsway Motors", "INV-20123"),
                                              (22, "2850.00", "Kingsway Motors", "INV-20124"),
                                              (20, "2500.00", "Kingsway Motors", "INV-20125")]),
    # The bank kept a fee
    (17, "2597.50", "TANAKA PRECISION", None, [(18, "2600.00", "Tanaka Precision", "INV-20126")]),
    # Paid 100 less than invoiced
    (16, "1450.00", "REDWOOD STAFFING", "INV-20127", [(19, "1550.00", "Redwood Staffing", "INV-20127")]),
    # The name says nothing, but in the first month a person decided who it is
    (15, "-698.40", "SQ *BLB 5210", None, [(16, "-698.40", "Riverside Catering", "RE-7738")]),
    # Only the model can tell who VW LEASING and MTRPLTN OFC SPLY are
    (13, "-486.20", "VW LEASING", None, [(14, "-486.20", "Volkswagen Financial Services", "RE-7740")]),
    (11, "-1480.00", "LH 2204418873", None, [(13, "-1480.00", "Deutsche Lufthansa", "RE-7741")]),
    (9, "-329.95", "MTRPLTN OFC SPLY", None, [(10, "-329.95", "Metropolitan Office Supply", "RE-7743")]),
    # The model must not guess
    (8, "-1125.00", "CORVUS ANALYTICS", None, []),
    # Something is wrong, a person has to ask
    (6, "2040.00", "VOSS PUMPEN", None, [(7, "2400.00", "Voss Pumpen", "INV-20131")]),
    (4, "775.00", "ALPHA SERVICES", None, [(12, "750.00", "Omega Holding", "INV-20129")]),
    (None, None, None, None, [(12, "-1140.00", "Gomez Jardineria", "RE-7742"), (10, "-340.00", "Bluebird Travel", "RE-7744"),
                              (5, "3999.00", "Halcyon Labs", "INV-20133")]),
]
GLOBEX = [
    (20, "1200.00", "FERNCLIFF INDUSTRIES", "GX-3001", [(21, "1200.00", "Ferncliff Industries", "GX-3001")]),
    (12, "-640.00", "PEMBERTON LEGAL", "GX-3002", [(14, "-640.00", "Pemberton Legal", "GX-3002")]),
    (5, "310.00", "LARKSPUR INTERIORS", None, []),
]


def password(name: str) -> str:
    return os.getenv(name.upper().replace("-", "_") + "_PASSWORD") or f"{name}123"


def day(ago: int) -> date:
    return date.today() - timedelta(days=ago)


def connection(url: urllib.parse.SplitResult) -> http.client.HTTPConnection:
    if OPTIONS.connect:
        return http.client.HTTPConnection(OPTIONS.connect, timeout=60)
    # Browsers know the names below .localhost, Python does not
    host = "127.0.0.1" if url.hostname.endswith(".localhost") else url.hostname
    if url.scheme == "http":
        return http.client.HTTPConnection(host, url.port, timeout=60)
    secure = http.client.HTTPSConnection(host, url.port or 443, timeout=60, context=TLS)
    plain = http.client.HTTPConnection(host, url.port or 443, timeout=60)
    plain.connect()
    secure.sock = TLS.wrap_socket(plain.sock, server_hostname=url.hostname)  # the server chooses by this name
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


def mt940(rows: list, currency: str, opening: Decimal) -> tuple[str, Decimal]:
    def balance(tag: str, when: date, amount: Decimal) -> str:
        return f":{tag}:{'D' if amount < 0 else 'C'}{when:%y%m%d}{currency}{abs(amount):.2f}".replace(".", ",")

    payments = [row for row in rows if row[0] is not None]
    lines = [":20:DEMO", ":25:100200300", ":28C:1/1", balance("60F", day(payments[0][0]), opening)]
    closing = opening
    for ago, amount, name, reference, _ in payments:
        value = Decimal(amount)
        closing += value
        lines += [f":61:{day(ago):%y%m%d}{'D' if value < 0 else 'C'}{abs(value):.2f}NTRF{reference or 'NONREF'}".replace(".", ","),
                  f":86:/NAME/{name}/"]
    lines += [balance("62F", day(payments[-1][0]), closing), ""]
    return "\r\n".join(lines), closing


def ledger(rows: list) -> str:
    items = sorted((item for row in rows for item in row[4]), key=lambda item: (-item[0], item[3]))
    return "\n".join(["reference,date,amount,counterparty",
                      *(f"{reference},{day(ago)},{amount},{name}" for ago, amount, name, reference in items), ""])


def upload(user: User, account: str, side: str, name: str, content: str) -> None:
    data = content.encode()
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


def reconcile(user: User, account: str, start: int, end: int) -> dict:
    run = user.post("/runs", {"accountId": account, "from": str(day(start)), "to": str(day(end))})
    result = wait("matching", lambda: finished(user, run["id"]))
    print(f"  {user.name} started a run: {result['matched']} matched, {result['pending']} to decide, {result['open']} open")
    return result


def finished(user: User, run: str) -> dict | None:
    result = user.get(f"/runs/{run}")
    if result["status"] == "FAILED":
        sys.exit(f"The run failed: {result['errorMessage']}")
    return result if result["status"] in ("AWAITING_REVIEW", "COMPLETED") else None


def decide(checker: User, run: str, names: tuple, note: str) -> None:
    for match in checker.get(f"/review/pending?runId={run}&size=100")["content"]:
        name = next((member["counterparty"] for member in match["members"] if member["side"] == "BANK"), None)
        if name in names:
            checker.post(f"/review/{match['id']}/approve", {"note": note})
            print(f"  {checker.name} approved {name}")


def open_item(user: User, run: str, name: str) -> dict:
    return next(item for item in user.get(f"/breaks?runId={run}&size=200")["content"] if item["counterparty"] == name)


def propose(user: User, run: str, bank: str, booked: str, reason: str) -> None:
    pair = [open_item(user, run, name)["transactionId"] for name in (bank, booked)]
    user.post(f"/runs/{run}/matches", {"transactionIds": pair, "reason": reason})
    print(f"  {user.name} matched {bank} with {booked} by hand")


def acme() -> None:
    maker, checker = User("maker"), User("checker")
    account = maker.post("/accounts", {"name": ACCOUNT, "number": "100200300", "currency": "EUR"})["id"]
    statement, balance = mt940(FIRST_MONTH, "EUR", Decimal("25000.00"))
    upload(maker, account, "BANK", f"statement-{day(32):%Y-%m-%d}.sta", statement)
    upload(maker, account, "ERP", f"ledger-{day(32):%Y-%m-%d}.csv", ledger(FIRST_MONTH))
    first = reconcile(maker, account, 59, 31)["id"]
    propose(maker, first, "SQ *BLB 4471", "Riverside Catering", "Card reader of the caterer, see the receipt")
    decide(checker, first, ("SQ *BLB 4471", "BKR MCHNBAU"), "Same supplier, checked with the invoice")
    checker.post(f"/breaks/{open_item(checker, first, 'ACCOUNT FEE')['id']}/close", {"text": "Fee of the bank, booked to 4970"})
    wait("end of the first run", lambda: maker.get(f"/runs/{first}")["status"] == "COMPLETED")
    checker.post(f"/runs/{first}/sign-off", {"note": "Two supplier invoices are still unpaid, the rest is settled"})
    print(f"  {checker.name} signed off the first run")

    statement, _ = mt940(SECOND_MONTH, "EUR", balance)
    upload(maker, account, "BANK", f"statement-{day(2):%Y-%m-%d}.sta", statement)
    upload(maker, account, "ERP", f"ledger-{day(2):%Y-%m-%d}.csv", ledger(SECOND_MONTH))
    second = reconcile(maker, account, 30, 1)["id"]
    decide(checker, second, ("VW LEASING",), "Rent of the delivery van, see the contract")

    maker_id = next(user["id"] for user in maker.get("/users") if user["email"].startswith("maker@"))
    missing = open_item(maker, second, "VOSS PUMPEN")
    maker.post(f"/breaks/{missing['id']}/assign", {"assignee": maker_id, "dueDate": str(day(-5))})
    maker.post(f"/breaks/{missing['id']}/comments", {"text": "Customer paid 360.00 less than invoiced. Asked them for the reason."})
    checker.post(f"/breaks/{missing['id']}/comments", {"text": "They claim a broken pump. Wait for the credit note."})
    propose(maker, second, "ALPHA SERVICES", "Omega Holding", "Omega pays through its subsidiary Alpha, 25.00 is a reminder fee")
    print(f"  {maker.name} asked about an open item")


def globex() -> None:
    maker = User("globex-maker")
    account = maker.post("/accounts", {"name": LAST_ACCOUNT, "number": "400500600", "currency": "GBP"})["id"]
    statement, _ = mt940(GLOBEX, "GBP", Decimal("5000.00"))
    upload(maker, account, "BANK", "globex-statement.sta", statement)
    upload(maker, account, "ERP", "globex-ledger.csv", ledger(GLOBEX))
    reconcile(maker, account, 30, 1)


def names_of_accounts(user: str) -> list:
    return [account["name"] for account in User(user).get("/accounts")]


if LAST_ACCOUNT in names_of_accounts("globex-maker"):
    print("  The sample data is already there")
elif ACCOUNT in names_of_accounts("maker"):
    sys.exit("Loading the sample data was interrupted. Remove the data and start again: make demo-down demo")
else:
    acme()
    globex()
