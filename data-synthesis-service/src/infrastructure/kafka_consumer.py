import logging
import json
import boto3
import os
from confluent_kafka import Consumer, KafkaError
from src.config import settings

logger = logging.getLogger(__name__)

class FinopsFeedbackConsumer:
    """
    Pillar 9: Kafka Pruning & Traceback Hunts.
    Listens to Java upstream ACKs/NACKs ensuring local Disk health 
    and feeding stacktraces to the AI retuner.
    """
    def __init__(self):
        self.conf = {
            'bootstrap.servers': settings.KAFKA_BROKERS,
            'group.id': 'synthetic-feedback-hunter',
            'auto.offset.reset': 'earliest'
        }
        self.consumer = Consumer(self.conf)
        self.consumer.subscribe([
            'synthesis.files.consumed', 
            'synthesis.feedback.errors'
        ])
        
        self.s3_client = boto3.client(
            's3', 
            endpoint_url=settings.MINIO_URL,
            aws_access_key_id=os.getenv("MINIO_ROOT_USER", "finops_minio"),
            aws_secret_access_key=os.getenv("MINIO_ROOT_PASSWORD", "minio_secret_key")
        )
        self.bucket = "finops-batches"

    def run_hunter_loop(self):
        logger.info("Feedback Hunter Loop engaged across Java Kafka matrices.")
        try:
            while True:
                msg = self.consumer.poll(timeout=1.0)
                if msg is None: continue
                if msg.error():
                    if msg.error().code() == KafkaError._PARTITION_EOF: continue
                    logger.error(f"Hunter Loop Error: {msg.error()}")
                    continue
                
                topic = msg.topic()
                try:
                    payload = json.loads(msg.value().decode('utf-8'))
                    
                    if topic == 'synthesis.files.consumed':
                        # Validated! Execute MinIO Blob Pruning
                        object_key = payload.get('s3ObjectKey')
                        if object_key:
                            self.s3_client.delete_object(Bucket=self.bucket, Key=object_key)
                            logger.info(f"ACK Pruned: Eradicated blob {object_key} freeing physical disk space.")
                    
                    elif topic == 'synthesis.feedback.errors':
                        # Java crashed! Extract Traceback for Ollama Retuning
                        logger.error(f"Detected Downstream Parsing Failure for Job {payload.get('jobId')}")
                        logger.error(f"Traceback Captured: {payload.get('traceback')}")
                        
                        # Eject to AI module for algorithmic logic adjustment
                        from src.ai.feedback_retuner import RetuneGuardrails
                        RetuneGuardrails.analyze_stacktrace(payload.get('traceback'))
                        
                except Exception as ex:
                    logger.error(f"Payload processing fail in Hunter Loop: {ex}")
                    
        except KeyboardInterrupt:
            pass
        finally:
            self.consumer.close()

if __name__ == "__main__":
    FinopsFeedbackConsumer().run_hunter_loop()
