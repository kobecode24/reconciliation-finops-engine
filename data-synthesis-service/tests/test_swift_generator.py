"""
Phase D4: Swift Generator Tests (M13 Verification)
Tests that SwiftMutator uses dynamic dates from TemporalMutator
instead of hardcoded 250101/250102.
"""
import pytest
from unittest.mock import MagicMock
from datetime import date
from src.generators.swift_generator import SwiftMutator


def _make_generator_with_mock_dates(narratives, stmt_date, close_date):
    """Helper: build SwiftMutator, then swap in mock temporal engine."""
    gen = SwiftMutator(narratives)
    mock_temporal = MagicMock()
    mock_temporal.next_business_day.side_effect = [stmt_date, close_date]
    gen.temporal_engine = mock_temporal
    return gen


class TestSwiftDynamicDates:
    """Verify MT940 output uses TemporalMutator dates, not hardcoded ones."""

    def test_uses_temporal_mutator_not_hardcoded(self):
        """
        Verify that the dates in the output come from TemporalMutator calls,
        not from hardcoded values. We use June dates to avoid any substring
        collision with the old hardcoded 250101/250102.
        """
        narratives = [{"Amount": 100.00, "Description": "Test Payment"}]
        gen = _make_generator_with_mock_dates(
            narratives, date(2026, 6, 15), date(2026, 6, 16)
        )
        output = gen.generate(row_count=1, seed=42)

        # Our mock dates (YYMMDD) should appear
        assert "260615" in output, "Mocked stmt_date 260615 not found in MT940"
        assert "260616" in output, "Mocked closing_date 260616 not found in MT940"

    def test_temporal_engine_is_called(self):
        """Verify next_business_day is actually called twice."""
        narratives = [{"Amount": 100.00, "Description": "Test Payment"}]
        gen = SwiftMutator(narratives)
        mock_temporal = MagicMock()
        mock_temporal.next_business_day.return_value = date(2026, 7, 10)
        gen.temporal_engine = mock_temporal
        gen.generate(row_count=1, seed=42)

        assert mock_temporal.next_business_day.call_count == 2, \
            "TemporalMutator.next_business_day should be called exactly twice"

    def test_mt940_structure(self):
        """Verify basic MT940 structure tags are present."""
        narratives = [{"Amount": 100.00, "Description": "Test Payment"}]
        gen = _make_generator_with_mock_dates(
            narratives, date(2026, 6, 15), date(2026, 6, 16)
        )
        output = gen.generate(row_count=1, seed=42)

        assert ":20:" in output, "Missing MT940 Transaction Reference (Tag 20)"
        assert ":25:" in output, "Missing MT940 Account Identification (Tag 25)"
        assert ":60F:" in output, "Missing MT940 Opening Balance (Tag 60F)"
        assert ":62F:" in output, "Missing MT940 Closing Balance (Tag 62F)"
        assert ":61:" in output, "Missing MT940 Statement Line (Tag 61)"
        assert ":86:" in output, "Missing MT940 Information to Account Owner (Tag 86)"

    def test_adversarial_overflow(self):
        """Verify the UETR overflow is injected into Tag 86 (adversarial test)."""
        narratives = [{"Amount": 50.00, "Description": "Wire Transfer"}]
        gen = _make_generator_with_mock_dates(
            narratives, date(2026, 6, 15), date(2026, 6, 16)
        )
        output = gen.generate(row_count=1, seed=42)

        assert "OVERFLOW_" in output, "Adversarial UETR overflow not injected into Tag 86"
        assert "AAAA" in output, "Overflow padding characters missing"
