import os

KAFKA_BROKERS = os.getenv("KAFKA_BROKERS", "localhost:9092")
REDIS_URL = os.getenv("REDIS_URL", "redis://:redis_secret@localhost:6379/0")
MINIO_URL = os.getenv("MINIO_URL", "http://localhost:9000")
MINIO_USER = os.getenv("MINIO_ROOT_USER", "finops_minio")
MINIO_PASSWORD = os.getenv("MINIO_ROOT_PASSWORD", "minio_secret_key")
BUCKET = os.getenv("MINIO_BUCKET", "finops-batches")
# Must equal the 'iss' of the tokens, the Keycloak URL the browser uses
ISSUER = os.getenv("KEYCLOAK_ISSUER_URI", "http://localhost:8180/realms/finops")
JWKS_URL = os.getenv("KEYCLOAK_JWKS_URI", f"{ISSUER}/protocol/openid-connect/certs")
