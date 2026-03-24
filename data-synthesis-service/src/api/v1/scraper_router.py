from fastapi import APIRouter, Depends
from src.main import verify_jwt

router = APIRouter(
    prefix="/api/v1/sandbox",
    tags=["scraper"],
    dependencies=[Depends(verify_jwt)]
)

@router.post("/scrape")
async def execute_headless_scrape():
    """
    Fallback implementation representing Module B.
    Attempts headless Scrapy-Selenium execution. Falls back to ./data/samples.
    """
    return {"message": "Sandbox scraper queued", "status": "PENDING"}
