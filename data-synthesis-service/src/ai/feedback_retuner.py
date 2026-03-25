import logging
import json
import os
from datetime import datetime, timezone
import ollama
from src.config import settings

logger = logging.getLogger(__name__)

RULES_PATH = "/app/data/rules.json"

class RetuneGuardrails:
    """
    Pillar 11/12 Expansion: Self-Healing Guardrails.
    Evaluates raw Java stacktraces and dynamically pushes corrections into
    a shared rules.json volume that generators can reference.
    """
    
    @staticmethod
    def analyze_stacktrace(traceback_string: str):
        if not traceback_string: return
        
        logger.info("Booting Local Ollama VLM to analyze upstream Parser Failure...")
        client = ollama.Client(host=settings.OLLAMA_HOST)
        
        prompt = (
            f"You are a Senior Java debugging logic engine. The upstream parser failed "
            f"processing our synthetic batch. Read this stack trace and output exactly ONE "
            f"regex or format rule we must change in our generators to fix this:\n\n{traceback_string}"
        )
        
        try:
            response = client.chat(
                model='qwen3:4b',
                messages=[{'role': 'user', 'content': prompt}]
            )
            recommendation = response['message']['content']
            logger.warning(f"AI Self-Healing Recommendation: {recommendation}")
            
            # H11 Fix: Persist rule to shared volume instead of discarding
            RetuneGuardrails._persist_rule(traceback_string, recommendation)
            
        except Exception as e:
            logger.error(f"VLM Analysis Failed: {e}")
    
    @staticmethod
    def _persist_rule(traceback: str, recommendation: str):
        """Write AI-derived rule to /app/data/rules.json for generator consumption."""
        rules = []
        if os.path.exists(RULES_PATH):
            try:
                with open(RULES_PATH, 'r') as f:
                    rules = json.load(f)
            except (json.JSONDecodeError, IOError):
                rules = []
        
        rules.append({
            "timestamp": datetime.now(timezone.utc).isoformat(),
            "traceback_snippet": traceback[:500],
            "recommendation": recommendation,
            "applied": False
        })
        
        # Keep only last 50 rules to prevent unbounded growth
        rules = rules[-50:]
        
        with open(RULES_PATH, 'w') as f:
            json.dump(rules, f, indent=2)
        
        logger.info(f"Persisted AI rule to {RULES_PATH} (total: {len(rules)} rules)")

