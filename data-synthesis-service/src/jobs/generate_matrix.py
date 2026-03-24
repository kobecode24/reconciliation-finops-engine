import logging
from celery import shared_task

from src.infrastructure.hf_ingestor import HuggingFaceIngestor
from src.generators.nacha_generator import NachaGenerator
from src.generators.swift_generator import SwiftMutator
from src.generators.zengin_generator import ZenginGenerator
from src.math.ledger_parity import evaluate_ledger_parity
from src.chaos.mutator import inject_deterministic_chaos
from src.database.audit_logger import DatabaseAuditLogger
from src.infrastructure.minio_client import MinioPresignedStorage
from src.infrastructure.kafka_producer import KafkaAvroEmitter

import hashlib
import asyncio

logger = logging.getLogger(__name__)

@shared_task(name="src.jobs.generate_matrix.matrix_job", bind=True)
def generate_matrix_job(self, format_type: str, row_count: int, seed: int = None):
    """
    The CPU-Bound core. Executes detached from the FastAPI web scope.
    """
    job_id = self.request.id or "dev_default_job"
    logger.info(f"Initiating Generation Matrix [Job:{job_id}]: format={format_type}, rows={row_count}, seed={seed}")
    
    # 1. Pipeline Execution Layers
    ingestor = HuggingFaceIngestor()
    narratives = ingestor.fetch_transaction_narratives(row_count)
    
    # 2. Format Generation Logic Switch
    payload = ""
    if format_type.upper() == "NACHA":
        generator = NachaGenerator(narratives)
        payload = generator.generate(row_count, seed)
    elif format_type.upper() == "MT940":
        generator = SwiftMutator(narratives)
        payload = generator.generate(row_count, seed)
    elif format_type.upper() == "ZENGIN":
        generator = ZenginGenerator(narratives)
        encoded_bytes = generator.generate(row_count, seed)
        payload = encoded_bytes.decode('shift_jis', errors='replace') # Held purely for testing transport string
    else:
        payload = f"UNSUPPORTED FORMAT FALLBACK {format_type}"
    
    # 3. Deterministic Chaos Injection
    mutated_payload = inject_deterministic_chaos(payload, seed)
    payload_bytes = mutated_payload.encode('utf-8')
    
    # 4. Storage & Ejection (MinIO Presigned URL)
    minio_client = MinioPresignedStorage()
    object_key = f"synthetic_{format_type.lower()}_{job_id}_{seed}.dat"
    presigned_url = minio_client.upload_and_sign(object_key, payload_bytes)
    
    # 5. Cryptographic Hashing
    sha256_hash = hashlib.sha256(payload_bytes).hexdigest()
    
    # 6. Database Auditing 
    # Use Asyncio to run the async pg logger within the sync Celery worker
    db = DatabaseAuditLogger()
    asyncio.run(
        db.log_generation(job_id, format_type, row_count, seed, sha256_hash, object_key)
    )
    
    # 7. Kafka Avro Ejection
    kafka_producer = KafkaAvroEmitter()
    event_data = {
        "jobId": job_id,
        "formatType": format_type,
        "rowCount": row_count,
        "s3ObjectKey": object_key,
        "presignedUrl": presigned_url,
        "sha256Hash": sha256_hash
    }
    kafka_producer.emit_batch_event(event_data, key=job_id)
    kafka_producer.flush()
    
    logger.info(f"Generation Complete & Bootstrapped across Data Liquidity layers -> {object_key}")
    
    return {
        "status": "COMPLETED",
        "format": format_type,
        "rows": row_count,
        "minio_url": presigned_url,
        "sha256": sha256_hash,
        "seed": seed
    }
