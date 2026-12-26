"""Creates the files, hands them to the worker and keeps track of what became of them."""
from __future__ import annotations

import json
import logging
import threading
import uuid
from dataclasses import asdict
from datetime import UTC, date, datetime
from typing import Any

import boto3
import redis
from botocore.config import Config
from confluent_kafka import Consumer, Producer

from src import config, formats, privacy, scenario
from src.security import User

log = logging.getLogger(__name__)

GENERATED_TOPIC = "synthesis.files.generated"
FEEDBACK_TOPIC = "synthesis.feedback"
_KEEP_SECONDS = 7 * 24 * 3600


class Jobs:
    def __init__(self) -> None:
        self._s3 = boto3.client("s3", endpoint_url=config.MINIO_URL, aws_access_key_id=config.MINIO_USER,
                                aws_secret_access_key=config.MINIO_PASSWORD, region_name="us-east-1",
                                config=Config(s3={"addressing_style": "path"}))
        self._redis = redis.Redis.from_url(config.REDIS_URL, decode_responses=True)
        self._producer = Producer({"bootstrap.servers": config.KAFKA_BROKERS, "enable.idempotence": True})

    def create(self, user: User, format_name: str, size: int, seed: int, broken: bool) -> dict[str, Any]:
        job_id = str(uuid.uuid4())
        story, files = build(format_name, size, seed, broken, datetime.now(UTC).date())
        created = []
        for side, name, content in files:
            key = f"synthetic/{user.tenant}/{job_id}/{name}"
            self._s3.put_object(Bucket=config.BUCKET, Key=key, Body=content, Metadata={"synthetic": "true"})
            created.append({"batchId": str(uuid.uuid4()), "side": side, "fileName": name, "objectKey": key,
                            "sizeBytes": len(content)})
        job = {
            "jobId": job_id, "tenantId": user.tenant, "requestedBy": user.id, "format": format_name,
            "size": size, "seed": seed, "broken": broken, "accountName": f"Demo {format_name} {job_id[:8]}",
            "currency": story.currency, "files": created,
            # A broken file cannot be reconciled, so there is no result to compare with
            "expected": None if broken else asdict(story.expected),
        }
        self._redis.set(f"synthesis:job:{job_id}", json.dumps(job), ex=_KEEP_SECONDS)
        self._producer.produce(GENERATED_TOPIC, key=job_id, value=json.dumps(job))
        if self._producer.flush(10):
            raise RuntimeError("Kafka did not accept the event")
        return job

    def get(self, job_id: str, tenant: str) -> dict[str, Any] | None:
        stored = self._redis.get(f"synthesis:job:{job_id}")
        job: dict[str, Any] | None = json.loads(stored) if stored else None
        if job is None or job["tenantId"] != tenant:
            return None
        for file in job["files"]:
            feedback = self._redis.get(f"synthesis:batch:{file['batchId']}")
            file["result"] = json.loads(feedback) if feedback else None
        return job

    def listen(self, stop: threading.Event) -> None:
        """Stores what the worker says about each file."""
        consumer = Consumer({"bootstrap.servers": config.KAFKA_BROKERS, "group.id": "data-synthesis",
                             "auto.offset.reset": "earliest", "enable.auto.commit": False})
        consumer.subscribe([FEEDBACK_TOPIC])
        try:
            while not stop.is_set():
                message = consumer.poll(1.0)
                if message is None:
                    continue
                if message.error():
                    log.warning("Kafka: %s", message.error())
                    continue
                self.store_feedback(message.value())
                consumer.commit(message=message, asynchronous=False)
        finally:
            consumer.close()

    def store_feedback(self, value: bytes | str | None) -> None:
        try:
            feedback = json.loads(value or "")
            batch = feedback["batchId"]
        except (ValueError, KeyError, TypeError):
            log.error("Unreadable feedback skipped: %.200s", value)
            return
        if feedback.get("status") == "FAILED":
            log.warning("The worker could not read %s: %s", feedback.get("fileName"), feedback.get("error"))
        self._redis.set(f"synthesis:batch:{batch}", json.dumps(feedback), ex=_KEEP_SECONDS)


def build(format_name: str, size: int, seed: int, broken: bool, today: date) -> tuple[scenario.Scenario, list[tuple[str, str, bytes]]]:
    """:return: the scenario and the files as (side, name, content)"""
    bank_format = formats.FORMATS[format_name]
    story = scenario.create(size, seed, bank_format.currency, today, bank_format.direction)
    if format_name == "ABA":
        # All payments of an ABA file have one date; the invoices must fit to it
        latest = story.bank[-1].day
        story.ledger = [scenario.Entry(latest, e.amount, e.name, e.reference) for e in story.ledger]
    bank = bank_format.write(story)
    if broken:
        bank = formats.damage(format_name, bank)
    files = [("BANK", f"synthetic-bank-{seed}.{bank_format.extension}", bank),
             ("ERP", f"synthetic-ledger-{seed}.csv", formats.ledger_csv(story))]
    for _, name, content in files:
        problems = privacy.findings(content.decode("latin-1")) if not name.endswith(".xlsx") else []
        if problems:
            raise RuntimeError(f"{name} contains what looks like personal data: {problems[0]}")
    return story, files
