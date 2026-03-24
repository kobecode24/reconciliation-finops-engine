import logging
import ollama
from src.config import settings

logger = logging.getLogger(__name__)

class RetuneGuardrails:
    """
    Pillar 11/12 Expansion: Self-Healing Guardrails.
    Evaluates raw Java stacktraces and dynamically pushes corrections into
    the Local system prompt files or local registry configurations.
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
                model='qwen2.5',
                messages=[{'role': 'user', 'content': prompt}]
            )
            logger.warning(f"AI Self-Healing Recommendation: {response['message']['content']}")
            
            # Future Implementation: Write this rule natively to a shared /app/data/rules.json volume
            
        except Exception as e:
            logger.error(f"VLM Analysis Failed: {e}")
