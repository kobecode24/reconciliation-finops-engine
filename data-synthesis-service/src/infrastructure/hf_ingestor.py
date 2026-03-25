import logging
from datasets import load_dataset
from typing import List, Dict

logger = logging.getLogger(__name__)

class HuggingFaceIngestor:
    """
    Pillar 4: The Payload Layer (Offline Parquet Backend).
    Extracts real narratives directly from the baked immutable image layer.
    """
    def __init__(self):
        # HF_DATASETS_OFFLINE=1 is globally enforced via Air-Gap perimeters.
        # We explicitly target the root-owned, read-only Parquet chunks.
        self.data_files = "/app/data/mitulshah/**/*.parquet"

    def fetch_transaction_narratives(self, count: int, seed: int = None) -> List[Dict]:
        logger.info(f"Loading {count} realistic transaction narratives from offline baked Parquet.")
        try:
            # Explicit positional builder requirement ("parquet") for offline Arrow compilation
            dataset = load_dataset("parquet", data_files=self.data_files, split="train")
            
            # Select random offline batches deterministically tracking the PRNG seed matrix
            if seed is not None:
                dataset = dataset.shuffle(seed=seed)
            else:
                dataset = dataset.shuffle()
            
            sample = dataset.select(range(min(count, len(dataset))))
            return [row for row in sample]
        except Exception as e:
            logger.error(f"Fatal Zero-Trust Parquet Parity Error (File Integrity Compromised): {e}")
            raise
