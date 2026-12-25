#!/usr/bin/env python3
"""Thousands of small reconciliations with TWO real sides: the bank statement of a party organization and its own books.

    python3 samples/real-volume/tse/cases.py                       # 2021 to 2023
    python3 samples/real-volume/tse/cases.py --years 2023

Both sides come from the electoral court of Brazil, but from different hands: the statement from the bank, the books from the party. The
files go to out/cases/: cases.json, and for each organization bank.csv, ledger.csv and answers.csv. See README.md.
"""
import argparse
import collections
import concurrent.futures
import csv
import hashlib
import io
import json
import re
import shutil
import zipfile

import prepare
from prepare import CACHE, EMPTY, HERE
from organizations import digits, is_company_number, is_organization, may_be_a_person_number, plain  # the path is set in prepare.py

BOOKS = "https://cdn.tse.jus.br/estatistica/sead/odsele/prestacao_contas_anual_partidaria/prestacao_contas_anual_partidaria_{}.zip"
# What the court delivered on 2026-12-25, see prepare.py
KNOWN_BOOKS = {
    2021: "50d5b3e389b49901dffe00d452e1917690b9356e205a4a529343cdc44414fa02",
    2022: "c2241aba322853822c94b07216fce374ed16ca59e41fd92fe41a87c354eba198",
    2023: "a184d5a91c2574857eae33e35d9be613bdd32c64d6e43a0eaa6f891fc98fdda7",
}
COLUMNS = ["row", "date", "amount", "counterparty", "reference"]
# The document number is free text in the books, and some wrote a name there. Only these words may be in it
USUAL = set("""TARIFA TARIFAS TAR FGTS INSS IRRF IRPJ NFSE NFE NFCE NFC NFS PIS COFINS CSLL COD DARF DARFS GRU GPS GUIA ISS ISSQN IPTU ADIANTAMENTO EXTRATO
    ALUGUEL DOC TED PIX BOLETO FATURA FAT RECIBO REC NOTA FISCAL CONTRATO CUPOM CHEQUE FOLHA PACOTE SERVICOS SERVIC SERV PREST PARC PARCELA MES
    DIVERSOS VARIOS SEM NUMERO NUM ENVIADO TRANSF TRANSFERENCIA ELETRONICA ELETR DEBITO CREDITO CONTA LUZ AGUA ENERGIA INTERNET TELEFONE
    JAN FEV MAR ABR MAI JUN JUL AGO SET OUT NOV DEZ JANEIRO FEVEREIRO MARCO ABRIL MAIO JUNHO JULHO AGOSTO SETEMBRO OUTUBRO NOVEMBRO DEZEMBRO""".split())


class Row:
    __slots__ = ("key", "holder", "date", "amount", "name", "reference", "partner")

    def __init__(self, key, holder, date, amount, name, reference, partner):
        self.key, self.holder, self.date, self.amount = key, holder, date, amount
        self.name, self.reference, self.partner = name, reference, partner


def read(path, name):
    with zipfile.ZipFile(path) as archive, archive.open(name) as file:
        yield from csv.DictReader(io.TextIOWrapper(file, encoding="latin-1", newline=""), delimiter=";")


def money(text):
    """The court writes 488,63 and 494 and 639,4 and ,5 in the same column."""
    whole, _, rest = text.replace(".", "").partition(",")
    return f"{int(whole or 0)}.{rest.ljust(2, '0')}"


def iso(text):
    day, month, year = text.split("/")
    return f"{year}-{month}-{day}"


def has_other_words(document):
    return any(word not in USUAL for word in re.findall(r"[A-Z]{3,}", plain(document)))


def checked(row, holder, number, name, date, amount, document, left_out, side, known):
    """The row as our system will see it, or None. The same rules for both sides."""
    if (number, name) not in known:
        known[number, name] = is_company_number(number) and is_organization(name)
    document = "" if document in EMPTY else document
    if not known[number, name]:
        reason = "counterparty is not clearly an organization"
    elif number == holder:
        reason = "between accounts of the same organization"
    elif may_be_a_person_number(document) or has_other_words(document):
        reason = "document number may name a person"
    elif not re.search(r"[1-9]", amount):
        reason = "amount of zero"
    else:
        key = hashlib.blake2b("\0".join(value for column, value in row.items()
                                        if column not in prepare.MADE + ("AA_EXERCICIO",)).encode(), digest_size=12).digest()
        return Row(key, holder, iso(date), amount, " ".join(name.split()), document, number)
    left_out[f"{side}: {reason}"] += 1
    return None


def read_year(year):
    bank, ledger, left_out, known, published = [], [], collections.Counter(), {}, collections.Counter()
    for row in prepare.rows_of(CACHE / f"extrato_bancario_partido_{year}.zip"):
        published["bank"] += 1
        if row["TP_LANCAMENTO"] not in ("C", "D"):
            left_out["bank: neither debit nor credit"] += 1
            continue
        amount = ("-" if row["TP_LANCAMENTO"] == "D" else "") + money(row["VR_LANCAMENTO"])
        bank.append(checked(row, row["NR_CNPJ"], row["NR_CPF_CNPJ_CONTRAPARTE"], row["NM_CONTRAPARTE"], row["DT_LANCAMENTO"], amount,
                            row["NR_DOCUMENTO"], left_out, "bank", known))
    books = CACHE / f"prestacao_contas_anual_partidaria_{year}.zip"
    for row in read(books, f"despesa_anual_{year}_BRASIL.csv"):
        published["books, money out"] += 1
        if row["TP_DESPESA"] == "#NULO#":
            left_out["books: no payment"] += 1
            continue
        ledger.append(checked(row, row["NR_CNPJ_PRESTADOR_CONTA"], row["NR_CPF_CNPJ_FORNECEDOR"], row["NM_FORNECEDOR"], row["DT_PAGAMENTO"],
                              "-" + money(row["VR_PAGAMENTO"]), row["NR_DOCUMENTO"], left_out, "books", known))
    for row in read(books, f"receita_anual_{year}_BRASIL.csv"):
        published["books, money in"] += 1
        if row["DS_TP_NATUREZA_RECURSO"] != "Financeiro":
            left_out["books: received, but not as money"] += 1
            continue
        ledger.append(checked(row, row["NR_CNPJ_PRESTADOR_CONTA"], row["NR_CPF_CNPJ_DOADOR"], row["NM_DOADOR"], row["DT_RECEITA"],
                              money(row["VR_RECEITA"]), row["NR_DOCUMENTO"], left_out, "books", known))
    return [row for row in bank if row], [row for row in ledger if row], left_out, published


