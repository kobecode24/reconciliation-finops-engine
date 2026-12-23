"""Last check before a file leaves the service: nothing in it may look like data of a real person.

Names come from a generator and accounts are placeholders, so a finding means a mistake in a
format. The patterns are strict on purpose: only numbers with a valid check digit count.
"""
from __future__ import annotations

import re

_EMAIL = re.compile(r"[\w.+-]+@([\w-]+(?:\.[\w-]+)+)")
_IBAN = re.compile(r"\b[A-Z]{2}\d{2}[A-Z0-9]{11,30}\b")
_CARD = re.compile(r"(?<![\d.,])[3-6]\d{12,18}(?![\d.,])")
_SSN = re.compile(r"(?<!\d)(?!000|666|9)\d{3}-(?!00)\d{2}-(?!0000)\d{4}(?!\d)")
_RESERVED = ("example.com", "example.org", "example.net")


def _valid_iban(value: str) -> bool:
    digits = "".join(str(int(c, 36)) for c in value[4:] + value[:4])
    return int(digits) % 97 == 1


def _valid_card(value: str) -> bool:
    total = 0
    for index, digit in enumerate(reversed(value)):
        number = int(digit) * (1 + index % 2)
        total += number - 9 if number > 9 else number
    return total % 10 == 0


def findings(text: str) -> list[str]:
    found = [f"email {m.group()}" for m in _EMAIL.finditer(text) if m.group(1).lower() not in _RESERVED]
    found += [f"IBAN {m.group()}" for m in _IBAN.finditer(text) if _valid_iban(m.group())]
    found += [f"card number {m.group()}" for m in _CARD.finditer(text) if _valid_card(m.group())]
    found += [f"US social security number {m.group()}" for m in _SSN.finditer(text)]
    return found
