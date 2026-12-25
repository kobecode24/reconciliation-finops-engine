"""Reads the bank statements and the books of the political parties of Brazil, as the electoral court (TSE) publishes them.

    bank, books, dropped = organizations_only(statements(2025), declared(2025))
    proofs = proven(bank rows of one holder, book rows of the same holder)

The banks send the statements to the court, the parties declare their accounts themselves. See README.md.
"""
import collections
import csv
import datetime as dt
import hashlib
import io
import pathlib
import re
import time
import urllib.request
import zipfile

from organizations import is_company_number, is_organization, is_short_for, may_be_a_person_number, only_words_of_persons, plain

CACHE = pathlib.Path(__file__).resolve().parent.parent / ".cache" / "tse"
CDN = "https://cdn.tse.jus.br/estatistica/sead/odsele/prestacao_contas_anual_partidaria/"
STATEMENTS, DECLARED = "extrato_bancario_partido_{}", "prestacao_contas_anual_partidaria_{}"
# What the court delivered on 2026-12-25. It publishes new files every week, so another sum is no error.
KNOWN_SHA256 = {
    "extrato_bancario_partido_2022.zip": "7cf214ea179ac9c8ecdc8cde6a591992c71c2a61f3d56627f569ad5b4ca175a6",
    "prestacao_contas_anual_partidaria_2022.zip": "c2241aba322853822c94b07216fce374ed16ca59e41fd92fe41a87c354eba198",
    "extrato_bancario_partido_2023.zip": "505e6f2f6de8c8f8928c9fe0f04d45f6e6c00a257fd81d6e66ee89d0428e8bdc",
    "extrato_bancario_partido_2024.zip": "6b4b557ebad6092002a8b35f5edb4773998a5ab9a8e8416afdf98945a6111d5f",
    "extrato_bancario_partido_2025.zip": "ddf4efed4130029944e1c2947f4369fa9d994c656c395bb54e125336f2e85450",
    "prestacao_contas_anual_partidaria_2023.zip": "a184d5a91c2574857eae33e35d9be613bdd32c64d6e43a0eaa6f891fc98fdda7",
    "prestacao_contas_anual_partidaria_2024.zip": "6aa74e16c5f166f3aa9a497a5a25f83cf4fee9002cc94528e1d662329e23d471",
    "prestacao_contas_anual_partidaria_2025.zip": "f77b0821ae7203f009eb0ad02ba6e6fdf90bdaaf36e39c99fe5c7d5b8eb48c94",
}

# Bookings of the bank itself. There is no other party, or it is the bank
OWN_BOOKINGS = {"TARIFAS", "ENCARGOS", "IMPOSTO DE RENDA", "APLICAÇÃO", "RESGATE DE APLICAÇÃO"}
# Some banks write the name of the receiver into the text. Only texts that many accounts have are kept
MIN_ROWS_OF_A_TEXT, MIN_HOLDERS_OF_A_TEXT = 20, 10
# Words that parties write instead of a document number. A row with any other word is dropped, it could be a name
WORDS = set("""DIVERSOS DIVERSAS VARIOS NFSE NFCE NFE NFS DANFE SALARIO SALARIOS TARIFA TARIFAS ALUGUEL ADIANTAMENTO INSS IRRF FGTS PIS COFINS CSLL ISS DARF GPS GRU
    DAS FOLHA EXTRATO MENSAL FERIAS RECIBO CONTRATO PACOTE PARCELA PARC NUMERO FATURA BOLETO NOTA FISCAL REF SEM JAN FEV MAR ABR MAI JUN JUL AGO SET OUT NOV
    DEZ JANEIRO FEVEREIRO MARCO ABRIL MAIO JUNHO JULHO AGOSTO SETEMBRO OUTUBRO NOVEMBRO DEZEMBRO""".split())


