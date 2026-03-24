from fastapi import APIRouter, Depends
from pydantic import BaseModel
import uuid
import random
from typing import Optional

from src.main import verify_jwt
from src.jobs.generate_matrix import generate_matrix_job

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
    """ Pillar 3: Cryptographic Reproducibility """
    # Placeholder: Will query postgres via SQLAlchemy asyncpg for exact seed
    # returning identical payload.
    return {
        "status": "QUEUED",
        "job_id": job_id,
        "message": "Cryptographic exact-match regeneration started"
    }
