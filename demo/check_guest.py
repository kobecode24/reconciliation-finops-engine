#!/usr/bin/env python3
"""Tries everything a guest of the public demo must not be able to do. Every line has to say "refused".

    demo/check_guest.py https://demo.example.com        --insecure for a name that ends with .localhost

It signs in like a browser does, with the password that is shown to everybody. It needs no secret.
"""
import base64
import hashlib
import http.cookiejar
import json
import re
import secrets
import socket
import ssl
import sys
import urllib.error
import urllib.parse
import urllib.request
from html import unescape

ORIGIN = sys.argv[1].rstrip("/")
GUEST = "guest"
REALM = f"{ORIGIN}/auth/realms/finops"
TLS = ssl.create_default_context()
TLS.minimum_version = ssl.TLSVersion.TLSv1_2
if "--insecure" in sys.argv:
    TLS.check_hostname, TLS.verify_mode = False, ssl.CERT_NONE
if urllib.parse.urlsplit(ORIGIN).hostname.endswith(".localhost"):  # browsers know these names, Python does not
    lookup = socket.getaddrinfo
    socket.getaddrinfo = lambda host, *rest, **more: lookup("127.0.0.1", *rest, **more)
NOBODY = "00000000-0000-4000-8000-000000000000"
failures = []


class Stay(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_):
        return None


class Browser:
    def __init__(self) -> None:
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), Stay(), urllib.request.HTTPSHandler(context=TLS),
                                                  urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def call(self, method: str, url: str, form: dict | None = None, body=None, token: str | None = None):
        data = urllib.parse.urlencode(form).encode() if form else json.dumps(body).encode() if body is not None else None
        request = urllib.request.Request(url, data, method=method)
        if body is not None:
            request.add_header("Content-Type", "application/json")
        if token:
            request.add_header("Authorization", f"Bearer {token}")
        try:
            response = self.opener.open(request, timeout=30)
        except urllib.error.HTTPError as error:
            response = error
        return response.status, response.headers, response.read().decode(errors="replace")

    def login_page(self, **more) -> tuple:
        self.verifier = secrets.token_urlsafe(48)
        challenge = base64.urlsafe_b64encode(hashlib.sha256(self.verifier.encode()).digest()).rstrip(b"=").decode()
        query = {"client_id": "finops-dashboard", "redirect_uri": ORIGIN, "response_type": "code", "scope": "openid",
                 "code_challenge": challenge, "code_challenge_method": "S256", **more}
        return self.call("GET", f"{REALM}/protocol/openid-connect/auth?{urllib.parse.urlencode(query)}")

    def login(self, password: str, **more) -> str:
        """:return: the address Keycloak leads to after the login, empty if it asks for something else"""
        _, headers, page = self.login_page(**more)
        for form in ({"username": GUEST}, {"username": GUEST, "password": password}):
            action = re.search(r'<form[^>]*id="kc-form-login"[^>]*action="([^"]+)"', page)
            if not action:
                break
            _, headers, page = self.call("POST", unescape(action[1]), form)
        return headers.get("Location") or ""

    def token(self, location: str) -> dict:
        code = urllib.parse.parse_qs(urllib.parse.urlsplit(location).query)["code"][0]
        return json.loads(self.call("POST", f"{REALM}/protocol/openid-connect/token", {
            "grant_type": "authorization_code", "client_id": "finops-dashboard", "redirect_uri": ORIGIN,
            "code": code, "code_verifier": self.verifier})[2])


def check(what: str, good: bool, detail: object = "", word: str = "refused") -> None:
    print(f"  {word if good else 'PROBLEM':8} {what} {detail}")
    if not good:
        failures.append(what)


browser = Browser()
token = browser.token(browser.login(GUEST))["access_token"]
api = f"{ORIGIN}/api/v1"


def get(path: str):
    status, _, text = browser.call("GET", api + path, token=token)
    return status, json.loads(text) if text.startswith(("{", "[")) else text


print("The guest may read")
status, runs = get("/runs")
check("reconciliations", status == 200 and runs["content"], status, "works")
run = next(run for run in runs["content"] if not run["signedOffAt"])["id"]
_, accounts = get("/accounts")
_, batches = get("/batches")
_, breaks = get(f"/breaks?runId={run}")
_, waiting = get(f"/review/pending?runId={run}")
item, match = breaks["content"][0], waiting["content"][0]["id"]
pair = [breaks["content"][0]["transactionId"], breaks["content"][1]["transactionId"]]
check("audit log", get("/audit")[0] == 200, "", "works")
check("audit log is intact", get("/audit/verify")[1]["intact"], "", "works")

