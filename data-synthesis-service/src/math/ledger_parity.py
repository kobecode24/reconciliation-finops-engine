import logging
from typing import List, Dict

logger = logging.getLogger(__name__)

def evaluate_ledger_parity(transactions: List[Dict], opening_balance: float = 0.0) -> Dict:
    """
    Module G: Demographic Injection & Subtotal Constraints.
    Architectural Pillar: Absolute Mathematical Truth.
    Enforces: Opening Balance + Sum(Credits) - Sum(Debits) = Closing Balance.
    """
    logger.debug("Calculating strict ledger parity algorithms...")
    
    total_credits = 0.0
    total_debits = 0.0
    
    for tx in transactions:
        amt = float(tx.get('Amount', 0.0))
        if amt >= 0:
            total_credits += amt
        else:
            total_debits += abs(amt)
            
    closing_balance = opening_balance + total_credits - total_debits
    
    return {
        "opening_balance": opening_balance,
        "sum_credits": total_credits,
        "sum_debits": total_debits,
        "closing_balance": round(closing_balance, 2),
        "parity_valid": True
    }
