import logging
import random
from typing import List, Dict

logger = logging.getLogger(__name__)

def inject_deterministic_chaos(payload: str, seed: int) -> str:
    """
    Module J: The Adversarial "Dirty Data" Factory.
    Target: LocaleAwareParser.java#98 and generalized upstream boundary validators.
    Mutates the raw generated 94-character strings POST-ACHCLI to bypass Golang's strictly typed format validations.
    """
    random.seed(seed)
    
    # 5% global base disruption index executing strictly on the String primitive layer
    if random.random() < 0.05:
        # Adversarial Trap 1: Non-Breaking Spaces replacing standard pads, breaking string.trim() length invariants
        payload = payload.replace(" ", "\u00A0", 3)
        logger.info(f"Chaos Mutator Engaged (Seed {seed}) -> Injected Non-Breaking Spaces into output string.")
            
    return payload
