#!/usr/bin/env python3
"""Real bank statements from Brazil: accounts of parties, as the banks send them to the electoral court. See README.md.

    python3 samples/real-volume/tse/prepare.py                 # all years
    python3 samples/real-volume/tse/prepare.py --years 2024    # one year is enough for a million rows of input

Only rows with an organization on the other side are kept. Which party a row belongs to is not written, nor the text of the
bank, nor any number of an account. Only numbers are printed, never a name.
"""
import argparse
import collections
import concurrent.futures
import csv
import datetime as dt
import hashlib
import io
import json
import pathlib
import shutil
import sys
import time
import urllib.request
import zipfile

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1] / "real-pairs" / "tse"))
from organizations import is_company_number, is_organization, may_be_a_person_number  # noqa: E402  the one rule for all scripts

CACHE = HERE.parent / ".cache" / "tse"
FILES = "https://cdn.tse.jus.br/estatistica/sead/odsele/prestacao_contas_anual_partidaria/extrato_bancario_partido_{}.zip"
# What the court delivered on 2026-12-25. It makes the files anew every week, so another sum is no error.
KNOWN_SHA256 = {
    2019: "c94b1f307b3ec92359fcbdb46fd7580555e4688117147d49ce6fa67b112e9443",
    2020: "a8a3c42fde0ac5a2784010651b020c474e9b670687da96c1089ff3bda7096819",
    2021: "1876a8dd1a4bcfe325edf6826b3e70bab38f515df247207e4ee9d7bbf9b3cb03",
    2022: "7cf214ea179ac9c8ecdc8cde6a591992c71c2a61f3d56627f569ad5b4ca175a6",
    2023: "505e6f2f6de8c8f8928c9fe0f04d45f6e6c00a257fd81d6e66ee89d0428e8bdc",
    2024: "6b4b557ebad6092002a8b35f5edb4773998a5ab9a8e8416afdf98945a6111d5f",
    2025: "ddf4efed4130029944e1c2947f4369fa9d994c656c395bb54e125336f2e85450",
}
PREPARED = ["date", "amount", "counterparty", "reference", "row"]
MAX_BYTES = 49_000_000  # the gateway takes 50 MB
EMPTY = {"", "-1", "-3", "#NULO", "#NULO#", "#NE", "#NE#"}
# The same row in two yearly files differs only here
MADE = ("DT_GERACAO", "HH_GERACAO", "AA_REFERENCIA")


def download(year, cache, name="extrato_bancario_partido", link=FILES, known=KNOWN_SHA256):
    """The file of one year. A second call takes it from the cache and checks its sum."""
    cache.mkdir(parents=True, exist_ok=True)
    target = cache / f"{name}_{year}.zip"
    checksum = target.with_suffix(".sha256")
    if not target.exists() or not checksum.exists():
        print("Downloading", link.format(year), flush=True)
        partial = target.with_suffix(".part")
        with urllib.request.urlopen(link.format(year), timeout=300) as response, partial.open("wb") as file:
            shutil.copyfileobj(response, file)
        checksum.write_text(sha256(partial) + "\n")
        partial.replace(target)
        time.sleep(1)
    found = sha256(target)
    if found != checksum.read_text().strip():
        raise SystemExit(f"{target} is damaged. Delete it and start again")
    if found != known[year]:
        print(f"Note: the court has published {year} anew since this script was written, the numbers may differ a little")
    return found


def sha256(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def rows_of(path):
    with zipfile.ZipFile(path) as archive:
        name = next(name for name in archive.namelist() if name.endswith(".csv"))
        with archive.open(name) as file:
            yield from csv.DictReader(io.TextIOWrapper(file, encoding="latin-1", newline=""), delimiter=";")


def read_year(year):
    """What may be kept of one year, with a key for each row, and the reasons for the rest."""
    kept, organizations, left_out, published = [], {}, collections.Counter(), 0
    for number, row in enumerate(rows_of(CACHE / f"extrato_bancario_partido_{year}.zip"), 1):
        published += 1
        other = row["NR_CPF_CNPJ_CONTRAPARTE"], row["NM_CONTRAPARTE"]
        if other not in organizations:
            organizations[other] = is_company_number(other[0]) and is_organization(other[1])
        if not organizations[other]:
            left_out["counterparty is not clearly an organization"] += 1
        elif row["TP_LANCAMENTO"] not in ("C", "D"):
            left_out["neither debit nor credit"] += 1
        elif may_be_a_person_number(row["NR_DOCUMENTO"]):
            left_out["document number may be the tax number of a person"] += 1
        else:
            key = hashlib.blake2b("\0".join(value for column, value in row.items() if column not in MADE).encode(), digest_size=12).digest()
            day, month, date_year = row["DT_LANCAMENTO"].split("/")
            amount = ("-" if row["TP_LANCAMENTO"] == "D" else "") + row["VR_LANCAMENTO"].replace(".", "").replace(",", ".")
            reference = "" if row["NR_DOCUMENTO"] in EMPTY else row["NR_DOCUMENTO"]
            kept.append((key, (f"{date_year}-{month}-{day}", amount, other[1], reference, f"{year}-{number}")))
    return kept, left_out, published


def write(rows, out):
    out.mkdir(exist_ok=True)
    for old in out.glob("rows-*.csv"):
        old.unlink()
    file, files = None, 0
    for row in rows:
        if file is None or file.tell() > MAX_BYTES:
            if file:
                file.close()
            file = (out / f"rows-{files:03}.csv").open("w", encoding="utf-8", newline="")
            files += 1
            writer = csv.writer(file, lineterminator="\n")
            writer.writerow(PREPARED)
        writer.writerow([value.replace("\r", " ").replace("\n", " ") for value in row])  # slices.py needs one line for each row
    if file:
        file.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--years", type=int, nargs="+", choices=sorted(KNOWN_SHA256), default=sorted(KNOWN_SHA256))
    years = sorted(set(parser.parse_args().years))
    sums = {str(year): download(year, CACHE) for year in years}
    rows, seen, left_out, published = [], set(), collections.Counter(), 0
    with concurrent.futures.ProcessPoolExecutor(min(4, len(years))) as pool:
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
        "downloaded": max(dt.datetime.fromtimestamp((CACHE / f"extrato_bancario_partido_{year}.zip").stat().st_mtime,
                                                    dt.timezone.utc).date().isoformat() for year in years),
        "sha256": sums,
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
