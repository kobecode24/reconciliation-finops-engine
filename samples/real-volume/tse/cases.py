#!/usr/bin/env python3
"""Thousands of reconciliations with TWO real sides: the bank statement of a party organization and its own books.

    python3 samples/real-volume/tse/cases.py                       # 2022 and 2023, each in a folder of its own
    python3 samples/real-volume/tse/cases.py --years 2023

Both sides come from the electoral court of Brazil, but from different hands: the statement from the bank, the books from the party. The
files go to out/<year>/: cases.json, and for each organization bank.csv, ledger.csv and answers.csv. See README.md.
The reader, the rule about persons and the rule for a proof are in samples/real-pairs/tse, one for all scripts.
"""
import argparse
import collections
import concurrent.futures
import csv
import json
import pathlib
import shutil
import sys

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1] / "real-pairs" / "tse"))
import source  # noqa: E402

source.CACHE = HERE.parent / ".cache" / "tse"
source.KNOWN_SHA256 |= {
    "extrato_bancario_partido_2022.zip": "7cf214ea179ac9c8ecdc8cde6a591992c71c2a61f3d56627f569ad5b4ca175a6",
    "prestacao_contas_anual_partidaria_2022.zip": "c2241aba322853822c94b07216fce374ed16ca59e41fd92fe41a87c354eba198",
}
YEARS = (2022, 2023, 2024, 2025)
COLUMNS = ["row", "date", "amount", "counterparty", "reference"]
# The first digits of a company number are the company, the others its branch. The books often name another branch of the same bank
COMPANY = 8


def money(cents):
    return f"{'-' if cents < 0 else ''}{abs(cents) // 100}.{abs(cents) % 100:02}"


def write(path, header, rows):
    with path.open("w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file, lineterminator="\n")
        writer.writerow(header)
        writer.writerows(rows)


def by_holder(bank, books):
    """@return the two sides of each organization that has both, the largest first, and what was left out"""
    sides, left_out = collections.defaultdict(lambda: ([], [])), collections.Counter()
    for side, rows in enumerate((bank, books)):
        for row in rows:
            if row.number == row.holder:
                left_out["between accounts of the same organization"] += 1
                continue
            row.number = row.number[:COMPANY]
            sides[row.holder][side].append(row)
    both = [pair for pair in sides.values() if all(pair)]
    left_out["organizations with only one side"] = len(sides) - len(both)
    left_out["rows of organizations with only one side"] = sum(len(a) + len(b) for a, b in sides.values() if not (a and b))
    for pair in both:
        for side in pair:
            side.sort(key=lambda row: (row.date, row.cents, row.name, row.reference, row.line))
    both.sort(key=lambda pair: (-len(pair[0]) - len(pair[1]), pair[0][0].holder))
    return both, left_out


def prepare_year(year):
    bank, books, dropped = source.organizations_only(source.statements(year), source.declared(year))
    organizations, left_out = by_holder(bank, books)
    out = HERE / "out" / str(year)
    if out.exists():
        shutil.rmtree(out)
    cases = []
    for number, (bank, ledger) in enumerate(organizations, 1):
        folder = out / f"{number:04}"
        folder.mkdir(parents=True)
        proofs, answers = source.proven(bank, ledger), []
        for name, side, rows in (("bank", "BANK", bank), ("ledger", "ERP", ledger)):
            write(folder / f"{name}.csv", COLUMNS, [(i, row.date, money(row.cents), row.name, row.reference) for i, row in enumerate(rows, 1)])
            answers += [(side, i, row.number, proofs.get(row, "")) for i, row in enumerate(rows, 1)]
        write(folder / "answers.csv", ["side", "row", "partner", "proof"], answers)
        dates = [row.date for row in bank + ledger]
        cases.append({"name": f"Party account {number:04}", "folder": folder.name, "from": f"{min(dates)}", "to": f"{max(dates)}",
                      "bankRows": len(bank), "ledgerRows": len(ledger), "proven": len(set(proofs.values()))})
    facts = {
        "level": 1,
        "source": {
            "name": "Bank statements and books of party organizations, Brazil",
            "publisher": "Tribunal Superior Eleitoral (TSE), the electoral court of Brazil",
            "link": "https://dadosabertos.tse.jus.br/dataset/?groups=prestacao-de-contas-partidarias",
            "licence": "Creative Commons Attribution, the publisher names no version",
            "attribution": "Source: Tribunal Superior Eleitoral (TSE), dadosabertos.tse.jus.br, Creative Commons Attribution. Changed: only rows with "
                           "an organization on the other side, without the holder, the text of the bank and the numbers of the accounts.",
            "years": [year],
            "sha256": {name: source.download(name)[1] for name in (f"{archive.format(year)}.zip" for archive in (source.STATEMENTS, source.DECLARED))},
            "left out": {**{side: dict(reasons) for side, reasons in dropped.items()}, "both": dict(left_out)},
        },
        "currency": "BRL",
        "cases": cases,
    }
    (out / "cases.json").write_text(json.dumps(facts, indent=1) + "\n", encoding="utf-8")
    size = [case["bankRows"] + case["ledgerRows"] for case in cases]
    return {"year": year, "left out": facts["source"]["left out"], "organizations": len(cases),
            "bank rows": sum(case["bankRows"] for case in cases), "ledger rows": sum(case["ledgerRows"] for case in cases),
            "rows in the 1, 100, 500 largest": [sum(size[:n]) for n in (1, 100, 500)],
            "organizations with a proof": sum(case["proven"] > 0 for case in cases), "proofs": sum(case["proven"] for case in cases)}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--years", type=int, nargs="+", choices=YEARS, default=[2022, 2023])
    years = sorted(set(parser.parse_args().years))
    with concurrent.futures.ProcessPoolExecutor(2) as pool:
        for facts in pool.map(prepare_year, years):
            print(json.dumps(facts, indent=1))


if __name__ == "__main__":
    main()
