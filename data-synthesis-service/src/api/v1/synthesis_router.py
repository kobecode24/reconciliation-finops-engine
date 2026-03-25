from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel
import uuid
import random
from typing import Optional

from src.main import verify_jwt
from src.jobs.generate_matrix import generate_matrix_job
from src.database.audit_logger import DatabaseAuditLogger

router = APIRouter(
    prefix="/api/v1/synthesize",
    tags=["synthesis"],
    dependencies=[Depends(verify_jwt)]
)

class SynthesisRequest(BaseModel):
    format_type: str  # e.g., "NACHA", "MT940", "CNAB240"
    row_count: int = 1000

@router.post("")
async def trigger_synthesis(req: SynthesisRequest):
    """
    Initiates a massively parallel generation matrix decoupled via Celery.
    Returns HTTP 202 instantly.
    """
    job_id = str(uuid.uuid4())
    # Generate cryptographic initial seed if not provided
    initial_seed = random.randint(1000, 999999)
    
    # Push to Celery
    task = generate_matrix_job.apply_async(
        args=[req.format_type, req.row_count, initial_seed],
        task_id=job_id
    )
    
    return {
        "message": "Generation accepted into background queues.",
        "job_id": job_id,
        "seed_tracked": initial_seed
    }

@router.post("/replay/{job_id}")
async def replay_synthesis(job_id: str):
    """
    H7 Fix: Cryptographic Reproducibility — Pillar 3.
    Queries the audit trail for the original seed + parameters,
    then re-dispatches an identical generation with a new job_id.
    """
    db = DatabaseAuditLogger()
    original = db.get_job_by_id(job_id)
    
    if not original:
        raise HTTPException(status_code=404, detail=f"Job {job_id} not found in audit trail.")
    
    replay_job_id = str(uuid.uuid4())
    
    # Re-dispatch with the EXACT same seed, format, and row_count
    generate_matrix_job.apply_async(
        args=[original["format_type"], original["row_count"], original["prng_seed"]],
        task_id=replay_job_id
    )
    
    return {
        "status": "REPLAYING",
        "replay_job_id": replay_job_id,
        "original_job_id": job_id,
        "original_seed": original["prng_seed"],
        "original_sha256": original["sha256_hash"],
        "message": "Deterministic replay dispatched. Output will be byte-identical if data hasn't changed."
    }
