import logging
import random
from typing import List, Dict

logger = logging.getLogger(__name__)

# M15 Fix: Expanded adversarial mutation catalog (was: 1 type, now: 5 types)
# Unicode codepoints used for parser adversarial testing
_ZWJ = "\u200D"          # Zero Width Joiner — breaks tokenizers
_ZWNJ = "\u200C"         # Zero Width Non-Joiner — breaks word boundary detection
_ZWS = "\u200B"           # Zero Width Space — invisible split point
_NBSP = "\u00A0"          # Non-Breaking Space — breaks string.trim() invariants
_BOM = "\uFEFF"           # Byte Order Mark — breaks UTF-8 header parsing
_HOMOGLYPHS = {           # Confusable Latin ↔ Cyrillic substitutions
    "a": "\u0430",        # Cyrillic а (looks identical to Latin a)
    "e": "\u0435",        # Cyrillic е
    "o": "\u043E",        # Cyrillic о
    "c": "\u0441",        # Cyrillic с
    "p": "\u0440",        # Cyrillic р
}

def inject_deterministic_chaos(payload: str, seed: int) -> str:
    """
    Module J: The Adversarial "Dirty Data" Factory.
    Target: LocaleAwareParser.java#98 and generalized upstream boundary validators.
    Mutates the raw generated strings POST-ACHCLI to exercise parser edge cases.
    
    5 mutation types at 5% disruption index each:
    1. NBSP injection — breaks string.trim() length invariants
    2. ZWJ/ZWNJ injection — breaks tokenizer word boundaries  
    3. Homoglyph substitution — breaks exact-match comparisons
    4. BOM prefix injection — breaks UTF-8 header parsing
    5. Field truncation — breaks fixed-width column parsers
    """
    rng = random.Random(seed)
    mutations_applied = []
    
    # Mutation 1: Non-Breaking Spaces (original, improved)
    if rng.random() < 0.05:
        payload = payload.replace(" ", _NBSP, 3)
        mutations_applied.append("NBSP")
    
    # Mutation 2: Zero-Width Joiner injection between characters
    if rng.random() < 0.05:
        lines = payload.split("\n")
        if len(lines) > 2:
            target_line = rng.randint(1, min(len(lines) - 1, 5))
            line = lines[target_line]
            if len(line) > 10:
                pos = rng.randint(5, len(line) - 5)
                lines[target_line] = line[:pos] + _ZWJ + _ZWNJ + line[pos:]
                payload = "\n".join(lines)
                mutations_applied.append("ZWJ_INJECT")
    
    # Mutation 3: Homoglyph substitution (Cyrillic confusables)
    if rng.random() < 0.05:
        chars = list(payload)
        for i in range(min(3, len(chars))):
            idx = rng.randint(0, len(chars) - 1)
            lower = chars[idx].lower()
            if lower in _HOMOGLYPHS:
                chars[idx] = _HOMOGLYPHS[lower]
        payload = "".join(chars)
        mutations_applied.append("HOMOGLYPH")
    
    # Mutation 4: BOM prefix on a random line
    if rng.random() < 0.05:
        lines = payload.split("\n")
        if lines:
            target = rng.randint(0, min(len(lines) - 1, 3))
            lines[target] = _BOM + lines[target]
            payload = "\n".join(lines)
            mutations_applied.append("BOM_PREFIX")
    
    # Mutation 5: Field truncation (simulate network cutoff)
    if rng.random() < 0.05:
        lines = payload.split("\n")
        if len(lines) > 5:
            target = rng.randint(3, len(lines) - 2)
            if len(lines[target]) > 20:
                cut_point = rng.randint(10, len(lines[target]) - 5)
                lines[target] = lines[target][:cut_point]
                payload = "\n".join(lines)
                mutations_applied.append("TRUNCATION")
    
    if mutations_applied:
        logger.info(f"Chaos Mutator Engaged (Seed {seed}) -> Applied: {', '.join(mutations_applied)}")
    
    return payload