class Row:
    """One row of the bank or of the books."""
    __slots__ = ("holder", "account", "fund", "number", "date", "cents", "reference", "name", "text", "kind", "line")

    def __init__(self, holder, account, fund, number, date, cents, reference, name, text, kind, line):
        self.holder, self.account, self.fund, self.number, self.date, self.cents = holder, account, fund, number, date, cents
        self.reference, self.name, self.text, self.kind, self.line = reference, name, text, kind, line

    @property
    def company(self):
        """The first eight digits of the company number. The rest is the branch: tax offices and power companies have many."""
        return self.number[:8] if len(self.number) == 14 else ""

    @property
    def key(self):
        """The digits of the document number, or None if it is too short to say anything."""
        key = re.sub(r"\D", "", self.reference).lstrip("0")
        return key if len(key) >= 4 else None


# ── Download ─────────────────────────────────────────────────────────────

def download(name):
    """@return the file, from the cache if it is there, and its check sum"""
    CACHE.mkdir(parents=True, exist_ok=True)
    target = CACHE / name
    if not target.exists():
        print("Downloading", CDN + name)
        partial = target.with_suffix(".part")
        with urllib.request.urlopen(CDN + name, timeout=300) as response, partial.open("wb") as file:
            while block := response.read(1 << 20):
                file.write(block)
        partial.replace(target)
        time.sleep(2)
    with target.open("rb") as file:
        found = hashlib.file_digest(file, "sha256").hexdigest()
    if found != KNOWN_SHA256.get(name):
        print(f"Note: the court has published a newer {name} since this was written, so the numbers can differ")
    return target, found


def table(archive, member):
    path, _ = download(archive.format(member[1]) + ".zip")
    with zipfile.ZipFile(path) as opened, opened.open(member[0].format(member[1]) + ".csv") as file:
        yield from enumerate(csv.DictReader(io.TextIOWrapper(file, "latin-1", newline=""), delimiter=";"), 2)


def value(text):
    text = " ".join(text.split())
    return "" if text in ("#NULO", "#NULO#", "#NE", "#NE#", "-1", "-3") else text


def cents(text):
    whole, _, rest = text.replace(".", "").partition(",")
    sign = -1 if whole.startswith("-") else 1
    return sign * (int(whole.lstrip("-") or 0) * 100 + int(rest.ljust(2, "0")))


def day(text):
    return dt.datetime.strptime(text[:10], "%d/%m/%Y").date()


def statements(year):
    """All rows of all accounts, as the banks sent them."""
    for line, row in table(STATEMENTS, (STATEMENTS, year)):
        sign = {"C": 1, "D": -1}.get(row["TP_LANCAMENTO"])
        yield Row(row["NR_CNPJ"], (row["CD_BANCO"], row["NR_AGENCIA"], row["NR_CONTA"]), value(row["CD_FONTE_RECURSO"]), value(row["NR_CPF_CNPJ_CONTRAPARTE"]),
                  day(row["DT_LANCAMENTO"]), sign and sign * cents(row["VR_LANCAMENTO"]), value(row["NR_DOCUMENTO"]), value(row["NM_CONTRAPARTE"]),
                  value(row["DS_LANCAMENTO"]), row["DS_TIPO_OPERACAO"], line)


def declared(year):
    """All payments and receipts that went through a bank, as the parties declared them."""
    for line, row in table(DECLARED, ("despesa_anual_{}_BRASIL", year)):
        if row["TP_DESPESA"] != "#NULO#":  # these say that there was no movement
            yield Row(row["NR_CNPJ_PRESTADOR_CONTA"], None, value(row["CD_FONTE_DESPESA"]), value(row["NR_CPF_CNPJ_FORNECEDOR"]), day(row["DT_PAGAMENTO"]), -cents(row["VR_PAGAMENTO"]),
                      value(row["NR_DOCUMENTO"]), value(row["NM_FORNECEDOR"]), value(row["DS_GASTO"]), "expense", line)
    for line, row in table(DECLARED, ("receita_anual_{}_BRASIL", year)):
        # Gifts of goods and services never go through a bank account
        if value(row["DT_RECEITA"]) and row["DS_TP_NATUREZA_RECURSO"] == "Financeiro":
            yield Row(row["NR_CNPJ_PRESTADOR_CONTA"], None, value(row["CD_TP_FONTE_RECURSO"]), value(row["NR_CPF_CNPJ_DOADOR"]), day(row["DT_RECEITA"]), cents(row["VR_RECEITA"]),
                      value(row["NR_DOCUMENTO"]), value(row["NM_DOADOR"]), value(row["DS_RECEITA"]), "income", line)