print("The guest may not write (real identifiers, so that only the missing right can refuse it)")
_, rules = get("/rules")
batch, account = batches["content"][0]["id"], accounts[0]["id"]
writes = {
    "/batches/initiate": {"filename": "x.csv", "sizeBytes": 10, "accountId": account, "side": "BANK"},
    f"/batches/{batch}/confirm": {},
    f"/batches/{batch}/draft/confirm": {"openingBalance": "0", "closingBalance": "0", "rows": []},
    f"/batches/{batch}/draft/discard": {},
    "/accounts": {"name": "By a guest", "currency": "EUR"},
    "/runs": {"accountId": account, "from": "2026-01-01", "to": "2026-12-31"},
    f"/runs/{run}/matches": {"transactionIds": pair, "reason": "guest"},
    f"/runs/{run}/matches/{match}/unmatch": {"reason": "guest"},
    f"/runs/{run}/sign-off": {"note": "guest"},
    f"/review/{match}/approve": {"note": "guest"},
    f"/review/{match}/reject": {"note": "guest"},
    "/review/bulk-approve": {"minConfidence": 60, "note": "guest"},
    f"/breaks/{item['id']}/assign": {"assignee": None, "dueDate": "2030-01-01"},
    f"/breaks/{item['id']}/comments": {"text": "guest"},
    f"/breaks/{item['id']}/close": {"text": "guest"},
    f"/transactions/{item['logicalTransactionId']}/corrections": {"amount": "1.00", "reason": "guest"},
    "/rules": {"rules": rules[0]["rules"], "comment": "guest", "basedOn": rules[0]["version"]},
    "/rules/preview": {"runId": run, "rules": rules[0]["rules"]},
    "/synthesize": {"format": "MT940"},
}
for path, body in writes.items():
    status, _, _ = browser.call("POST", api + path, body=body, token=token)
    check(f"POST {re.sub(r'[0-9a-f-]{36}', '{id}', path)}", status == 403, status)
for method in ("PUT", "PATCH", "DELETE"):
    for path in (f"/runs/{run}", f"/accounts/{account}", f"/batches/{batch}", f"/breaks/{item['id']}", "/audit"):
        status, _, _ = browser.call(method, api + path, body={}, token=token)
        check(f"{method} {path.split('/')[1]}", status in (403, 404, 405), status)
status, _, _ = browser.call("PUT", f"{ORIGIN}/finops-batches/tenants/acme/guest.csv", body={})
check("PUT into the file storage without a signed address", status == 403, status)
status, _, _ = browser.call("GET", f"{ORIGIN}/finops-batches/", token=token)
check("list the file storage", status == 403, status)

print("The guest sees one organization only")
check("Globex in the list of accounts", not any("Globex" in a["name"] for a in accounts), [a["name"] for a in accounts])
check("Globex in the audit log", "Globex" not in json.dumps(get("/audit?size=200")[1]))
check("a run that is not his", get(f"/runs/{NOBODY}")[0] == 404)

print("The guest account cannot be changed")
for path in ("account", "account/credentials", "account/sessions"):
    for method in ("GET", "POST", "DELETE"):
        status, _, _ = browser.call(method, f"{REALM}/{path}", body={} if method == "POST" else None, token=token)
        check(f"{method} {path}", status in (401, 403, 404), status)
for path in ("admin/", "admin/realms/finops/users", "realms/master/", "realms/master/protocol/openid-connect/auth", "metrics", "health"):
    status, _, _ = browser.call("GET", f"{ORIGIN}/auth/{path}", token=token)
    check(f"GET {path}", status == 404, status)
for action in ("UPDATE_PASSWORD", "UPDATE_PROFILE", "UPDATE_EMAIL", "CONFIGURE_TOTP", "CONFIGURE_RECOVERY_AUTHN_CODES",
               "webauthn-register", "webauthn-register-passwordless", "delete_account", "delete_credential"):
    # With every password that Keycloak asks for. In the end it must lead back to the dashboard with an error
    location = Browser().login(GUEST, kc_action=action)
    check(f"login with kc_action={action}", location.startswith(ORIGIN) and "kc_action_status=error" in location)
status, _, text = browser.call("POST", f"{REALM}/protocol/openid-connect/token", {
    "grant_type": "password", "client_id": "finops-dashboard", "username": GUEST, "password": GUEST})
check("token without the login page", status in (400, 401), status)

print("Others cannot lock the guest out")
for _ in range(12):
    if "code=" in Browser().login("wrong"):
        failures.append("a wrong password was accepted")
check("login after 12 wrong passwords", "code=" in Browser().login(GUEST), "", "works")

print(f"\n{len(failures)} problems" + "".join(f"\n  {failure}" for failure in failures))
sys.exit(bool(failures))
