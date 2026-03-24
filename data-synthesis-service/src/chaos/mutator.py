import logging
import random

logger = logging.getLogger(__name__)

def inject_deterministic_chaos(payload: str, seed: int) -> str:
    """
    Module J: The Adversarial "Dirty Data" Factory.
    Target: LocaleAwareParser.java#98 and generalized upstream boundary validators.
    """
    random.seed(seed)
    
    mutations = [
        # Adversarial Trap 1: Non-Breaking Spaces wiping out string.trim() boundaries
        lambda p: p.replace(" ", "\u00A0", 2),
        
        # Adversarial Trap 2: Invisible Zero-Width Joiners destroying Java length() limits
        lambda p: p[:20] + "\u200D" + p[20:],
        
        # Adversarial Trap 3: Malformed CSV carriage injections
        lambda p: p.replace(",", '","') if "," in p else p
    ]
    
    # 5% global base disruption index
    if random.random() < 0.05:
        mutation = random.choice(mutations)
        logger.info(f"Chaos Mutator Engaged (Seed {seed}) -> Injecting adversarial string logic.")
        return mutation(payload)
        
    return payload
