import pytest
from src.generators.nacha_generator import NachaGenerator
from src.infrastructure.minio_client import MinioPresignedStorage
import os

def test_nacha_generator_padding():
    """
    Pillar 12: Testing the Tester.
    Validates the rigorous 94-character Moov-io spoofing directly in isolation.
    """
    dummy_narratives = [{"Amount": 12.50, "Description": "Amazon Web Services"}]
    
    gen = NachaGenerator(dummy_narratives)
    payload = gen.generate(row_count=1, seed=42)
    
    lines = payload.split("\n")
    
    # Assert Header
    assert lines[0].startswith("101")
    
    # Every physical line in NACHA strictly requires modulus-10 94 character lengths.
    for line in lines:
        assert len(line) == 94, "Downstream Locale Parser will crash due to malformed NACHA line length"

@pytest.mark.asyncio
async def test_minio_presigned_mock(s3_client):
    """
    Validates generation matrix ejection sequence locally mapped through moto mock_aws
    """
    # Overriding the client within the storage to use our S3 Moto mock mapped by pytest
    storage = MinioPresignedStorage()
    storage.s3_client = s3_client
    
    test_blob = b"Synthetic Bytecode Array"
    url = storage.upload_and_sign("synthetic_mock.dat", test_blob)
    
    # Assert Presigned DNS injection 
    assert url is not None
    assert "synthetic_mock.dat" in url
    
    # Assert actual object insertion in the mocked S3 layer
    response = s3_client.get_object(Bucket="finops-batches", Key="synthetic_mock.dat")
    assert response["Body"].read() == test_blob
