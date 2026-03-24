import logging
import asyncio
from confluent_kafka import SerializingProducer
from confluent_kafka.serialization import StringSerializer
from confluent_kafka.schema_registry import SchemaRegistryClient
from confluent_kafka.schema_registry.avro import AvroSerializer

from src.infrastructure.schema_bootstrap import SYNTHETIC_AVRO_SCHEMA
from src.config import settings

logger = logging.getLogger(__name__)

class KafkaAvroEmitter:
    """
    Pillar 5: Serializing Producer.
    Directly binds Magic Byte and Schema ID to payload preventing Java Crash.
    """
    def __init__(self):
        schema_registry = SchemaRegistryClient({'url': settings.SCHEMA_REGISTRY_URL})
        
        self.avro_serializer = AvroSerializer(
            schema_registry_client=schema_registry,
            schema_str=SYNTHETIC_AVRO_SCHEMA,
            to_dict=lambda obj, ctx: obj
        )
        
        producer_conf = {
            'bootstrap.servers': settings.KAFKA_BROKERS,
            'key.serializer': StringSerializer('utf_8'),
            'value.serializer': self.avro_serializer,
            # Idempotence settings required for banking architecture limits
            'enable.idempotence': True,
            'acks': 'all'
        }
        
        self.producer = SerializingProducer(producer_conf)
        self.topic = "synthesis.files.generated"

    def emit_batch_event(self, event_data: dict, key: str = None):
        """ Fires exact Avro structure asynchronously. """
        if key is None:
            key = event_data.get('jobId', 'default')
            
        try:
            # Produce asynchronous payload using C headers
            self.producer.produce(topic=self.topic, key=key, value=event_data)
            self.producer.poll(0)
            logger.info(f"Avro Payload buffered for {self.topic} [Key: {key}]")
        except Exception as e:
            logger.error(f"Kafka Serializing Fail: {e}")

    def flush(self):
        self.producer.flush()
