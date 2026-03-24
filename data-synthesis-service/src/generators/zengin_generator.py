import logging
from typing import List, Dict

logger = logging.getLogger(__name__)

class ZenginGenerator:
    """
    Format Simulator: ZENGIN (Japan)
    Target: EncodingDetector.java
    Adversarial Logic: Hard-encodes entirely into Shift-JIS rendering half-width Katakana payload
    to force downstream UTF-8 fallback collapse.
    """
    def __init__(self, narratives: List[Dict]):
        self.narratives = narratives

    def generate(self, row_count: int, seed: int) -> bytes:
        logger.info(f"Synthesizing {row_count} ZENGIN payloads (Shift-JIS) with seed {seed}")
        
        output_lines = []
        # Header (1)
        output_lines.append("12101234567           ")
        
        count = 0
        for tx in self.narratives:
            if count >= row_count: break
            
            # Using basic Katakana mapping representing transaction flows
            # 2 = Data Record, Bank Code, Branch, Amt
            amt = str(int(abs(float(tx.get('Amount', 0))))).zfill(10)
            katakana_name = "ﾃｽﾄｼﾞｷﾞｮｳ" # Half-width literal matching Japanese testing
            
            output_lines.append(f"2012301211234567   {amt}{katakana_name}".ljust(120))
            count += 1
            
        # Trailer (8)
        output_lines.append(f"8{str(row_count).zfill(6)}".ljust(120))
        # End (9)
        output_lines.append("9".ljust(120))
        
        raw_text = "\r\n".join(output_lines)
        
        # Pillar 6: Hard-encoding execution into Shift-JIS bypassing standard Unicode logic
        return raw_text.encode('shift_jis', errors='replace')
