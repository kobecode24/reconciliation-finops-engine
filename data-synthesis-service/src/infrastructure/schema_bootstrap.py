import logging
from confluent_kafka.schema_registry import SchemaRegistryClient, Schema
from src.config import settings

logger = logging.getLogger(__name__)

SYNTHETIC_AVRO_SCHEMA = """
{
  "type": "record",
  "name": "SyntheticBatchEvent",
  "namespace": "com.finops.events",
  "fields": [
    {"name": "jobId", "type": "string"},
    {"name": "formatType", "type": "string"},
    {"name": "rowCount", "type": "int"},
    {"name": "s3ObjectKey", "type": "string"},
    {"name": "presignedUrl", "type": "string"},
    {"name": "sha256Hash", "type": "string"}
  ]
}
"""

def bootstrap_kafka_schema():
    """
    Pillar 8: The Schema Chicken-and-Egg Fix.
    Forces the Confluent Schema Registry to accept the Avro format 
    before FastAPI allows a single generation request to succeed.
    """
    logger.info(f"Targeting Confluent Schema Registry at {settings.SCHEMA_REGISTRY_URL}")
    registry = SchemaRegistryClient({'url': settings.SCHEMA_REGISTRY_URL})
    schema = Schema(SYNTHETIC_AVRO_SCHEMA, schema_type="AVRO")
    
    try:
        subject_name = "synthesis.files.generated-value"
        schema_id = registry.register_schema(subject_name, schema)
        logger.info(f"Successfully locked Avro Schema '{subject_name}' -> ID: {schema_id}")
    except Exception as e:
        logger.error(f"FATAL: Schema Registry bootstrap failed: {e}")

if __name__ == "__main__":
    bootstrap_kafka_schema()
