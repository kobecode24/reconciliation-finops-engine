#!/usr/bin/env python3
"""Prepares the load test: 100 users in a new organization, some data, and a token for each user.

Every user may send 600 requests a minute (see RateLimitFilter), so 500 virtual users cannot share one.
Writes k6/tokens.json, which is ignored by git. Needs the local system: make up build services
"""
import json
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

KEYCLOAK, GATEWAY = "http://localhost:8180", "http://localhost:8080"
USERS = 100
RUNS = 20


def request(method, url, token=None, body=None, form=None):
    data = urllib.parse.urlencode(form).encode() if form else json.dumps(body).encode() if body is not None else None
    headers = {} if form else {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    with urllib.request.urlopen(urllib.request.Request(url, data, headers, method=method)) as response:
        text = response.read()
        return json.loads(text) if text else response.headers.get("Location")


def login(realm, client, user, password):
    return request("POST", f"{KEYCLOAK}/realms/{realm}/protocol/openid-connect/token", form={
        "grant_type": "password", "client_id": client, "username": user, "password": password, "scope": "openid"})["access_token"]


def create_users():
    admin = login("master", "admin-cli", "admin", "admin")
    api = f"{KEYCLOAK}/admin/realms/finops"
    if not request("GET", f"{api}/organizations?search=load&exact=true", admin):
        request("POST", f"{api}/organizations", admin, {"name": "load", "alias": "load", "domains": [{"name": "load.example"}]})
    organization = request("GET", f"{api}/organizations?search=load&exact=true", admin)[0]["id"]
    role = request("GET", f"{api}/roles/finops-admin", admin)
    names = [f"load-{i:03}" for i in range(USERS)]

    def create(name):
        try:
            request("POST", f"{api}/users", admin, {
                "username": name, "email": f"{name}@load.example", "firstName": "Load", "lastName": name, "enabled": True,
                "emailVerified": True, "credentials": [{"type": "password", "value": "load", "temporary": False}]})
        except urllib.error.HTTPError as error:
            if error.code != 409:
                raise
            return
        user = request("GET", f"{api}/users?username={name}&exact=true", admin)[0]["id"]
        request("POST", f"{api}/users/{user}/role-mappings/realm", admin, [role])
        request("POST", f"{api}/organizations/{organization}/members", admin, user)

    with ThreadPoolExecutor(8) as pool:
        list(pool.map(create, names))
        return list(pool.map(lambda name: login("finops", "finops-dashboard", name, "load"), names))


def main():
    tokens = create_users()
    runs = request("GET", f"{GATEWAY}/api/v1/runs?size=100", tokens[0])["page"]["totalElements"]
    for i in range(runs, RUNS):
        request("POST", f"{GATEWAY}/api/v1/synthesize", tokens[i % USERS], {"format": "CSV", "size": 200, "seed": i})
    for _ in range(120):
        if request("GET", f"{GATEWAY}/api/v1/runs?size=1", tokens[0])["page"]["totalElements"] >= RUNS:
            break
        time.sleep(1)
    Path(__file__).with_name("tokens.json").write_text(json.dumps(tokens))
    print(f"{len(tokens)} users, {RUNS} reconciliations")


if __name__ == "__main__":
    main()
