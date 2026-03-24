import os
import pytest
import boto3
from moto import mock_aws

@pytest.fixture(scope="function")
def aws_credentials():
    """Mocked AWS Credentials for moto."""
    os.environ["AWS_ACCESS_KEY_ID"] = "testing"
    os.environ["AWS_SECRET_ACCESS_KEY"] = "testing"
    os.environ["AWS_SECURITY_TOKEN"] = "testing"
    os.environ["AWS_SESSION_TOKEN"] = "testing"
    os.environ["AWS_DEFAULT_REGION"] = "us-east-1"
    os.environ["MINIO_URL"] = "http://localhost:9000"

@pytest.fixture(scope="function")
def s3_client(aws_credentials):
    with mock_aws():
        # Physical implementation of Boto3 override logic inside pytest Isolation
        conn = boto3.client("s3", region_name="us-east-1")
        conn.create_bucket(Bucket="finops-batches")
        yield conn