# ── Only organizations ───────────────────────────────────────────────────

def words_of_persons(rows):
    """Words that at least three different names of persons have, and not fewer than the names of companies."""
    count = {11: collections.Counter(), 14: collections.Counter()}
    for size, name in {(len(row.number), plain(row.name)) for row in rows if len(row.number) in count}:
        count[size].update(set(re.split(r"[^A-Z0-9]+", name)))
    return {word for word, times in count[11].items() if times >= 3 and times >= count[14][word]}


def full_names(rows):
    """For each company number the names that show an organization. None if one of its names is probably a person."""
    persons, names, doubtful = words_of_persons(rows), collections.defaultdict(set), set()
    for number, name in {(row.number, row.name) for row in rows if len(row.number) == 14}:
        if is_company_number(number) and is_organization(name):
            names[number].add(name)
            if only_words_of_persons(name, persons):
                doubtful.add(number)
    return {number: found for number, found in names.items() if number not in doubtful}


def named(row, names):
    return row.number in names and (is_organization(row.name) or any(is_short_for(row.name, full) for full in names[row.number]))


def organizations_only(bank, books):
    """@return the rows that are left, and for each side why the others were dropped"""
    bank, books = list(bank), list(books)
    names = full_names(bank + books)
    parties = {row.holder[:8] for row in bank + books}
    count, holders = collections.Counter(), collections.defaultdict(set)
    for row in bank:
        count[row.text] += 1
        holders[row.text].add(row.holder)
    dropped = {"bank": collections.Counter(), "books": collections.Counter()}
    left = {"bank": [], "books": []}
    for side, rows in (("bank", bank), ("books", books)):
        for row in rows:
            own = side == "bank" and row.kind in OWN_BOOKINGS and len(row.number) != 11
            if row.cents is None:
                reason = "neither money in nor out"
            elif not row.cents:
                reason = "amount is zero"
            elif len(row.number) == 11:
                reason = "other side is a person"
            elif row.company in parties:
                reason = "transfer within a party"
            elif not own and not named(row, names):
                reason = "other side is not clearly an organization"
            elif may_be_a_person_number(row.reference):
                reason = "document number may be the tax number of a person"
            elif any(word not in WORDS for word in re.findall(r"[A-Z]{3,}", plain(row.reference))):
                reason = "words in the document number"
            else:
                if own and not named(row, names):
                    row.name = ""
                if side == "bank" and (count[row.text] < MIN_ROWS_OF_A_TEXT or len(holders[row.text]) < MIN_HOLDERS_OF_A_TEXT):
                    row.text = ""
                left[side].append(row)
                continue
            dropped[side][reason] += 1
    return left["bank"], left["books"], dropped


# ── What belongs together ────────────────────────────────────────────────

def proven(bank, books):
    """What belongs together because both sides published the same two numbers: the one of the document and the one of
    the company (see Row.company). Names, amounts and dates are not used, so they can be checked with it.

    @param bank, books rows of the same holder, a document number means nothing outside of it
    @return {row: proof} for the rows that have a partner. The same proof stands for the same document
    """
    sides = []
    for rows in (bank, books):
        keys = collections.defaultdict(list)
        for row in rows:
            if row.key and row.company:
                keys[row.key, row.company].append(row)
        sides.append(keys)
    both = sorted(sides[0].keys() & sides[1].keys())
    return {row: f"document {number}" for number, key in enumerate(both, 1) for keys in sides for row in keys[key]}
