import os
import logging

# We must mathematically disable the Air-Gap BEFORE the datasets library initializes!
original_offline_state = os.environ.get("HF_DATASETS_OFFLINE")
os.environ["HF_DATASETS_OFFLINE"] = "0"
from datasets import load_dataset

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

def prefetch_huggingface_datasets():
    """
    Pillar 13: Neutralizes the 'Air-Gapped Cold Start' Trap.
    Executes BEFORE Uvicorn and Alembic to force-download the payload cache.
    """
    logger.info("HF Pre-flight Initialization: Forcing temporary online state...")

    try:
        logger.info("Pulling mitulshah/transaction-categorization payload directly to cache volume...")
        # Automatically targets /app/data/hf_cache via the HF_HOME env or explicitly here
        _ = load_dataset("mitulshah/transaction-categorization", cache_dir="/app/data/hf_cache")
        logger.info("Dataset successfully downloaded and locked to physical disk volume.")
    except Exception as e:
        logger.error(f"Failed to prefetch dataset: {e}")
    finally:
        if original_offline_state:
            os.environ["HF_DATASETS_OFFLINE"] = original_offline_state
            logger.info("Restored strict Offline Security Air-Gap.")

if __name__ == "__main__":
    prefetch_huggingface_datasets()
