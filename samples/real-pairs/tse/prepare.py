#!/usr/bin/env python3
"""Small real cases for the demo: bank statements and the books for them, both real and published separately.

    python3 samples/real-pairs/tse/prepare.py            # downloads 58 MB, chooses the cases, writes them next to this file
    python3 samples/real-pairs/tse/prepare.py --names    # writes out/names.csv: how banks and books write the same organization

The files it writes are in Git, so nobody needs to run it. Amounts, dates, names and references stay as they were
published. Only the form changes: 31/12/2025 becomes 2025-12-31, 1234,5 becomes 1234.50, and money out gets a minus.
Which cases are taken is decided by the rules below. They know nothing about whose account it is. See README.md.
"""
import argparse
import collections
import csv
import datetime as dt
import json
import pathlib
import re

from organizations import plain
from source import DECLARED, OWN_BOOKINGS, STATEMENTS, download, declared, organizations_only, proven, statements

HERE = pathlib.Path(__file__).resolve().parent
YEAR = 2025
SOURCE = {
    "name": f"Prestação de Contas Partidárias - {YEAR}",
    "publisher": "Tribunal Superior Eleitoral (TSE), Portal de Dados Abertos",
    "licence": "Creative Commons Attribution",
    "licenceLink": "http://www.opendefinition.org/licenses/cc-by",
    "link": f"https://dadosabertos.tse.jus.br/dataset/prestacao-de-contas-partidarias-{YEAR}",
    "attribution": f"Source: Tribunal Superior Eleitoral (TSE), Portal de Dados Abertos, \"Prestação de Contas Partidárias - {YEAR}\", "
                   "licensed under Creative Commons Attribution. Changed: a few accounts and months were chosen, and rows whose other side "
                   "may be a private person and transfers within a party were left out.",
    "years": str(YEAR),
}

FIRST_CASE_ROWS = (40, 105)  # a month of the first case, bank and books together
OTHER_CASES, OTHER_CASE_ROWS = 4, (30, 60)
MAX_FEES = 0.4  # of the bank rows
MIN_BANK_ROWS, MIN_COMPANIES, MIN_PROVEN = 10, 7, 3
SMALL_DIFFERENCE, DIFFERENCE_DAYS = 0.05, 30
# Words that do not tell two companies apart
COMMON = {"LTDA", "EIRELI", "EPP", "DOS", "DAS"}


# ── What a month can show ────────────────────────────────────────────────

def words(name):
    return {word for word in re.split(r"[^A-Z0-9]+", plain(name)) if len(word) > 2} - COMMON


def facts(bank, books):
    """What is in these rows, counted with the company numbers. Our system does not see those."""
    proofs = proven(bank, books)
    result = {"rows": len(bank) + len(books), "proven": len(set(proofs.values())), "companies": len({row.company for row in books} - {""}),
              "fees": sum(row.kind in OWN_BOOKINGS for row in bank), "other name": 0, "one for several": 0, "small difference": 0}
    companies = collections.defaultdict(lambda: ([], []))
    for side, rows in enumerate((bank, books)):
        for row in rows:
            if row.company and row.kind not in OWN_BOOKINGS:
                companies[row.company][side].append(row)
    for left, right in companies.values():
        for row in left:
            equal = [other for other in right if other.cents == row.cents]
            result["other name"] += bool(row.name) and any(other.name and not words(row.name) & words(other.name) for other in equal)
            result["small difference"] += not equal and any(
                abs(other.cents - row.cents) <= abs(row.cents) * SMALL_DIFFERENCE and abs((other.date - row.date).days) <= DIFFERENCE_DAYS for other in right)
        for singles, others in ((left, right), (right, left)):
            for row in singles:
                parts = [other for other in others if other.date == row.date]
                result["one for several"] += len(parts) > 1 and sum(part.cents for part in parts) == row.cents
    return result


def worth(found):
    """More kinds of cases first, then more proven rows."""
    kinds = sum(found[kind] > 0 for kind in ("other name", "one for several", "small difference"))
    return kinds, found["proven"] / found["rows"]


# ── The choice ───────────────────────────────────────────────────────────

def pure_accounts(rows):
    """The books do not name the account that paid, only the kind of money: public funds, own means, campaign. So only
    accounts are taken that are the only one of their holder for one kind of money, and have no other kind.
    """
    funds, accounts = collections.defaultdict(set), collections.defaultdict(set)
    for row in rows:
        if row.fund:
            funds[row.holder, row.account].add(row.fund)
            accounts[row.holder, row.fund].add(row.account)
    return {key for key, (account, *others) in accounts.items() if key[1] in ("1", "2", "3", "4") and not others and len(funds[key[0], account]) == 1}


def months(all_bank, all_books, bank, books):
    """{(holder, kind of money, month): (bank rows, book rows, facts)}, only months where at least half of the rows are left"""
    accounts = pure_accounts(all_bank)
    published = collections.Counter((row.holder, row.fund, row.date.month) for rows in (all_bank, all_books) for row in rows if row.date.year == YEAR)
    found = collections.defaultdict(lambda: ([], []))
    for side, rows in enumerate((bank, books)):
        for row in rows:
            if (row.holder, row.fund) in accounts and row.date.year == YEAR:
                found[row.holder, row.fund, row.date.month][side].append(row)
    result = {}
    for key, (left, right) in found.items():
        if min(len(left), len(right)) >= MIN_BANK_ROWS and 2 * (len(left) + len(right)) >= published[key]:
            what = facts(left, right) | {"left out": published[key] - len(left) - len(right)}
            if what["companies"] >= MIN_COMPANIES and what["fees"] <= MAX_FEES * len(left):
                result[key] = left, right, what
    return result


