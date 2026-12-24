"""Talks to the cluster of k8s/cluster.sh: like a user through the public address, and like an operator with kubectl."""
import base64
import json
import socket
import ssl
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request

CONTEXT = "kind-finops"
DASHBOARD, LOGIN, GIT = (f"https://{name}finops.localhost:8443" for name in ("", "login.", "git."))
API = f"{DASHBOARD}/api/v1"

# Browsers know that *.localhost is this machine, Python does not on every system
_lookup = socket.getaddrinfo
socket.getaddrinfo = lambda host, *rest, **more: _lookup("127.0.0.1" if str(host).endswith(".localhost") else host, *rest, **more)
# The certificate is made by the cluster itself
UNTRUSTED = ssl.create_default_context()
UNTRUSTED.check_hostname, UNTRUSTED.verify_mode = False, ssl.CERT_NONE


def kubectl(*args, stdin=None, namespace="finops", check=True):
    result = subprocess.run(["kubectl", "--context", CONTEXT, "-n", namespace, *args], input=stdin, capture_output=True, text=True)
    if check and result.returncode:
        raise RuntimeError(result.stderr)
    return result.stdout.strip() if check else result


def primary():
    """The database pod that takes the changes at the moment."""
    return kubectl("get", "cluster", "postgres", "-o", "jsonpath={.status.currentPrimary}")


def sql(query, attempts=60):
    for attempt in range(attempts):
        try:
            return kubectl("exec", primary(), "-c", "postgres", "--", "psql", "finops", "-tAc", query)
        except RuntimeError:
            if attempt == attempts - 1:
                raise
            time.sleep(2)


def node_of(pod):
    return kubectl("get", "pod", pod, "-o", "jsonpath={.spec.nodeName}")


def secret(namespace, name, key):
    return base64.b64decode(kubectl("get", "secret", name, "-o", f"jsonpath={{.data.{key}}}", namespace=namespace)).decode()


def call(method, url, body=None, headers=None, retry=300, timeout=10):
    """Repeats what fails, as a user would."""
    for attempt in range(retry):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, body, headers or {}, method=method), timeout=timeout, context=UNTRUSTED) as response:
                data = response.read()
                return json.loads(data) if data[:1] in (b"{", b"[") else data
        except urllib.error.HTTPError as error:
            if error.code < 500 and error.code != 404 or attempt == retry - 1:
                raise
        except (urllib.error.URLError, ConnectionError, TimeoutError):
            if attempt == retry - 1:
                raise
        time.sleep(1)


def status(method, url, headers=None, body=None):
    """The HTTP status of one attempt, 0 without an answer."""
    try:
        with urllib.request.urlopen(urllib.request.Request(url, body, headers or {}, method=method), timeout=10, context=UNTRUSTED) as response:
            response.read()
            return response.status
    except urllib.error.HTTPError as error:
        return error.code
    except (urllib.error.URLError, ConnectionError, TimeoutError):
        return 0


def token(user="maker"):
    form = urllib.parse.urlencode({"grant_type": "password", "client_id": "finops-dashboard", "username": user, "password": user + "123", "scope": "openid"})
    return call("POST", f"{LOGIN}/realms/finops/protocol/openid-connect/token", form.encode())["access_token"]


class Client:
    def __init__(self, user="maker"):
        self.user = user
        self.renew()

    def renew(self):
        self.until = time.time() + 200
        self.headers = {"Authorization": f"Bearer {token(self.user)}", "Content-Type": "application/json"}

    def request(self, method, path, body=None):
        if time.time() > self.until:
            self.renew()
        # Not too impatient: a request that worked, but was slow, would be sent twice
        return call(method, API + path, json.dumps(body or {}).encode() if method == "POST" else None, self.headers, timeout=30)

    def post(self, path, body=None):
        return self.request("POST", path, body)

    def get(self, path):
        return self.request("GET", path)

    def upload(self, name, content, account, side="BANK"):
        ticket = self.post("/batches/initiate", {"filename": name, "sizeBytes": len(content), "accountId": account, "side": side})
        call("PUT", ticket["presignedUrl"], content, retry=30)
        self.post(f"/batches/{ticket['batchId']}/confirm")
        return ticket["batchId"]

    def wait_for(self, path, states, seconds=600):
        end = time.time() + seconds
        while time.time() < end:
            state = self.get(path)["status"]
            if state in states:
                return state
            time.sleep(1)
        raise TimeoutError(f"{path} is still {state}")
