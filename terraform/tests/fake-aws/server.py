"""The moto server, plus the parts of EKS that it does not have and this configuration needs.

They store what Terraform sends and give it back. They check nothing, so they prove only that the
configuration applies, that a second plan is empty and that destroy removes everything.
"""
import io
import json
import re
import sys
import uuid
from urllib.parse import unquote

from moto.server import DomainDispatcherApplication, create_backend_app
from werkzeug.serving import run_simple

ACCOUNT, REGION = "123456789012", "us-east-1"
extras = {}  # what moto drops from a cluster
items = {}  # (cluster, kind) -> name -> stored object
moto = DomainDispatcherApplication(create_backend_app)


def arn(kind, cluster, name):
    return f"arn:aws:eks:{REGION}:{ACCOUNT}:{kind}/{cluster}/{name}/{uuid.uuid4()}"


def eks(method, path, query, body):
    """Returns the answer, or None if moto should handle the request."""
    if path == "/addons/supported-versions":
        name = re.search(r"addonName=([^&]+)", query)[1]
        version = {"addonVersion": "v1.0.0-eksbuild.1", "architecture": ["amd64"],
                   "compatibilities": [{"clusterVersion": "1.37", "defaultVersion": True}]}
        return {"addons": [{"addonName": name, "addonVersions": [version]}]}

    match = re.fullmatch(r"/clusters/([^/]+)/(addons|access-entries|pod-identity-associations)(?:/([^/]+))?(/access-policies)?(?:/(.+))?", path)
    if not match:
        return None
    cluster, kind, name, policies, policy = match.groups()
    stored = items.setdefault((cluster, kind), {})

    if policies:
        attached = stored[name]["policies"]
        if method == "POST":
            attached[body["policyArn"]] = body["accessScope"]
        if method == "DELETE":
            attached.pop(policy)
        return {"clusterName": cluster, "principalArn": name, "associatedAccessPolicies": [
            {"policyArn": p, "accessScope": scope, "associatedAt": 1, "modifiedAt": 1} for p, scope in attached.items()]}

    if method == "POST" and not name:
        if kind == "addons":
            name = body["addonName"]
            body["podIdentityAssociations"] = [arn("podidentityassociation", cluster, "a-" + str(i))
                                               for i, _ in enumerate(body.get("podIdentityAssociations") or [])]
            item = {**body, "addonArn": arn("addon", cluster, name), "status": "ACTIVE", "health": {"issues": []}}
        elif kind == "access-entries":
            name = body["principalArn"]
            item = {"type": "STANDARD", "kubernetesGroups": [], "username": name, **body,
                    "accessEntryArn": arn("access-entry", cluster, "e"), "policies": {}}
        else:
            name = "a-" + uuid.uuid4().hex[:12]
            item = {**body, "associationId": name, "associationArn": arn("podidentityassociation", cluster, name)}
        stored[name] = {**item, "clusterName": cluster, "createdAt": 1, "modifiedAt": 1}
    if not name:
        names = list(stored)
        return {kind: names}
    if name not in stored:
        return 404
    item = stored.pop(name) if method == "DELETE" else stored[name]
    return {{"addons": "addon", "access-entries": "accessEntry", "pod-identity-associations": "association"}[kind]: item}


def app(environ, start_response):
    path, method = environ["PATH_INFO"], environ["REQUEST_METHOD"]
    if "/eks/" not in environ.get("HTTP_AUTHORIZATION", ""):
        return moto(environ, start_response)

    if path == "/clusters" and method == "POST" or not re.fullmatch(r"/clusters/[^/]+", path):
        length = int(environ.get("CONTENT_LENGTH") or 0)
        raw = environ["wsgi.input"].read(length)
        body = json.loads(raw) if raw else {}
        if path == "/clusters":
            extras[body["name"]] = {key: body[key] for key in ("upgradePolicy", "deletionProtection", "accessConfig") if key in body}
        environ["wsgi.input"] = io.BytesIO(raw)
        answer = eks(method, unquote(path), environ.get("QUERY_STRING", ""), body)
        if answer is not None:
            missing = answer == 404
            data = json.dumps({"message": "not found"} if missing else answer).encode()
            headers = [("Content-Type", "application/json"), ("Content-Length", str(len(data)))]
            start_response("404 Not Found" if missing else "200 OK", headers + ([("x-amzn-ErrorType", "ResourceNotFoundException")] if missing else []))
            return [data]
        return moto(environ, start_response)

    # What moto forgets about a cluster
    captured = {}
    chunks = moto(environ, lambda status, headers, exc=None: captured.update(status=status, headers=headers))
    data = b"".join(chunks)
    if captured["status"].startswith("200"):
        answer = json.loads(data)
        cluster = answer.get("cluster", {})
        cluster.update(extras.get(cluster.get("name"), {}))
        data = json.dumps(answer).encode()
    headers = [(k, v) for k, v in captured["headers"] if k.lower() != "content-length"]
    start_response(captured["status"], headers + [("Content-Length", str(len(data)))])
    return [data]


run_simple("127.0.0.1", int(sys.argv[1]), app, threaded=True)
