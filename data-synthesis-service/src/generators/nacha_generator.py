import json
import subprocess
import tempfile
import logging
from typing import List, Dict, Any
from datetime import datetime
from src.math.temporal_mutator import TemporalMutator

logger = logging.getLogger(__name__)

class NachaGenerator:
    """
    Format Simulator: NACHA
    Target: FormatDetector.java & NACHAParser.java
    Adversarial Logic: Invokes the true open-source Golang 'achcli' binary.
    """
    def __init__(self, narratives: List[Dict]):
        self.narratives = narratives
        # Initialize Temporal Engine enforcing US Federal Holidays bounds
        self.temporal_engine = TemporalMutator(country_code="US")

    def generate(self, row_count: int, seed: int) -> str:
        logger.info(f"Synthesizing {row_count} NACHA records via moov-io/ach with deterministic seed {seed}")
        
        # Calculate dynamic T+1 banking offset and format as YYMMDD for standard NACHA parser arrays
        clearing_date = self.temporal_engine.next_business_day(datetime.utcnow().date())
        nacha_date = clearing_date.strftime("%y%m%d")
        
        # 1. Map to exact moov-io/ach JSON schema
        payload: Dict[str, Any] = {
            "id": f"synthesis-file-{seed}",
            "fileHeader": {
                "id": "header-1",
                "immediateDestination": "231380104",
                "immediateOrigin": "121042882",
                "fileCreationDate": nacha_date,
                "fileCreationTime": "1404",
                "fileIDModifier": "A",
                "recordSize": "094",
                "blockingFactor": "10",
                "formatCode": "1",
                "immediateDestinationName": "Citadel",
                "immediateOriginName": "Wells Fargo",
                "referenceCode": "A094101"
            },
            "batches": [
                {
                    "batchHeader": {
                        "id": f"batch-{seed}",
                        "serviceClassCode": 225,
                        "companyName": "AdversarialCorp",
                        "companyIdentification": "1234567890",
                        "standardEntryClassCode": "PPD",
                        "companyEntryDescription": "PAYROLL",
                        "companyDescriptiveDate": nacha_date,
                        "ODFIIdentification": "12104288"
                    },
                    "entryDetails": [],
                    "batchControl": {
                        "totalDebitEntryDollarAmount": 0,
                        "totalCreditEntryDollarAmount": 0
                    }
                }
            ]
        }
        
        entries = []
        count = 0
        total_debit = 0
        
        # 2. Populate Entries
        for tx in self.narratives:
            if count >= row_count: break
            
            amt_cents = int(float(tx.get('Amount', 0)) * 100)
            if amt_cents < 0: amt_cents = abs(amt_cents)
            if amt_cents == 0: amt_cents = 100  # Enforce $1.00 minimum for Golang PPD constraints
            
            total_debit += amt_cents
            entries.append({
                "id": f"entry-{count}",
                "transactionCode": 27,
                "RDFIIdentification": "12104288",
                "checkDigit": "2",
                "DFIAccountNumber": "1234567890123",
                "amount": amt_cents,
                "identificationNumber": "1523456789",
                "individualName": str(tx.get('Description', 'UNKNOWN'))[:22],
                "traceNumber": f"12104288{str(count).zfill(7)}"
            })
            count += 1
            
        batches: List[Dict[str, Any]] = payload["batches"]
        batches[0]["entryDetails"] = entries
        batches[0]["batchControl"]["totalDebitEntryDollarAmount"] = total_debit
        
        # 3. Subprocess Subjugation
        with tempfile.NamedTemporaryFile(mode='w', suffix='.json', delete=False) as tmp:
            json.dump(payload, tmp)
            tmp_path = tmp.name
            
        try:
            # Physical local execution of the Linux binary downloaded in Dockerfile.python
            result = subprocess.run(
                ["achcli", "-reformat=ach", tmp_path],
                capture_output=True,
                text=True,
                check=True
            )
            return result.stdout
        except subprocess.CalledProcessError as e:
            logger.error(f"achcli Golang execution failed catastrophically. STDOUT: {e.stdout} | STDERR: {e.stderr}")
            # Fallback to empty NACHA structural container if binary is utterly missing
            return "101 041000016 123456789YYMMDD1404A094101Bank Name              CompanyName            12345678"
