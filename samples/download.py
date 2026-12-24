#!/usr/bin/env python3
"""Fetches the sample files whose licence does not allow a copy in this repository.

They go to samples/downloaded/, which git ignores. The tests use them if they are there.
"""
import hashlib
import pathlib
import urllib.request

RAW = "https://raw.githubusercontent.com/"
ODOO = RAW + "OCA/bank-statement-import/07eb94658742a824069db3d6490f88197fede5a4/"
CAMT = ODOO + "account_statement_import_camt/tests/samples/"
SHEET = ODOO + "account_statement_import_sheet_file/tests/fixtures/"
FRANCE = RAW + "OCA/l10n-france/5647885a7cd95882c2e16f8bcb665acba74520dd/account_statement_import_fr_cfonb/tests/samples/"

# name here, address, SHA-256
FILES = [
    ("camt053-odoo.xml", CAMT + "test-camt053",
     "8b4959d587ee701be0315eff082c77848a313ea44596fefbcc359858d6143630"),
    ("camt053-swiss-batch.xml", CAMT + "test-camt053-txdtls",
     "147bcb8e7b579a0bcd606e9e3e2058c9fc088c6ea8f5bf92df4fe06d942887b5"),
    ("camt053-no-entries.xml", CAMT + "test-camt053-no-ntry",
     "084000b2879c54262ffbdc06168685c0e5a97aaeff3b2b7db932b19f493d58ec"),
    ("camt054-odoo.xml", CAMT + "test-camt054",
     "2a6c710eb2db84808030be7b51ff0eb488bfece9a5e9c8e7ab1820420291d2a8"),
    ("statement.xlsx", SHEET + "sample_statement_en.xlsx",
     "78ea5a20888a87a85313f79b1b00a021a241a687a1284400aab5e31e23249554"),
    ("header-further-down.xlsx", SHEET + "sample_statement_offsets.xlsx",
     "cdfb829cfaca797426677555dc581d318e7d643b7b58e431e4f60d72135b529d"),
    ("ambiguous-dates.xlsx", SHEET + "meta_data_separated_credit_debit.xlsx",
     "a773d1039ab42a6dbba50ae5125c107a7cd6e064421cc1e005707e1b61f8afc3"),
    ("french-bank.cfonb", FRANCE + "cfonb_classic.cfo",
     "311884e2f39034b9b5201180fa9abe7921d0923c39c26fe384047b157f237454"),
    ("french-bank-no-line-breaks.cfonb", FRANCE + "cfonb_no_carriage_return.cfo",
     "98241e78e1b05ce776af12b8432078d7c693a913105e7eb36a30693462d2a18e"),
    ("cfonb-library.cfonb", RAW + "dhatim/python-cfonb/aa2cd8c6eb138f62ab6d5fe78405b707658937f9/cfonb/tests/bank_statement.cfo",
     "4f7652b552407f5262ac9641b16b83f0359e19f6f53329d9e7b296b62af112ef"),
    ("credit-card.pdf", RAW + "benjamin-awd/monopoly/53968cc60498225539c90d1c1d530485091b2d3e/src/monopoly/examples/example_statement.pdf",
     "a2b4d495871179f7c825ed8ca343be816f040a86de6cfc669eed34a013763a31"),
]


def main():
    folder = pathlib.Path(__file__).parent / "downloaded"
    folder.mkdir(exist_ok=True)
    for name, url, expected in FILES:
        target = folder / name
        if not target.exists():
            with urllib.request.urlopen(url, timeout=60) as response:
                content = response.read()
            found = hashlib.sha256(content).hexdigest()
            if found != expected:
                raise SystemExit(f"{url} has changed: SHA-256 is {found}, expected {expected}")
            target.write_bytes(content)
        print(target)


if __name__ == "__main__":
    main()
