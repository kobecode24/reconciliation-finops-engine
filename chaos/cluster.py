"""Talks to the cluster of k8s/cluster.sh: like a user through the public address, and like an operator with kubectl."""
import base64
import csv
import json
import pathlib
import socket
import ssl
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

CONTEXT = "kind-finops"
REAL = pathlib.Path(__file__).resolve().parent.parent / "samples/real-volume/tse"
MONTHS = pathlib.Path(__file__).resolve().parent.parent / "samples/real-pairs/tse"
DASHBOARD, LOGIN, GIT = (f"https://{name}finops.localhost:8443" for name in ("", "login.", "git."))
API = f"{DASHBOARD}/api/v1"

# Browsers know that *.localhost is this machine, Python does not on every system
_lookup = socket.getaddrinfo
socket.getaddrinfo = lambda host, *rest, **more: _lookup("127.0.0.1" if str(host).endswith(".localhost") else host, *rest, **more)
# The certificate is made by the cluster itself
UNTRUSTED = ssl.create_default_context()
UNTRUSTED.check_hostname, UNTRUSTED.verify_mode = False, ssl.CERT_NONE
UNTRUSTED.minimum_version = ssl.TLSVersion.TLSv1_2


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


def everything(kind):
    """All objects of one or more kinds, in all namespaces."""
    return json.loads(kubectl("get", kind, "-A", "-o", "json"))["items"]


def not_healed():
    """What has not recovered from the last failure yet. A second failure on top of it is more than the cluster promises to survive."""
    missing = [f"machine {node['metadata']['name']}" for node in everything("nodes")
               if not any(state["type"] == "Ready" and state["status"] == "True" for state in node["status"]["conditions"])]
    for program in everything("deployments,statefulsets"):
        wanted, ready = program["spec"].get("replicas", 1), program["status"].get("readyReplicas", 0)
        if ready < wanted:
            missing.append(f"{program['metadata']['name']} {ready} of {wanted}")
    for database in everything("clusters.postgresql.cnpg.io"):
        wanted, state = database["spec"]["instances"], database["status"]
        if state.get("readyInstances") != wanted or state.get("phase") != "Cluster in healthy state":
            missing.append(f"database {state.get('readyInstances', 0)} of {wanted}")
    for application in everything("applications.argoproj.io"):
        state = application.get("status", {})
        found = [state.get("sync", {}).get("status"), state.get("health", {}).get("status")]
        if found != ["Synced", "Healthy"]:
            missing.append(f"application {application['metadata']['name']} {' '.join(map(str, found))}")
            # Otherwise it looks again only after some minutes
            kubectl("annotate", "application", application["metadata"]["name"], "argocd.argoproj.io/refresh=normal", "--overwrite", namespace="argocd")
    if missing:
        return missing  # the rest cannot be asked yet

    late = kubectl("exec", "finops-broker-0", "--", "env", "KAFKA_HEAP_OPTS=-Xmx128m", "bin/kafka-topics.sh", "--bootstrap-server",
                   "localhost:9092", "--describe", "--under-replicated-partitions")
    if late:
        missing.append(f"Kafka: {len(late.splitlines())} partitions without all copies")
    kubectl("exec", "minio-0", "--", "sh", "-ec", 'mc alias set here http://minio:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD"; '
            "mc admin heal --recursive --quiet here")
    disks = [set(kubectl("exec", f"minio-{server}", "--", "sh", "-ec", f"cd /data{disk}; find . -name .minio.sys -prune -o -name xl.meta -print").splitlines())
             for server in range(3) for disk in range(2)]
    if incomplete := set.union(*disks) - set.intersection(*disks):
        missing.append(f"storage: {len(incomplete)} files without all copies")
    errors = kubectl("logs", "-l", "app=temporal", "-c", "temporal", "--since=60s", "--tail=-1").count('"level":"error"')
    if errors:
        missing.append(f"Temporal: {errors} errors in the last minute")
    # Every part of the work belongs to one server. If they do not see each other, each one takes all of it
    wanted = kubectl("get", "deployment", "temporal", "-o", "jsonpath={..env[?(@.name=='NUM_HISTORY_SHARDS')].value}")
    held = json.loads(kubectl("exec", "deploy/prometheus", "--", "wget", "-qO-", "http://localhost:9090/api/v1/query?query=sum(numshards_gauge)",
                              namespace="finops-monitoring"))["data"]["result"]
    if [part["value"][1] for part in held] != [wanted]:
        missing.append(f"Temporal: its servers hold {held[0]['value'][1] if held else 0} parts of the work together, there are {wanted}")
    return missing