def proofs(bank, ledger):
    """The document number and the company number, if both sides have them. Never the amount or the date, so that those can be checked."""
    def key(row):
        number = digits(row.reference).lstrip("0")
        return f"{row.partner}-{number}" if len(number) >= 4 else ""
    both = ({key(row) for row in bank} & {key(row) for row in ledger}) - {""}
    return [[key(row) if key(row) in both else "" for row in side] for side in (bank, ledger)]


def write(path, header, rows):
    with path.open("w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file, lineterminator="\n")
        writer.writerow(header)
        writer.writerows(rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--years", type=int, nargs="+", choices=sorted(KNOWN_BOOKS), default=sorted(KNOWN_BOOKS))
    years = sorted(set(parser.parse_args().years))
    sums = {}
    for year in years:
        for name, link, known in (("extrato_bancario_partido", prepare.FILES, prepare.KNOWN_SHA256),
                                  ("prestacao_contas_anual_partidaria", BOOKS, KNOWN_BOOKS)):
            sums[f"{name}_{year}"] = prepare.download(year, CACHE, name, link, known)

    sides, left_out, published = {}, collections.Counter(), collections.Counter()
    with concurrent.futures.ProcessPoolExecutor(min(3, len(years))) as pool:
        seen = set()
        for bank, ledger, reasons, count in pool.map(read_year, years):
            left_out += reasons
            published += count
            keys = set()
            for number, side in enumerate((bank, ledger)):
                for row in side:
                    if row.key in seen:
                        left_out["also in the file of an earlier year"] += 1
                        continue
                    keys.add(row.key)
                    sides.setdefault(row.holder, ([], []))[number].append(row)
            seen |= keys

    out = HERE / "out" / "cases"
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    ready = [pair for pair in sides.values() if pair[0] and pair[1]]
    left_out["organizations with only one side"] = len(sides) - len(ready)
    left_out["rows of organizations with only one side"] = sum(len(a) + len(b) for a, b in sides.values() if not (a and b))
    for pair in ready:
        for side in pair:
            side.sort(key=lambda row: (row.date, row.amount, row.name, row.reference))
    ready.sort(key=lambda pair: (-len(pair[0]) - len(pair[1]), pair[0][0].holder))
    cases = []
    for number, (bank, ledger) in enumerate(ready, 1):
        folder = out / f"{number:04}"
        folder.mkdir()
        proven = proofs(bank, ledger)
        answers = []
        for name, side, rows, proof in (("bank", "BANK", bank, proven[0]), ("ledger", "ERP", ledger, proven[1])):
            write(folder / f"{name}.csv", COLUMNS, [(i, row.date, row.amount, row.name, row.reference) for i, row in enumerate(rows, 1)])
            answers += [(side, i, row.partner, text) for i, (row, text) in enumerate(zip(rows, proof), 1)]
        write(folder / "answers.csv", ["side", "row", "partner", "proof"], answers)
        dates = [row.date for row in bank + ledger]
        cases.append({"name": f"Party account {number:04}", "folder": folder.name, "from": min(dates), "to": max(dates), "bankRows": len(bank),
                      "ledgerRows": len(ledger), "proven": len({text for text in proven[0] if text})})
    facts = {
        "level": 1,
        "source": {
            "name": "Bank statements and books of party organizations, Brazil",
            "publisher": "Tribunal Superior Eleitoral (TSE), the electoral court of Brazil",
            "link": "https://dadosabertos.tse.jus.br/dataset/?groups=prestacao-de-contas-partidarias",
            "licence": "Creative Commons Attribution, the publisher names no version",
            "attribution": "Source: Tribunal Superior Eleitoral (TSE), dadosabertos.tse.jus.br, Creative Commons Attribution. Changed: only rows with "
                           "an organization on the other side, without the holder, the text of the bank and the numbers of the accounts.",
            "years": years,
            "sha256": sums,
            "published": dict(published),
            "left out": dict(left_out),
        },
        "currency": "BRL",
        "cases": cases,
    }
    (out / "cases.json").write_text(json.dumps(facts, indent=1) + "\n", encoding="utf-8")
    size = [case["bankRows"] + case["ledgerRows"] for case in cases]
    print(json.dumps({"published": published, "left out": left_out, "organizations": len(cases), "bank rows": sum(c["bankRows"] for c in cases),
                      "ledger rows": sum(c["ledgerRows"] for c in cases), "rows in the 1, 100, 500 largest": [sum(size[:n]) for n in (1, 100, 500)],
                      "organizations with a proof": sum(c["proven"] > 0 for c in cases), "proofs": sum(c["proven"] for c in cases)}, indent=1))


if __name__ == "__main__":
    main()
