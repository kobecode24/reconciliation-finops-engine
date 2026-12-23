import json
from datetime import date
from decimal import Decimal
from pathlib import Path

import pytest

from src import privacy, scenario
from src.formats import FORMATS, damage
from src.jobs import build

DAY = date(2026, 3, 31)
SEED = 42
# The worker reads these files in its own tests, so both services agree on the formats
SAMPLES = Path(__file__).parents[2] / "reconciliation-worker/src/test/resources/synthetic"


@pytest.mark.parametrize("name", FORMATS)
def test_samples_are_up_to_date(name):
    """After a wanted change: python -m tests.write_samples"""
    story, files = build(name, 40, SEED, False, DAY)
    expected = json.loads((SAMPLES / name / "expected.json").read_text())
    assert expected == {"matched": story.expected.matched, "discrepancies": story.expected.discrepancies,
                        "open": story.expected.open, "currency": story.currency}
    for _, file_name, content in files:
        if not file_name.endswith(".xlsx"):  # contains the time of its creation
            assert (SAMPLES / name / file_name).read_bytes() == content, file_name


@pytest.mark.parametrize("size", [7, 40, 400])
def test_story_is_repeatable_and_consistent(size):
    story = scenario.create(size, SEED, "EUR", DAY)
    assert story == scenario.create(size, SEED, "EUR", DAY)
    assert story != scenario.create(size, SEED + 1, "EUR", DAY)
    transactions = story.expected.matched + 2 * story.expected.discrepancies + story.expected.open
    assert transactions == len(story.bank) + len(story.ledger)
    assert all(entry.day <= DAY and entry.amount == entry.amount.quantize(Decimal("0.01")) for entry in story.bank)
    names = {entry.name.upper().removeprefix("PAYMENT ") for entry in story.bank}
    assert len(names) == len(story.bank)


@pytest.mark.parametrize("name", FORMATS)
def test_damaged_file_differs(name):
    _, files = build(name, 40, SEED, False, DAY)
    assert damage(name, files[0][2]) != files[0][2]


def test_payment_files_only_hold_money_going_out():
    story, _ = build("ABA", 40, SEED, False, DAY)
    assert all(entry.amount < 0 for entry in story.bank)


@pytest.mark.parametrize("text,kind", [
    ("john.smith@gmail.com", "email"),
    ("GB82WEST12345698765432", "IBAN"),
    ("4111111111111111", "card number"),
    ("id 123-45-6789", "US social security number"),
])
def test_personal_data_is_found(text, kind):
    assert privacy.findings(f"a {text} b")[0].startswith(kind)


@pytest.mark.parametrize("text", ["test@example.com", "GB00TEST12345698765432", "4111111111111112", "2026-03-01",
                                  "000-00-0000", "1234567.89"])
def test_placeholders_are_fine(text):
    assert privacy.findings(f"a {text} b") == []
