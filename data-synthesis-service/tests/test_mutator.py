"""
Phase D2: Chaos Mutator Tests (M15 Verification)
Tests all 5 mutation types: NBSP, ZWJ, Homoglyphs, BOM, Truncation.
"""
import pytest
from src.chaos.mutator import inject_deterministic_chaos


# Realistic multi-line NACHA-like payload for mutation testing
_SAMPLE_PAYLOAD = (
    "101 021000089 1234567891903251200A094101Federal Reserve Bank     Bank of Synthesis       \n"
    "5200Bank of Synthesis                        1234567890PPDPayroll         260325   1021000080000001\n"
    "62212104288212345678901231250          1523456789Amazon Web Services 0121000080000001\n"
    "820000000100121042880000000012500000000000001234567890                         021000080000001\n"
    "9000001000001000000010012104288000000001250000000000000                                       \n"
)


class TestDeterministicReplay:
    """Verify same seed always produces identical output (core invariant)."""

    def test_same_seed_same_output(self):
        r1 = inject_deterministic_chaos(_SAMPLE_PAYLOAD, seed=12345)
        r2 = inject_deterministic_chaos(_SAMPLE_PAYLOAD, seed=12345)
        assert r1 == r2, "Deterministic replay violated — same seed produced different output"

    def test_different_seeds_may_differ(self):
        """Over 1000 seeds, at least some should produce mutations (5% per type)."""
        unique_outputs = set()
        for seed in range(1000):
            result = inject_deterministic_chaos(_SAMPLE_PAYLOAD, seed=seed)
            unique_outputs.add(result)
        # With 5 mutations at 5% each, ~23% of payloads should be mutated
        # Statistically impossible for all 1000 to be identical
        assert len(unique_outputs) > 1, "No mutations triggered across 1000 seeds — mutator is broken"


class TestMutationTypes:
    """Verify each mutation type can be detected in output."""

    def test_nbsp_injection(self):
        """Scan for Non-Breaking Space (U+00A0) across many seeds."""
        for seed in range(500):
            result = inject_deterministic_chaos(_SAMPLE_PAYLOAD, seed=seed)
            if "\u00A0" in result:
                return  # PASS — NBSP mutation detected
        pytest.fail("NBSP mutation never triggered across 500 seeds")

    def test_zwj_injection(self):
        """Scan for Zero-Width Joiner (U+200D) across many seeds."""
        for seed in range(500):
            result = inject_deterministic_chaos(_SAMPLE_PAYLOAD, seed=seed)
            if "\u200D" in result:
                return  # PASS — ZWJ mutation detected
        pytest.fail("ZWJ mutation never triggered across 500 seeds")

    def test_homoglyph_injection(self):
        """Scan for Cyrillic confusable chars (U+0430 а, U+0435 е, etc)."""
        cyrillic_chars = {"\u0430", "\u0435", "\u043E", "\u0441", "\u0440"}
        for seed in range(500):
            result = inject_deterministic_chaos(_SAMPLE_PAYLOAD, seed=seed)
            if any(c in result for c in cyrillic_chars):
                return  # PASS — Homoglyph mutation detected
        pytest.fail("Homoglyph mutation never triggered across 500 seeds")

    def test_bom_injection(self):
        """Scan for Byte Order Mark (U+FEFF) across many seeds."""
        for seed in range(500):
            result = inject_deterministic_chaos(_SAMPLE_PAYLOAD, seed=seed)
            if "\uFEFF" in result:
                return  # PASS — BOM mutation detected
        pytest.fail("BOM mutation never triggered across 500 seeds")

    def test_truncation(self):
        """Detect truncation: a line shorter than original that isn't empty."""
        original_lengths = [len(line) for line in _SAMPLE_PAYLOAD.split("\n") if line]
        for seed in range(500):
            result = inject_deterministic_chaos(_SAMPLE_PAYLOAD, seed=seed)
            result_lengths = [len(line) for line in result.split("\n") if line]
            if len(result_lengths) == len(original_lengths):
                for orig, mutated in zip(original_lengths, result_lengths):
                    if mutated < orig:
                        return  # PASS — Truncation detected
        pytest.fail("Truncation mutation never triggered across 500 seeds")


class TestEdgeCases:
    """Verify mutator handles edge-case inputs gracefully."""

    def test_empty_string(self):
        result = inject_deterministic_chaos("", seed=42)
        assert isinstance(result, str)

    def test_single_line(self):
        result = inject_deterministic_chaos("Hello World", seed=42)
        assert isinstance(result, str)

    def test_unicode_input(self):
        result = inject_deterministic_chaos("こんにちは\nعالم\n🚀", seed=42)
        assert isinstance(result, str)