def choose(found):
    """@return [(name, [key of a month])]: one account with two months in a row, then one month each of other holders"""
    def fits(key, limits):
        return key in found and limits[0] <= found[key][2]["rows"] <= limits[1] and found[key][2]["proven"] >= MIN_PROVEN

    pairs = [((holder, fund, month), (holder, fund, month + 1)) for holder, fund, month in found
             if fits((holder, fund, month), FIRST_CASE_ROWS) and fits((holder, fund, month + 1), FIRST_CASE_ROWS)]

    def pair_worth(pair):
        one, two = (found[key][2] for key in pair)
        return worth({name: one[name] + two[name] for name in one}), pair[0][2], pair
    first = max(pairs, key=pair_worth)
    others, holders = [], {first[0][0]}
    for key in sorted(found, key=lambda key: (worth(found[key][2]), key[2], key), reverse=True):
        if key[0] not in holders and fits(key, OTHER_CASE_ROWS):
            others.append(key)
            holders.add(key[0])
    return [("Party account A", list(first))] + [(f"Party account {'BCDEFGH'[n]}", [key]) for n, key in enumerate(others[:OTHER_CASES])]


# ── The files ────────────────────────────────────────────────────────────

def amount(cents):
    return f"{'-' if cents < 0 else ''}{abs(cents) // 100}.{abs(cents) % 100:02}"


def write_case(folder, bank, books):
    folder.mkdir(parents=True, exist_ok=True)
    proofs = proven(bank, books)
    with (folder / "answers.csv").open("w", encoding="utf-8", newline="") as answers:
        answer = csv.writer(answers, lineterminator="\n")
        answer.writerow(["side", "row", "partner", "proof"])
        for side, name, rows in (("BANK", "bank.csv", bank), ("ERP", "ledger.csv", books)):
            rows.sort(key=lambda row: (row.date, row.line))
            with (folder / name).open("w", encoding="utf-8", newline="") as file:
                writer = csv.writer(file, lineterminator="\n")
                writer.writerow(["row", "date", "amount", "counterparty", "reference"])
                for number, row in enumerate(rows, 1):
                    writer.writerow([number, row.date, amount(row.cents), row.name, row.reference])
                    answer.writerow([side, number, row.company, proofs.get(row, "")])
    return len(set(proofs.values()))


def write_names(bank, books):
    """How banks and books write the same organization, for all holders. Not in Git: nobody has looked at every name."""
    sides = []
    for rows in (bank, books):
        holders = collections.defaultdict(list)
        for row in rows:
            holders[row.holder].append(row)
        sides.append(holders)
    found = {}

    def add(a, b, proof):
        if a.name and b.name and plain(a.name) != plain(b.name):
            found.setdefault((a.name, b.name, a.number), collections.Counter())[proof] += 1
    for holder in sides[0].keys() & sides[1].keys():
        left, right = sides[0][holder], sides[1][holder]
        proofs = proven(left, right)
        documents = collections.defaultdict(lambda: ([], []))
        days = collections.defaultdict(lambda: ([], []))
        for side, rows in enumerate((left, right)):
            for row in rows:
                if row in proofs:
                    documents[proofs[row]][side].append(row)
                elif row.number:
                    days[row.number, row.cents, row.date][side].append(row)
        for some, others in documents.values():
            for a, b in {(a.name, b.name): (a, b) for a in some for b in others}.values():
                add(a, b, "company number and document number")
        for some, others in days.values():
            if len(some) == len(others) == 1:
                add(some[0], others[0], "company number, amount and day")
    out = HERE.parent / "out"
    out.mkdir(exist_ok=True)
    with (out / "names.csv").open("w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file, lineterminator="\n")
        writer.writerow(["name at the bank", "name in the books", "proof", "times", "company number", "source"])
        for (a, b, number), proofs in sorted(found.items()):
            writer.writerow([a, b, proofs.most_common(1)[0][0], proofs.total(), number, f"TSE {YEAR}"])
    print(f"{out / 'names.csv'}: {len(found):,} pairs of names")


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--names", action="store_true", help="only write out/names.csv")
    arguments = parser.parse_args()
    sums = {path.name: found for path, found in (download(name.format(YEAR) + ".zip") for name in (STATEMENTS, DECLARED))}
    all_bank, all_books = list(statements(YEAR)), list(declared(YEAR))
    bank, books, dropped = organizations_only(all_bank, all_books)
    for side, before, after in (("bank", all_bank, bank), ("books", all_books, books)):
        print(f"{side}: {len(before):,} rows, {len(after):,} left. Dropped: {dict(dropped[side])}")
    if arguments.names:
        return write_names(bank, books)

    found = months(all_bank, all_books, bank, books)
    cases = []
    for name, keys in choose(found):
        for key in keys:
            left, right, what = found[key]
            folder = f"{name[-1].lower()}-{YEAR}-{key[2]:02}"
            start = dt.date(YEAR, key[2], 1)
            end = (start + dt.timedelta(days=31)).replace(day=1) - dt.timedelta(days=1)
            cases.append({"name": name, "folder": folder, "from": str(start), "to": str(end), "bankRows": len(left), "ledgerRows": len(right),
                          "proven": write_case(HERE / folder, left, right), "facts": what})
            print(cases[-1])
    known = {"level": 1, "source": SOURCE | {"sha256": sums}, "currency": "BRL", "cases": cases}
    (HERE / "cases.json").write_text(json.dumps(known, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
