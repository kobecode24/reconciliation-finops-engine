import os
import boto3
import logging
from src.config import settings

logger = logging.getLogger(__name__)

class MinioPresignedStorage:
    """
    Pillar 7/8: MinIO ILM Storage & Docker DNS Routing
    """
    def __init__(self):
        # Day 0 Trap Fix 1: Hardcoding endpoint_url mapped to native Docker Bridge
        self.s3_client = boto3.client(
            's3',
            endpoint_url=settings.MINIO_URL,
            aws_access_key_id=os.getenv("MINIO_ROOT_USER", "finops_minio"),
            aws_secret_access_key=os.getenv("MINIO_ROOT_PASSWORD", "minio_secret_key"),
            config=boto3.session.Config(signature_version='s3v4')
        )
        self.bucket = "finops-batches"

    def initialize_ilm_rules(self):
        """ Configures 1-Day TTL Garbage Collection across the physical Bucket """
        logger.info("Initializing Object Expiration (Garbage Collection ILM)")
        try:
            self.s3_client.put_bucket_lifecycle_configuration(
                Bucket=self.bucket,
                LifecycleConfiguration={
                    'Rules': [
                        {
                            'Expiration': {'Days': 1},
                            'ID': 'FinopsBatchEviction',
                            'Filter': {'Prefix': ''},
                            'Status': 'Enabled'
                        }
                    ]
                }
            )
            logger.info("ILM 1-Day TTL configured onto MinIO finops-batches.")
        except Exception as e:
            logger.error(f"Failed to implement MinIO ILM: {e}")

    def upload_and_sign(self, key: str, data: bytes) -> str:
        """ Pushes bytecode into MinIO, returning a DNS-valid internal Presigned URL."""
        self.s3_client.put_object(Bucket=self.bucket, Key=key, Body=data)
        
        url = self.s3_client.generate_presigned_url(
            ClientMethod='get_object',
            Params={'Bucket': self.bucket, 'Key': key},
            ExpiresIn=3600
        )
        return url
