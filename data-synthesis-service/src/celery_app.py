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

from celery.signals import worker_process_init

@worker_process_init.connect(weak=False)
def init_celery_tracing(*args, **kwargs):
    """
    Hooks the OpenTelemetry Instrumentor strictly post-fork.
    Prevents Python 3.12 `ContextVar` pointer detachment anomalies inside Celery `prefork` memory.
    """
    if os.getenv("OTEL_EXPORTER_OTLP_ENDPOINT"):
        CeleryInstrumentor().instrument()
