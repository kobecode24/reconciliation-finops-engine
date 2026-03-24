import logging
from datasets import load_dataset
from typing import List, Dict

logger = logging.getLogger(__name__)

class HuggingFaceIngestor:
    """
    Pillar 4: The Payload Layer.
    Extracts real narratives from offline HuggingFace memory models to feed The Envelopes.
    """
    def __init__(self):
        # We assume hf_prefetch.py already ran; HF_DATASETS_OFFLINE=1 is enforced.
        self.dataset_id = "mitulshah/transaction-categorization"
        self.cache_dir = "/app/data/hf_cache"

    def fetch_transaction_narratives(self, count: int) -> List[Dict]:
        logger.info(f"Loading {count} realistic transaction narratives from offline cache.")
        try:
            dataset = load_dataset(self.dataset_id, cache_dir=self.cache_dir, split="train")
            # Select random offline batches mirroring the physical matrix count
            sample = dataset.shuffle().select(range(min(count, len(dataset))))
            return [row for row in sample]
        except Exception as e:
            logger.error(f"HF Ingestor Error (Are we completely offline on a cold boot?): {e}")
            logger.warning("Falling back to deterministic offline memory generation to satisfy clearing rules.")
            return [{"Amount": "149.99", "Description": f"OFFLINE SYNTHESIS {i}"} for i in range(count)]
