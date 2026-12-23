"""Does the message of this service contain what the worker needs? See contracts/README.md."""
import json
import re
from pathlib import Path
from unittest.mock import patch

import pytest

from src.jobs import GENERATED_TOPIC, Jobs
from src.security import User

CONTRACT = Path(__file__).parents[2] / "contracts/reconciliation-worker-data-synthesis-service.json"


@pytest.fixture
def message():
    with patch("src.jobs.boto3"), patch("src.jobs.redis"), patch("src.jobs.Producer") as producer:
        producer.return_value.flush.return_value = 0
        jobs = Jobs()
        jobs.create(User("u1", "acme"), "CSV", 20, 42, False)
        call = producer.return_value.produce.call_args
    assert call.args[0] == GENERATED_TOPIC
    return json.loads(call.kwargs["value"] if "value" in call.kwargs else call.args[1])


def same_shape(example, actual, path="$"):
    """The same fields with the same kind of values, as Pact compares them."""
    if isinstance(example, dict):
        for key, value in example.items():
            assert key in actual, f"{path}.{key} is missing"
            same_shape(value, actual[key], f"{path}.{key}")
    elif isinstance(example, list):
        assert actual, f"{path} is empty"
        for item in actual:
            same_shape(example[0], item, path)
    else:
        assert type(actual) is type(example), f"{path} is a {type(actual).__name__}"


def test_generated_files(message):
    contract = json.loads(CONTRACT.read_text())["messages"][0]
    same_shape(contract["contents"], message)
    for file in message["files"]:
        assert re.fullmatch("BANK|ERP", file["side"])
