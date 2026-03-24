import os

class Config:
    MINIO_URL = os.getenv("MINIO_URL", "http://localhost:9000")
    OLLAMA_HOST = os.getenv("OLLAMA_HOST", "http://localhost:11434")
    KAFKA_BROKERS = os.getenv("KAFKA_BROKERS", "localhost:29092")
    SCHEMA_REGISTRY_URL = os.getenv("SCHEMA_REGISTRY_URL", "http://localhost:8081")
    REDIS_URL = os.getenv("REDIS_URL", "redis://localhost:6379/0")
    POSTGRES_DSN = os.getenv(
        "POSTGRES_DSN", "postgresql+asyncpg://finops:finops_secret@localhost:5433/finops"
    )
    KEYCLOAK_CERTS_URL = os.getenv(
        "KEYCLOAK_CERTS_URL", "http://localhost:8180/realms/finops/protocol/openid-connect/certs"
    )
    HF_DATASETS_OFFLINE = os.getenv("HF_DATASETS_OFFLINE", "0")
    OTEL_EXPORTER_OTLP_ENDPOINT = os.getenv("OTEL_EXPORTER_OTLP_ENDPOINT", "http://localhost:4317")

settings = Config()
