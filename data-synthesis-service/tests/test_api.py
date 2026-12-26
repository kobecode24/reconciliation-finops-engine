import json
import time
from types import SimpleNamespace

import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient
from src import config, jobs, main, security

KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)
OTHER_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)


class FakeRedis(dict):
    def set(self, key, value, ex=None):
        self[key] = value


@pytest.fixture
def api(monkeypatch):
    """The real application; only the connections to the other systems are replaced."""
    sent, stored = [], {}
    fake = jobs.Jobs.__new__(jobs.Jobs)
    fake._redis = FakeRedis()
    fake._s3 = SimpleNamespace(put_object=lambda **kw: stored.update({kw["Key"]: kw}))
    fake._producer = SimpleNamespace(produce=lambda topic, key, value: sent.append((topic, json.loads(value))),
                                     flush=lambda timeout: 0)
    monkeypatch.setattr(jobs.Jobs, "__new__", lambda cls: fake)
    monkeypatch.setattr(jobs.Jobs, "__init__", lambda self: None)
    monkeypatch.setattr(jobs.Jobs, "listen", lambda self, stop: None)
    monkeypatch.setattr(security, "signing_key", lambda token: KEY.public_key())
    with TestClient(main.app) as client:
        yield SimpleNamespace(client=client, sent=sent, stored=stored, jobs=fake)


def token(key=KEY, role="finops-maker", organization=("acme",), **claims):
    payload = {"sub": "user-1", "iss": config.ISSUER, "exp": time.time() + 60,
               "realm_access": {"roles": [role]}, "organization": list(organization)} | claims
    return {"Authorization": "Bearer " + jwt.encode(payload, key, algorithm="RS256")}


def test_files_are_stored_announced_and_followed(api):
    job = api.client.post("/api/v1/synthesize", json={"format": "CAMT053", "seed": 1}, headers=token())
    assert job.status_code == 202, job.text
    job = job.json()
    assert [file["side"] for file in job["files"]] == ["BANK", "ERP"]
    assert all(key.startswith(f"synthetic/acme/{job['jobId']}/") for key in api.stored)
    topic, event = api.sent[0]
    assert topic == "synthesis.files.generated" and event["tenantId"] == "acme"

    feedback = {"batchId": job["files"][0]["batchId"], "status": "FAILED", "error": "Line 3: bad"}
    for unreadable in (b"not json", b"[]", b"", None):  # None: Kafka has messages without a value
        api.jobs.store_feedback(unreadable)
    api.jobs.store_feedback(json.dumps(feedback).encode())
    status = api.client.get(f"/api/v1/synthesize/{job['jobId']}", headers=token()).json()
    assert status["files"][0]["result"]["error"] == "Line 3: bad"
    assert status["files"][1]["result"] is None
    other = api.client.get(f"/api/v1/synthesize/{job['jobId']}", headers=token(organization=["globex"]))
    assert other.status_code == 404


@pytest.mark.parametrize("headers,status", [
    ({}, 401),
    (token(key=OTHER_KEY), 401),
    (token(iss="http://evil"), 401),
    (token(exp=1), 401),
    (token(role="finops-auditor"), 403),
    (token(organization=[]), 403),
    (token(organization=["a", "b"]), 403),
    (token(organization=["../x"]), 403),
])
def test_token_is_checked(api, headers, status):
    assert api.client.post("/api/v1/synthesize", json={}, headers=headers).status_code == status
    assert not api.stored


@pytest.mark.parametrize("body", [{"format": "PDF"}, {"size": 6}, {"size": 5001}, {"seed": -1}])
def test_invalid_requests(api, body):
    assert api.client.post("/api/v1/synthesize", json=body, headers=token()).status_code == 422
