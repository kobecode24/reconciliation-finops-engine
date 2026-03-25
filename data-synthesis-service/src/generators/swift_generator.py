import logging
from typing import List, Dict
from datetime import datetime
from src.math.temporal_mutator import TemporalMutator

logger = logging.getLogger(__name__)

class SwiftMutator:
    """
    Format Simulator: SWIFT MT940
    Target: MT940FormatParser.java
    Adversarial Logic: Overflows UETRs into unstructured Tag 86 relying on `+` delimiters
    to force boundary truncations.
    """
    def __init__(self, narratives: List[Dict]):
        self.narratives = narratives
        # M13 Fix: Use TemporalMutator for dynamic business-day dates
        self.temporal_engine = TemporalMutator(country_code="GB")

    def generate(self, row_count: int, seed: int) -> str:
        logger.info(f"Synthesizing {row_count} MT940 payloads with deterministic seed {seed}")
        
        # M13 Fix: Dynamic dates using TemporalMutator
        stmt_date = self.temporal_engine.next_business_day(datetime.utcnow().date())
        closing_date = self.temporal_engine.next_business_day(stmt_date)
        date_str = stmt_date.strftime("%y%m%d")
        close_str = closing_date.strftime("%y%m%d")
        
        output = []
        output.append("{1:F01BANKBEBBAXXX0000000000}{2:I940BANKGB2LAXXXN}{4:")
        output.append(":20:SYNTHESIS-REF")
        output.append(":25:GB29MIDL40051566554433")
        output.append(":28C:1/1")
        
        open_bal = 100000.00
        output.append(f":60F:C{date_str}GBP{open_bal:.2f}".replace('.', ','))
        
        count = 0
        current_bal = open_bal
        for tx in self.narratives:
            if count >= row_count: break
            
            amt = float(tx.get('Amount', 0))
            is_credit = "C" if amt >= 0 else "D"
            abs_amt = abs(amt)
            current_bal += amt
            
            desc = str(tx.get('Description', 'UNKNOWN'))
            
            # Tag 61: Statement Line
            output.append(f":61:{date_str}0101{is_credit}{abs_amt:.2f}NTRFNONREF//REF{count}".replace('.', ','))
            
            # Tag 86: Information to Account Owner (Adversarial Overflow + UETR)
            output.append(f":86:{desc[:20]}+UETR/b9195b12-9844-469b-8e11-e49aa01f5c69+OVERFLOW_{'A'*60}")
            count += 1
            
        output.append(f":62F:C{close_str}GBP{current_bal:.2f}".replace('.', ','))
        output.append("-}")
        
        return "\r\n".join(output)
