"""
Phase D4: Swift Generator Tests (M13 Verification)
Tests that SwiftMutator uses dynamic dates from TemporalMutator
instead of hardcoded 250101/250102.
"""
import pytest
from unittest.mock import patch, MagicMock
from datetime import date


class TestSwiftDynamicDates:
    """Verify MT940 output uses TemporalMutator dates, not hardcoded ones."""

    def test_no_hardcoded_dates(self):
        """The old hardcoded dates 250101 and 250102 must not appear."""
        mock_temporal = MagicMock()
        # generate() calls next_business_day twice: once for stmt_date, once for closing_date
        mock_temporal.next_business_day.side_effect = [
            date(2026, 3, 25),  # stmt_date
            date(2026, 3, 26),  # closing_date
        ]

        with patch("src.generators.swift_generator.TemporalMutator", return_value=mock_temporal):
            # Import INSIDE the patch so the class-level mock takes effect
            import importlib
            import src.generators.swift_generator as swm
            importlib.reload(swm)
            
            narratives = [{"Amount": 100.00, "Description": "Test Payment"}]
            gen = swm.SwiftMutator(narratives)
            output = gen.generate(row_count=1, seed=42)

        # Old hardcoded dates must NOT appear
        assert "250101" not in output, "Hardcoded date 250101 still present in MT940 output"
        assert "250102" not in output, "Hardcoded date 250102 still present in MT940 output"

    def test_dynamic_dates_appear(self):
        """Verify the mocked dynamic dates appear in the output."""
        mock_temporal = MagicMock()
        mock_temporal.next_business_day.side_effect = [
            date(2026, 3, 25),  # stmt_date → "260325"
            date(2026, 3, 26),  # closing_date → "260326"
        ]

        with patch("src.generators.swift_generator.TemporalMutator", return_value=mock_temporal):
            import importlib
            import src.generators.swift_generator as swm
            importlib.reload(swm)
            
            narratives = [{"Amount": 100.00, "Description": "Test Payment"}]
            gen = swm.SwiftMutator(narratives)
            output = gen.generate(row_count=1, seed=42)

        # Our mocked dates should appear in YYMMDD format
        assert "260325" in output, "Statement date 260325 not found in MT940"
        assert "260326" in output, "Closing date 260326 not found in MT940"

    def test_mt940_structure(self):
        """Verify basic MT940 structure tags are present."""
        mock_temporal = MagicMock()
        mock_temporal.next_business_day.side_effect = [
            date(2026, 3, 25),
            date(2026, 3, 26),
        ]

        with patch("src.generators.swift_generator.TemporalMutator", return_value=mock_temporal):
            import importlib
            import src.generators.swift_generator as swm
            importlib.reload(swm)
            
            narratives = [{"Amount": 100.00, "Description": "Test Payment"}]
            gen = swm.SwiftMutator(narratives)
            output = gen.generate(row_count=1, seed=42)

        # Required MT940 tags
        assert ":20:" in output, "Missing MT940 Transaction Reference (Tag 20)"
        assert ":25:" in output, "Missing MT940 Account Identification (Tag 25)"
        assert ":60F:" in output, "Missing MT940 Opening Balance (Tag 60F)"
        assert ":62F:" in output, "Missing MT940 Closing Balance (Tag 62F)"
        assert ":61:" in output, "Missing MT940 Statement Line (Tag 61)"
        assert ":86:" in output, "Missing MT940 Information to Account Owner (Tag 86)"

    def test_adversarial_overflow(self):
        """Verify the UETR overflow is injected into Tag 86 (adversarial test)."""
        mock_temporal = MagicMock()
        mock_temporal.next_business_day.side_effect = [
            date(2026, 3, 25),
            date(2026, 3, 26),
        ]

        with patch("src.generators.swift_generator.TemporalMutator", return_value=mock_temporal):
            import importlib
            import src.generators.swift_generator as swm
            importlib.reload(swm)
            
            narratives = [{"Amount": 50.00, "Description": "Wire Transfer"}]
            gen = swm.SwiftMutator(narratives)
            output = gen.generate(row_count=1, seed=42)

        assert "OVERFLOW_" in output, "Adversarial UETR overflow not injected into Tag 86"
        assert "AAAA" in output, "Overflow padding characters missing"
