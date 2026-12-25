#!/usr/bin/env python3
"""Real bank statements from Brazil: accounts of parties, as the banks send them to the electoral court. See README.md.

    python3 samples/real-volume/tse/prepare.py                 # all years
    python3 samples/real-volume/tse/prepare.py --years 2024

One side only, for tests of the import. Only rows with an organization on the other side are kept, and fees and the like of the
bank itself. Which party a row belongs to is not written, nor the text of the bank, nor any number of an account.
"""
import argparse
import collections
import concurrent.futures
import csv
import datetime as dt
import hashlib
import json

from cases import HERE, money, source

YEARS = range(2019, 2026)
# What the court delivered on 2026-12-25, for the years that only this script needs
source.KNOWN_SHA256 |= {
    "extrato_bancario_partido_2019.zip": "c94b1f307b3ec92359fcbdb46fd7580555e4688117147d49ce6fa67b112e9443",
    "extrato_bancario_partido_2020.zip": "a8a3c42fde0ac5a2784010651b020c474e9b670687da96c1089ff3bda7096819",
    "extrato_bancario_partido_2021.zip": "1876a8dd1a4bcfe325edf6826b3e70bab38f515df247207e4ee9d7bbf9b3cb03",
}
PREPARED = ["date", "amount", "counterparty", "reference", "row"]
MAX_BYTES = 49_000_000  # the gateway takes 50 MB


def read_year(year):
    """What may be kept of one year, with a key for each row, the reasons for the rest and the number of all rows."""
    rows = list(source.statements(year))
    # The reader takes away texts later, so the keys come first. The same row can be in the files of two years
    keys = {row.line: hashlib.blake2b(repr((row.holder, row.account, row.fund, row.number, row.date, row.cents, row.reference, row.name, row.text,
                                            row.kind)).encode(), digest_size=12).digest() for row in rows}
    kept, _, dropped = source.organizations_only(rows, [])
    return ([(keys[row.line], (f"{row.date}", money(row.cents), row.name, row.reference, f"{year}-{row.line}")) for row in kept],
            dropped["bank"], len(rows))


def write(rows, out):
    out.mkdir(exist_ok=True)
    for old in out.glob("rows-*.csv"):
        old.unlink()
    file, files = None, 0
    for row in rows:  # no value has a line break, slices.py needs one line for each row
        if file is None or file.tell() > MAX_BYTES:
            if file:
                file.close()
            file = (out / f"rows-{files:03}.csv").open("w", encoding="utf-8", newline="")
            files += 1
            writer = csv.writer(file, lineterminator="\n")
            writer.writerow(PREPARED)
        writer.writerow(row)
    if file:
        file.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--years", type=int, nargs="+", choices=YEARS, default=list(YEARS))
    years = sorted(set(parser.parse_args().years))
    files = [source.download(source.STATEMENTS.format(year) + ".zip") for year in years]
    rows, seen, left_out, published = [], set(), collections.Counter(), 0
    with concurrent.futures.ProcessPoolExecutor(min(3, len(years))) as pool:
        for year, (kept, reasons, count) in zip(years, pool.map(read_year, years)):
            # The same row twice in one file stays: two equal fees on one day are real
            new = [row for key, row in kept if key not in seen]
            seen.update(key for key, _ in kept)
            left_out += reasons
            left_out["also in the file of an earlier year"] += len(kept) - len(new)
            rows += new
            published += count
            print(f"{year}: {count:,} rows published, {len(new):,} kept", flush=True)
    rows.sort(key=lambda row: (row[0], int(row[4][:4]), int(row[4][5:])))
    out = HERE / "out"
    write(rows, out)
    facts = {
        "name": "Bank statements of party accounts, Brazil",
        "publisher": "Tribunal Superior Eleitoral (TSE), the electoral court of Brazil",
        "link": "https://dadosabertos.tse.jus.br/dataset/?groups=prestacao-de-contas-partidarias",
        "downloaded": f"{max(dt.datetime.fromtimestamp(path.stat().st_mtime, dt.timezone.utc).date() for path, _ in files)}",
        "sha256": {path.name: found for path, found in files},
        "licence": "Creative Commons Attribution, the publisher names no version",
        "terms": "http://www.opendefinition.org/licenses/cc-by",
        "notice": "Source: Tribunal Superior Eleitoral (TSE), dadosabertos.tse.jus.br, Creative Commons Attribution. Changed: only rows with an "
                  "organization on the other side, without the holder, the text of the bank and the numbers of the accounts.",
        "terms checked": "Read at the source on 2026-12-25",
        "currency": "BRL",
        "side": "BANK",
        "from": rows[0][0],
        "until": rows[-1][0],
        "published": published,
        "rows": len(rows),
        "left out": dict(left_out),
        "level": "one real side",
    }
    (out / "source.json").write_text(json.dumps(facts, indent=1) + "\n", encoding="utf-8")
    print(json.dumps(facts, indent=1))


if __name__ == "__main__":
    main()
