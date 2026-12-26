"""Invents the business behind the files: what was invoiced and what the bank saw.

Both sides come from the same story, so the correct result of the reconciliation is known in
advance. The same seed always gives the same story.
"""
from __future__ import annotations

import random
from collections.abc import Iterator
from dataclasses import dataclass, field
from datetime import date, timedelta
from decimal import Decimal

from faker import Faker

CENT = Decimal("0.01")


@dataclass(frozen=True)
class Entry:
    day: date
    amount: Decimal  # positive: money in, negative: money out
    name: str
    reference: str | None = None


@dataclass
class Expected:
    """What the default matching rules must find. Transactions, except for discrepancies (pairs)."""
    matched: int = 0
    discrepancies: int = 0
    open: int = 0


@dataclass
class Scenario:
    currency: str
    opening: Decimal
    bank: list[Entry] = field(default_factory=list)
    ledger: list[Entry] = field(default_factory=list)
    expected: Expected = field(default_factory=Expected)

    @property
    def closing(self) -> Decimal:
        return self.opening + sum((entry.amount for entry in self.bank), Decimal(0))


# Case and its share. The first ones in the list are also the first in a small scenario.
CASES = [
    ("same_reference", 60),
    ("other_spelling", 14),
    ("bank_fee", 6),
    ("one_for_three", 5),
    ("wrong_amount", 5),
    ("only_bank", 5),
    ("only_ledger", 5),
]


def create(size: int, seed: int, currency: str, last_day: date, direction: int = 0) -> Scenario:
    """
    :param size: number of business cases; a case has one to four transactions
    :param direction: 1 for only money in, -1 for only money out, 0 for both
    """
    rng = random.Random(seed)
    fake = Faker("en_US")
    fake.seed_instance(seed)
    scenario = Scenario(currency, Decimal(rng.randrange(1_000_000, 9_000_000)).scaleb(-2))
    amounts = _distinct_amounts(rng)
    names = _distinct_names(fake)

    # Every case at least once, then by share
    cases = [name for name, _ in CASES][:size]
    cases += rng.choices([name for name, _ in CASES], [share for _, share in CASES], k=size - len(cases))
    for number, case in enumerate(cases, start=1):
        sign = direction or rng.choice((1, -1))
        day = last_day - timedelta(days=rng.randrange(3, 25))
        _add(scenario, case, day, sign, amounts, next(names), f"INV-{seed % 10000:04d}{number:05d}")
    scenario.bank.sort(key=lambda entry: entry.day)
    rng.shuffle(scenario.ledger)
    return scenario


def _add(s: Scenario, case: str, day: date, sign: int, amounts: Iterator[Decimal], name: str, reference: str) -> None:
    amount = sign * next(amounts)
    if case == "same_reference":
        s.bank.append(Entry(day, amount, name.upper(), reference))
        s.ledger.append(Entry(day - timedelta(days=2), amount, name, reference))
        s.expected.matched += 2
    elif case == "other_spelling":
        s.bank.append(Entry(day, amount, f"PAYMENT {name.upper()}"))
        s.ledger.append(Entry(day - timedelta(days=1), amount, f"{name} Ltd", reference))
        s.expected.matched += 2
    elif case == "bank_fee":
        # 0.1 % less than invoiced; within the tolerance because every amount is below 1,000
        fee = (amount * Decimal("0.001")).quantize(CENT) or CENT
        s.bank.append(Entry(day, amount - fee, name.upper()))
        s.ledger.append(Entry(day, amount, name, reference))
        s.expected.matched += 2
    elif case == "one_for_three":
        parts = [sign * next(amounts) for _ in range(3)]
        s.bank.append(Entry(day, sum(parts, Decimal(0)), name.upper()))
        for index, part in enumerate(parts):
            s.ledger.append(Entry(day - timedelta(days=5 * index), part, name, f"{reference}{'ABC'[index]}"))
        s.expected.matched += 4
    elif case == "wrong_amount":
        s.bank.append(Entry(day, amount, name.upper(), reference))
        s.ledger.append(Entry(day, amount * 2, name, reference))
        s.expected.discrepancies += 1
    elif case == "only_bank":
        s.bank.append(Entry(day, amount, name.upper()))
        s.expected.open += 1
    elif case == "only_ledger":
        s.ledger.append(Entry(day, amount, name, reference))
        s.expected.open += 1


def _distinct_amounts(rng: random.Random) -> Iterator[Decimal]:
    """No amount twice, so that no other pair fits by chance."""
    used: set[int] = set()
    while True:
        cents = rng.randrange(10_000, 99_999)
        if cents not in used:
            used.add(cents)
            yield Decimal(cents).scaleb(-2)


def _distinct_names(fake: Faker) -> Iterator[str]:
    """Company names that do not look alike. Above 400 names some do, and the expected result is only close."""
    used: set[str] = set()
    while True:
        name = f"{fake.unique.last_name()} {fake.unique.last_name()}" if len(used) < 400 else (
            f"{fake.last_name()} {fake.last_name()} {fake.city_suffix()}")
        if name not in used:
            used.add(name)
            yield name
