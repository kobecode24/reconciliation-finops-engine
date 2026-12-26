"""Test data for the reconciliation: a bank statement and the matching ledger export."""
from __future__ import annotations

import logging
import random
import threading
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from typing import Any, Literal, cast

from fastapi import Depends, FastAPI, HTTPException, Request
from pydantic import BaseModel, Field

from src.formats import FORMATS
from src.jobs import Jobs
from src.security import User, current_user

logging.basicConfig(level=logging.INFO)


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncIterator[None]:
    app.state.jobs = Jobs()
    stop = threading.Event()
    listener = threading.Thread(target=app.state.jobs.listen, args=(stop,), name="feedback", daemon=True)
    listener.start()
    yield
    stop.set()
    listener.join(5)


app = FastAPI(title="FinOps test data", version="2.0.0", lifespan=lifespan, docs_url="/synthesize-docs",
              openapi_url="/api/v1/synthesize/openapi.json")


class SynthesisRequest(BaseModel):
    format: Literal["MT940", "CAMT053", "BAI2", "NACHA", "ABA", "CFONB120", "CNAB", "CSV", "XLSX"] = "MT940"
    size: int = Field(40, ge=7, le=5000, description="Number of business cases")
    seed: int | None = Field(None, ge=0, le=2**31 - 1, description="The same seed gives the same data")
    broken: bool = Field(False, description="Damage the bank file, to see how the error is reported")


def _jobs(request: Request) -> Jobs:
    return cast(Jobs, request.app.state.jobs)


@app.post("/api/v1/synthesize", status_code=202)
def synthesize(body: SynthesisRequest, request: Request, user: User = Depends(current_user)) -> dict[str, Any]:
    seed = body.seed if body.seed is not None else random.randrange(2**31)
    return _jobs(request).create(user, body.format, body.size, seed, body.broken)


@app.get("/api/v1/synthesize/formats")
def list_formats(_: User = Depends(current_user)) -> list[str]:
    return list(FORMATS)


@app.get("/api/v1/synthesize/{job_id}")
def status(job_id: str, request: Request, user: User = Depends(current_user)) -> dict[str, Any]:
    job = _jobs(request).get(job_id, user.tenant)
    if job is None:
        raise HTTPException(404, "Unknown or expired job")
    return job


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok"}
