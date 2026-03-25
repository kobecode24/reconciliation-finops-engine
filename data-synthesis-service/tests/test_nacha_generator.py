"""
Phase D1: NACHA Generator Tests (M20 Verification)
Tests NachaGenerator with mocked achcli subprocess for local isolation.
"""
import pytest
import subprocess
from unittest.mock import patch, MagicMock
from src.generators.nacha_generator import NachaGenerator
from src.infrastructure.minio_client import MinioPresignedStorage


def _make_94_char_line(content: str) -> str:
    """Ensure line is exactly 94 chars: truncate or pad."""
    return content[:94].ljust(94)


def test_nacha_generator_with_mock():
    """
    M20: Tests NachaGenerator in isolation by mocking the achcli subprocess.
    Validates subprocess invocation and output structure.
    """
    dummy_narratives = [{"Amount": 12.50, "Description": "Amazon Web Services"}]
    gen = NachaGenerator(dummy_narratives)

    mock_nacha = "\n".join([
        _make_94_char_line("101 021000089 1234567891903251200A094101Federal Reserve Bank     Bank of Synthesis"),
        _make_94_char_line("5200Bank of Synthesis                        1234567890PPDPayroll         1021000080000001"),
        _make_94_char_line("62212104288212345678901231250          1523456789Amazon Web Services 0121000080000001"),
        _make_94_char_line("820000000100121042880000000012500000000000001234567890                  021000080000001"),
        _make_94_char_line("9000001000001000000010012104288000000001250000000000000"),
        _make_94_char_line("9999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999"),
    ])

    mock_result = MagicMock()
    mock_result.returncode = 0
    mock_result.stdout = mock_nacha

    with patch("src.generators.nacha_generator.subprocess.run", return_value=mock_result) as mock_run:
        payload = gen.generate(row_count=1, seed=42)
        mock_run.assert_called_once()

    lines = payload.split("\n")
    for line in lines:
        if line.strip():
            assert len(line) == 94, f"NACHA line length violation: {len(line)} chars"

    assert lines[0].startswith("101"), "Missing NACHA File Header (101 record)"


def test_nacha_generator_achcli_failure():
    """
    M20: Validates that achcli failure raises RuntimeError (C3 fix verification).
    subprocess.run(check=True) raises CalledProcessError, which NachaGenerator
    catches and re-raises as RuntimeError.
    """
    dummy_narratives = [{"Amount": 5.00, "Description": "Test Payment"}]
    gen = NachaGenerator(dummy_narratives)

    # check=True means subprocess.run raises CalledProcessError on non-zero exit
    with patch(
        "src.generators.nacha_generator.subprocess.run",
        side_effect=subprocess.CalledProcessError(
            returncode=1,
            cmd=["achcli", "-reformat=ach", "/tmp/test.json"],
            stderr="achcli: invalid routing number"
        )
    ):
        with pytest.raises(RuntimeError, match="NACHA generation failed"):
            gen.generate(row_count=1, seed=99)


@pytest.mark.asyncio
async def test_minio_presigned_mock(s3_client):
    """Validates MinIO presigned URL generation via moto mock."""
    storage = MinioPresignedStorage()
    storage.s3_client = s3_client

    test_blob = b"Synthetic Bytecode Array"
    url = storage.upload_and_sign("synthetic_mock.dat", test_blob)

    assert url is not None
    assert "synthetic_mock.dat" in url

    response = s3_client.get_object(Bucket="finops-batches", Key="synthetic_mock.dat")
    assert response["Body"].read() == test_blob
