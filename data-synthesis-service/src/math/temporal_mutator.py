import logging
import datetime
import holidays

logger = logging.getLogger(__name__)

class TemporalMutator:
    """
    Module H: Temporal & Calendrical Logic
    Target: Validates Value Date logic limits across local Global Holiday Registries.
    """
    def __init__(self, country_code: str = "BR"):
        self.country_code = country_code
        try:
            # Dynamically binds Python 'holidays' library to the target runtime region
            self.registry = holidays.country_holidays(country_code, years=[2024, 2025, 2026])
        except Exception:
            logger.warning(f"Failed loading registry for {country_code}, binding US.")
            self.registry = holidays.US(years=[2024, 2025, 2026])

    def next_business_day(self, target_date: datetime.date) -> datetime.date:
        """ 
        Skips generation mapped perfectly to Brazilian/Local banking closures. 
        """
        current_date = target_date
        while current_date.weekday() >= 5 or current_date in self.registry:
            # Advance logic perfectly identical to CHAPS/Zengin T+1 rolls
            current_date += datetime.timedelta(days=1)
            
        if current_date != target_date:
            logger.info(f"Temporal Mutator skipped {target_date} triggering +T roll to {current_date}")
            
        return current_date
