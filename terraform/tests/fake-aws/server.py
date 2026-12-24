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

import moto.eks.models
from moto.ec2.models import ec2_backends
from moto.ec2.models.launch_templates import LaunchTemplate
from moto.eks.responses import EKSResponse
from moto.s3.models import S3Backend, s3_backends
from moto.server import DomainDispatcherApplication, create_backend_app
from werkzeug.serving import run_simple

ACCOUNT, REGION = "123456789012", "us-east-1"
extras = {}  # what moto drops from a cluster
items = {}  # (cluster, kind) -> name -> stored object
fake = DomainDispatcherApplication(create_backend_app)

# Without these, moto invents a key pair for SSH, forgets how machines are updated, and shows the tags of
# a template as part of its contents. Each would look like a change in the second plan
moto.eks.models.DEFAULT_REMOTE_ACCESS = None
create_nodegroup, create_version = EKSResponse.create_nodegroup, LaunchTemplate.create_version


def create_nodegroup_completely(self):
    answer = create_nodegroup(self)
    answer.result["nodegroup"].update_config = self._get_param("updateConfig")
    return answer


def create_version_without_own_tags(self, data, description):
    tags = [tag for tag in data.get("TagSpecifications", []) if tag.get("ResourceType") != "launch-template"]
    return create_version(self, {**data, "TagSpecifications": tags}, description)


EKSResponse.create_nodegroup = create_nodegroup_completely
LaunchTemplate.create_version = create_version_without_own_tags


def put_object_lock_configuration(self, bucket_name, lock_enabled, mode=None, days=None, years=None):
    """moto refuses this as soon as the bucket has files. AWS allows it."""
    bucket = self.get_bucket(bucket_name)
    bucket.default_lock_mode, bucket.default_lock_days, bucket.default_lock_years = mode, days, years


S3Backend.put_object_lock_configuration = put_object_lock_configuration


def arn(kind, cluster, name):
    return f"arn:aws:eks:{REGION}:{ACCOUNT}:{kind}/{cluster}/{name}/{uuid.uuid4()}"


def associate(cluster, body):
    name = "a-" + uuid.uuid4().hex[:17]
    item = {**body, "clusterName": cluster, "associationId": name, "createdAt": 1, "modifiedAt": 1,
            "associationArn": f"arn:aws:eks:{REGION}:{ACCOUNT}:podidentityassociation/{cluster}/{name}"}
    items.setdefault((cluster, "pod-identity-associations"), {})[name] = item
    return item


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
    cluster, kind, name, policies, policy = (part and unquote(part) for part in match.groups())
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
            body["podIdentityAssociations"] = [
                associate(cluster, {**wish, "namespace": "kube-system"})["associationArn"] for wish in body.get("podIdentityAssociations") or []]
            item = {**body, "addonArn": arn("addon", cluster, name), "status": "ACTIVE", "health": {"issues": []}}
        elif kind == "access-entries":
            name = body["principalArn"]
            item = {"type": "STANDARD", "kubernetesGroups": [], "username": name, **body,
                    "accessEntryArn": arn("access-entry", cluster, "e"), "policies": {}}
        else:
            item = associate(cluster, body)
            name = item["associationId"]
        stored[name] = {**item, "clusterName": cluster, "createdAt": 1, "modifiedAt": 1}
    if not name:
        names = list(stored)
        return {kind: names}
    if name not in stored:
        return 404
    item = stored.pop(name) if method == "DELETE" else stored[name]
    return {{"addons": "addon", "access-entries": "accessEntry", "pod-identity-associations": "association"}[kind]: item}


def read_body(environ):
    raw = environ["wsgi.input"].read(int(environ.get("CONTENT_LENGTH") or 0))
    environ["wsgi.input"] = io.BytesIO(raw)
    return raw


def create_bucket(environ, start_response):
    """moto forgets the tags of a bucket that come with its creation."""
    tags = dict(re.findall(r"<Tag><Key>(.*?)</Key><Value>(.*?)</Value></Tag>", read_body(environ).decode()))
    answer = list(fake(environ, start_response))
    if tags:
        s3_backends[ACCOUNT]["aws"].put_bucket_tagging(environ["PATH_INFO"].strip("/"), tags)
    return answer


def app(environ, start_response):
    # The raw address, because the name of a role can contain an encoded slash
    path, method = environ["REQUEST_URI"].split("?")[0], environ["REQUEST_METHOD"]
    login = environ.get("HTTP_AUTHORIZATION", "")
    if "/s3/" in login and method == "PUT" and not environ.get("QUERY_STRING") and re.fullmatch(r"/[^/]+/?", path):
        return create_bucket(environ, start_response)
    if "/eks/" not in login:
        return fake(environ, start_response)

    if path == "/clusters" and method == "POST" or not re.fullmatch(r"/clusters/[^/]+", path):
        raw = read_body(environ)
        body = json.loads(raw) if raw else {}
        if path == "/clusters" and method == "POST":
            extras[body["name"]] = {key: body[key] for key in ("upgradePolicy", "deletionProtection", "accessConfig") if key in body}
        answer = eks(method, path, environ.get("QUERY_STRING", ""), body)
        if answer is not None:
            missing = answer == 404
            data = json.dumps({"message": "not found"} if missing else answer).encode()
            headers = [("Content-Type", "application/json"), ("Content-Length", str(len(data)))]
            start_response("404 Not Found" if missing else "200 OK", headers + ([("x-amzn-ErrorType", "ResourceNotFoundException")] if missing else []))
            return [data]
        return fake(environ, start_response)

    # What moto forgets about a cluster
    captured = {}
    chunks = fake(environ, lambda status, headers, exc=None: captured.update(status=status, headers=headers))
    data = b"".join(chunks)
    if captured["status"].startswith("200"):
        answer = json.loads(data)
        cluster = answer.get("cluster", {})
        cluster.update(extras.get(cluster.get("name"), {}))
        cluster.setdefault("kubernetesNetworkConfig", {}).setdefault("serviceIpv4Cidr", "172.20.0.0/16")
        data = json.dumps(answer).encode()
    headers = [(k, v) for k, v in captured["headers"] if k.lower() != "content-length"]
    start_response(captured["status"], headers + [("Content-Length", str(len(data)))])
    return [data]


ec2_backends[ACCOUNT][REGION].snapshots.clear()  # moto brings some as samples
run_simple("127.0.0.1", int(sys.argv[1]), app, threaded=True)
