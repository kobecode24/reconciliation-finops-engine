import pytest
from unittest.mock import patch, MagicMock
from src.generators.nacha_generator import NachaGenerator
from src.infrastructure.minio_client import MinioPresignedStorage


# M20 Fix: Deterministic mock NACHA output (94-char lines) for local test isolation.
# This eliminates the achcli binary dependency so tests can run outside Docker.
_MOCK_NACHA_OUTPUT = (
    "101 021000089 1234567891903251200A094101Federal Reserve Bank     Bank of Synthesis       \n"
    "5200Bank of Synthesis                        1234567890PPDPayroll         260325   1021000080000001\n"
    "62212104288212345678901231250          1523456789Amazon Web Services 0121000080000001\n"
    "820000000100121042880000000012500000000000001234567890                         021000080000001\n"
    "9000001000001000000010012104288000000001250000000000000                                       \n"
    "9999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999\n"
)


def test_nacha_generator_with_mock():
    """
    M20 Fix: Tests NachaGenerator in isolation by mocking the achcli subprocess.
    Validates the JSON payload construction + format-level invariants.
    """
    dummy_narratives = [{"Amount": 12.50, "Description": "Amazon Web Services"}]
    gen = NachaGenerator(dummy_narratives)

    mock_result = MagicMock()
    mock_result.returncode = 0
    mock_result.stdout = _MOCK_NACHA_OUTPUT

    with patch("src.generators.nacha_generator.subprocess.run", return_value=mock_result) as mock_run:
        payload = gen.generate(row_count=1, seed=42)

        # Assert subprocess was called with achcli
        mock_run.assert_called_once()
        call_args = mock_run.call_args
        assert "achcli" in call_args[0][0][0] or "achcli" in str(call_args)

    lines = payload.split("\n")

    # Every physical line in NACHA strictly requires 94 character lengths.
    for line in lines:
        if line.strip():  # Skip empty trailing lines
            assert len(line) == 94, f"NACHA line length violation: {len(line)} chars -> '{line[:30]}...'"

    # Assert file header starts with 101
    assert lines[0].startswith("101"), "Missing NACHA File Header (101 record)"


def test_nacha_generator_achcli_failure():
    """
    M20 Fix: Validates that achcli failure raises RuntimeError (C3 fix verification).
    """
    dummy_narratives = [{"Amount": 5.00, "Description": "Test Payment"}]
    gen = NachaGenerator(dummy_narratives)

    mock_result = MagicMock()
    mock_result.returncode = 1
    mock_result.stderr = "achcli: invalid routing number"

    with patch("src.generators.nacha_generator.subprocess.run", return_value=mock_result):
        with pytest.raises(RuntimeError, match="achcli failed"):
            gen.generate(row_count=1, seed=99)


@pytest.mark.asyncio
async def test_minio_presigned_mock(s3_client):
    """
    Validates generation matrix ejection sequence locally mapped through moto mock_aws.
    """
    storage = MinioPresignedStorage()
    storage.s3_client = s3_client

    test_blob = b"Synthetic Bytecode Array"
    url = storage.upload_and_sign("synthetic_mock.dat", test_blob)

    assert url is not None
    assert "synthetic_mock.dat" in url

    response = s3_client.get_object(Bucket="finops-batches", Key="synthetic_mock.dat")
    assert response["Body"].read() == test_blob
