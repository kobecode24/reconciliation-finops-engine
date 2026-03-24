import os
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, ConfigDict
import ollama
from typing import Optional, List

from src.main import verify_jwt
from src.config import settings

router = APIRouter(
    prefix="/api/v1/extract",
    tags=["vlm-extraction"],
    dependencies=[Depends(verify_jwt)]
)

class ExtractionRequest(BaseModel):
    image_base64: str

class ExtractedTransaction(BaseModel):
    transaction_date: str
    amount: float
    currency: str
    reference: Optional[str]

class ExtractedMatrixSchema(BaseModel):
    transactions: List[ExtractedTransaction]

@router.post("/unstructured-pdf", response_model=ExtractedMatrixSchema)
async def extract_via_vlm(req: ExtractionRequest):
    """
    Leverages Native Ollama Structured Outputs (Pydantic formats)
    to enforce geometric interpretation of unstructured bank PDFs.
    """
    client = ollama.Client(host=settings.OLLAMA_HOST)
    
    # Day-0 Trap: VLM Hallucination Guardrails mapping
    system_prompt = (
        "You are a rigid extraction logic gate processing an OCR matrix. "
        "You must format ALL dates strictly as YYYY-MM-DD. "
        "You must ignore pagination metadata. If a value is obscured or missing, "
        "you MUST output null. Do not invent numbers."
    )
    
    try:
        response = client.chat(
            model='qwen2.5',
            messages=[
                {'role': 'system', 'content': system_prompt},
                {'role': 'user', 'content': 'Parse the provided geometric image.', 'images': [req.image_base64]}
            ],
            # Day-0 Trap: Native Pydantic schema enforcement (Late 2024 SOTA)
            format=ExtractedMatrixSchema.model_json_schema()
        )
        return ExtractedMatrixSchema.model_validate_json(response['message']['content'])
    except Exception as e:
        raise HTTPException(status_code=500, detail=str(e))