BUILT_AGAIN = []


def build_diverged_copies_again():
    """
    The one thing that needs a person, see docs/runbooks/alerts.md#databasecopymissing: a copy of the database has read the end of the
    old main copy's log from the archive, after another copy had already taken over. The operator locks it and waits.
    """
    names = sorted(json.loads(kubectl("get", "cluster", "postgres", "-o", "json"))["status"].get("divergedInstances") or {})
    for name in names:
        if name == primary():
            raise RuntimeError(f"{name} is the main copy, it must not be built again")
        print(f"  {name} can no longer follow the main copy, so it is built again, like in the runbook", flush=True)
        kubectl("delete", "pvc", name, "--wait=false")
        kubectl("delete", "pod", name, "--wait=false")
        BUILT_AGAIN.append(name)


def wait_until_healed(seconds=1200):
    begin, before = time.time(), None
    while True:
        try:
            build_diverged_copies_again()
            missing = not_healed()
        except RuntimeError as error:
            missing = [str(error).strip().splitlines()[-1]]
        if not missing:
            return round(time.time() - begin)
        if time.time() - begin > seconds:
            raise TimeoutError("still not healed: " + ", ".join(missing))
        if missing != before:
            print(f"  waiting until everything has healed: {', '.join(missing)}", flush=True)
        before = missing
        time.sleep(5)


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


def real_payments(files, rows):
    """
    Files with real rows of bank statements, none of them twice. The first time they are downloaded.

    @return what is known about the source, and the content of each file
    """
    if not list(REAL.glob("out/rows-*.csv")):
        subprocess.run([sys.executable, str(REAL / "prepare.py")], check=True)
    sys.path.insert(0, str(REAL.parent))
    from slices import Slices
    slices = Slices(rows, REAL / "out")
    return json.loads((REAL / "out/source.json").read_text()), [slices.file(number) for number in range(files)]


def proposals(run, folder):
    """
    What a person finds out about the proposals of a run who knows the registration number of every company. The system does not.

    @return for the id of each proposal the reason to reject it, or an empty text
    """
    with (MONTHS / folder / "answers.csv").open(encoding="utf-8", newline="") as file:
        partners = {(row["side"], int(row["row"])): row["partner"] for row in csv.DictReader(file)}
    result = {}
    for match in Client("checker").get(f"/review/pending?runId={run}&size=100")["content"]:
        other = len({partners[member["side"], member["rowNumber"]] for member in match["members"]}) > 1
        result[match["id"]] = "Another company" if other else "The amount is another one" if float(match["residual"]) else ""
    return result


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

    def upload(self, name, content, account, side="BANK", start=True):
        ticket = self.post("/batches/initiate", {"filename": name, "sizeBytes": len(content), "accountId": account, "side": side})
        call("PUT", ticket["presignedUrl"], content, retry=30)
        if start:
            self.start(ticket["batchId"])
        return ticket["batchId"]

    def start(self, batch):
        self.post(f"/batches/{batch}/confirm")

    def reconcile(self, folder):
        """Uploads a real month of samples/real-pairs, the bank and the books, and starts the run. @return its id"""
        known = json.loads((MONTHS / "cases.json").read_text())
        case = next(case for case in known["cases"] if case["folder"] == folder)
        account = self.post("/accounts", {"name": f"{case['name']}, {time.strftime('%H:%M')}", "currency": known["currency"]})["id"]
        batches = [self.upload(f"{name}-{folder[2:]}.csv", (MONTHS / folder / f"{name}.csv").read_bytes(), account, side)
                   for name, side in (("bank", "BANK"), ("ledger", "ERP"))]
        for batch in batches:
            self.wait_for(f"/batches/{batch}", ("IMPORTED",))
        return self.post("/runs", {"accountId": account, "from": case["from"], "to": case["to"]})["id"]

    def wait_for(self, path, states, seconds=600):
        end = time.time() + seconds
        while time.time() < end:
            state = self.get(path)["status"]
            if state in states:
                return state
            time.sleep(1)
        raise TimeoutError(f"{path} is still {state}")
