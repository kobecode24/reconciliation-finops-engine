import os
from celery import Celery
from src.config import settings
from opentelemetry.instrumentation.celery import CeleryInstrumentor

# Initialize Celery explicitly relying on the REDIS core decouple broker
celery_app = Celery(
    "synthetic_worker",
    broker=settings.REDIS_URL,
    backend=settings.REDIS_URL,
    include=["src.jobs.generate_matrix"] # Import the tasks module
)

celery_app.conf.update(
    task_serializer="json",
    accept_content=["json"],
    result_serializer="json",
    timezone="UTC",
    enable_utc=True,
)

# Active OpenTelemetry hooks into the decoupled background worker
if os.getenv("OTEL_EXPORTER_OTLP_ENDPOINT"):
    CeleryInstrumentor().instrument()
