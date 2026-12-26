"""Writes a scenario as a bank statement or ledger export. One function per parser of the worker."""
from __future__ import annotations

import csv
import io
from collections.abc import Callable
from dataclasses import dataclass
from datetime import date
from decimal import Decimal
from xml.sax.saxutils import escape

from openpyxl import Workbook

from src.scenario import Entry, Scenario


@dataclass(frozen=True)
class Format:
    extension: str
    currency: str
    write: Callable[[Scenario], bytes]
    direction: int = 0  # payment files only hold money that goes out


def _cents(amount: Decimal) -> int:
    return int(abs(amount) * 100)


def _fields(width: int, *parts: tuple[int, str]) -> str:
    """A fixed-width line from pairs of 1-based position and text."""
    line = [" "] * width
    for position, text in parts:
        line[position - 1:position - 1 + len(text)] = text
    if len(line) != width:
        raise ValueError(f"line has {len(line)} instead of {width} characters")
    return "".join(line)


def write_csv(s: Scenario, entries: list[Entry] | None = None) -> bytes:
    out = io.StringIO()
    writer = csv.writer(out)
    writer.writerow(["reference", "transaction_date", "amount", "currency", "counterparty"])
    for e in s.bank if entries is None else entries:
        writer.writerow([e.reference or "", e.day.isoformat(), e.amount, s.currency, e.name])
    return out.getvalue().encode()


def ledger_csv(s: Scenario) -> bytes:
    return write_csv(s, s.ledger)


def write_xlsx(s: Scenario) -> bytes:
    workbook = Workbook()
    sheet = workbook.active
    sheet.append(["reference", "transaction_date", "amount", "currency", "counterparty"])
    for e in s.bank:
        sheet.append([e.reference, e.day, e.amount, s.currency, e.name])
    out = io.BytesIO()
    workbook.save(out)
    return out.getvalue()


def write_mt940(s: Scenario) -> bytes:
    def balance(amount: Decimal, day: date) -> str:
        return f"{'D' if amount < 0 else 'C'}{day:%y%m%d}{s.currency}{abs(amount):.2f}".replace(".", ",")

    lines = ["{1:F01TESTDEFFAXXX0000000000}{2:I940TESTDEFFXXXXN}{4:", ":20:SYNTHETIC", ":25:SYNTHETIC/0001",
             ":28C:1/1", ":60F:" + balance(s.opening, s.bank[0].day)]
    for number, e in enumerate(s.bank, start=1):
        mark = "D" if e.amount < 0 else "C"
        amount = f"{abs(e.amount):.2f}".replace(".", ",")
        lines.append(f":61:{e.day:%y%m%d}{e.day:%m%d}{mark}{amount}NTRF{e.reference or 'NONREF'}//B{number:09d}")
        lines.append(f":86:/NAME/{e.name}/")
    lines += [":62F:" + balance(s.closing, s.bank[-1].day), "-}"]
    return "\r\n".join(lines).encode("latin-1")


def write_camt053(s: Scenario) -> bytes:
    def mark(amount: Decimal) -> str:
        return "DBIT" if amount < 0 else "CRDT"

    def balance(code: str, amount: Decimal, day: date) -> str:
        return (f"<Bal><Tp><CdOrPrtry><Cd>{code}</Cd></CdOrPrtry></Tp><Amt Ccy=\"{s.currency}\">{abs(amount):.2f}</Amt>"
                f"<CdtDbtInd>{mark(amount)}</CdtDbtInd><Dt><Dt>{day}</Dt></Dt></Bal>")

    entries = []
    for number, e in enumerate(s.bank, start=1):
        party = "Cdtr" if e.amount < 0 else "Dbtr"
        entries.append(
            f"<Ntry><NtryRef>{number}</NtryRef><Amt Ccy=\"{s.currency}\">{abs(e.amount):.2f}</Amt>"
            f"<CdtDbtInd>{mark(e.amount)}</CdtDbtInd><Sts><Cd>BOOK</Cd></Sts><BookgDt><Dt>{e.day}</Dt></BookgDt>"
            f"<ValDt><Dt>{e.day}</Dt></ValDt><NtryDtls><TxDtls>"
            f"<Refs><EndToEndId>{e.reference or 'NOTPROVIDED'}</EndToEndId></Refs>"
            f"<RltdPties><{party}><Pty><Nm>{escape(e.name)}</Nm></Pty></{party}></RltdPties></TxDtls></NtryDtls></Ntry>")
    return (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        '<Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08"><BkToCstmrStmt>'
        f"<GrpHdr><MsgId>SYNTHETIC</MsgId><CreDtTm>{s.bank[-1].day}T18:00:00Z</CreDtTm></GrpHdr>"
        "<Stmt><Id>1</Id><Acct><Id><Othr><Id>SYNTHETIC</Id></Othr></Id></Acct>\n"
        + balance("OPBD", s.opening, s.bank[0].day) + balance("CLBD", s.closing, s.bank[-1].day)
        + "\n" + "\n".join(entries) + "\n</Stmt></BkToCstmrStmt></Document>\n").encode()


def write_bai2(s: Scenario) -> bytes:
    """One group per day, because the date belongs to the group."""
    lines = [f"01,SYNTHETIC,TEST,{s.bank[-1].day:%y%m%d},1800,1,,,2/"]
    balance = s.opening
    total = groups = 0  # all amounts of the file, also the balances
    for day in sorted({e.day for e in s.bank}):
        entries = [e for e in s.bank if e.day == day]
        closing = balance + sum((e.amount for e in entries), Decimal(0))
        lines.append(f"02,TEST,SYNTHETIC,1,{day:%y%m%d},,{s.currency},2/")
        lines.append(f"03,SYNTHETIC,{s.currency},010,{int(balance * 100)},,,015,{int(closing * 100)},,/")
        for number, e in enumerate(entries, start=1):
            code = "475" if e.amount < 0 else "142"
            lines.append(f"16,{code},{_cents(e.amount)},,{day:%y%m%d}{number:04d},{e.reference or ''},{e.name}")
        account = int(balance * 100) + int(closing * 100) + sum(_cents(e.amount) for e in entries)
        lines += [f"49,{account},{len(entries) + 2}/", f"98,{account},1,{len(entries) + 4}/"]
        total, groups, balance = total + account, groups + 1, closing
    lines.append(f"99,{total},{groups},{len(lines) + 1}/")
    return "\n".join(lines).encode("ascii")


def write_nacha(s: Scenario) -> bytes:
    lines = [_fields(94, (1, "101 000000000 0000000000"), (24, f"{s.bank[-1].day:%y%m%d}1800A094101SYNTHETIC BANK"),
                     (64, "SYNTHETIC ORIGIN"))]
    entries = 0

    def totals(payments: list[Entry]) -> str:
        debit, credit = (sum(_cents(e.amount) for e in payments if (e.amount < 0) == out) for out in (True, False))
        return f"{0:010d}{debit:012d}{credit:012d}"

    for batch, day in enumerate(sorted({e.day for e in s.bank}), start=1):
        lines.append(_fields(94, (1, "5200SYNTHETIC"), (41, "0000000000PPDPAYMENT"), (70, f"{day:%y%m%d}"),
                             (79, "1"), (88, f"{batch:07d}")))
        payments = [e for e in s.bank if e.day == day]
        for e in payments:
            entries += 1
            trace = f"{entries:015d}"
            lines.append(_fields(94, (1, "627" if e.amount < 0 else "622"), (4, "000000000"), (13, "SYNTHETIC"),
                                 (30, f"{_cents(e.amount):010d}"), (55, e.name[:22]), (79, "1"), (80, trace)))
            # The invoice number has no field of its own in a PPD entry, only the addenda
            lines.append(_fields(94, (1, "705"), (4, e.reference or "NO REFERENCE"), (84, "0001"), (88, trace[-7:])))
        lines.append(_fields(94, (1, f"8200{2 * len(payments):06d}{totals(payments)}"), (88, f"{batch:07d}")))
    blocks = (len(lines) + 1 + 9) // 10
    lines.append(_fields(94, (1, f"9{batch:06d}{blocks:06d}{2 * entries:08d}{totals(s.bank)}")))
    lines += ["9" * 94] * (-len(lines) % 10)  # full blocks of ten lines
    return "\n".join(lines).encode("ascii")


def write_aba(s: Scenario) -> bytes:
    """The date belongs to the file, so every payment has the date of the newest one."""
    day = s.bank[-1].day
    lines = [_fields(120, (1, "0"), (19, "01TST"), (31, "SYNTHETIC"), (57, "000000"), (63, "PAYMENTS"), (75, f"{day:%d%m%y}"))]
    for e in s.bank:
        lines.append(_fields(120, (1, "1000-000"), (9, "000000000"), (19, "50"), (21, f"{_cents(e.amount):010d}"),
                             (31, e.name[:32]), (63, (e.reference or "")[:18]), (81, "000-000000000000"), (97, "SYNTHETIC")))
    total = sum(_cents(e.amount) for e in s.bank)
    lines.append(_fields(120, (1, "7999-999"), (21, f"{total:010d}{total:010d}{0:010d}"), (75, f"{len(s.bank):06d}")))
    return "\n".join(lines).encode("ascii")


def write_cfonb120(s: Scenario) -> bytes:
    def signed(amount: Decimal) -> str:
        digits = f"{_cents(amount):014d}"
        return digits[:-1] + ("}JKLMNOPQR" if amount < 0 else "{ABCDEFGHI")[int(digits[-1])]

    def balance(code: str, amount: Decimal, day: date) -> str:
        return _fields(120, (1, code), (3, "00000"), (17, f"{s.currency}2"), (22, "SYNTHETIC00"), (35, f"{day:%d%m%y}"),
                       (91, signed(amount)))

    lines = [balance("01", s.opening, s.bank[0].day)]
    for number, e in enumerate(s.bank, start=1):
        lines.append(_fields(120, (1, "04"), (3, "00000"), (17, f"{s.currency}2"), (22, "SYNTHETIC00"),
                             (35, f"{e.day:%d%m%y}"), (43, f"{e.day:%d%m%y}"), (49, e.name[:31]), (82, f"{number:07d}"),
                             (91, signed(e.amount)), (105, (e.reference or "")[:16])))
    lines.append(balance("07", s.closing, s.bank[-1].day))
    return "\n".join(lines).encode("latin-1")


def write_cnab240(s: Scenario) -> bytes:
    def mark(amount: Decimal) -> str:
        return "D" if amount < 0 else "C"

    lines = [_fields(240, (1, "00000000"), (73, "SYNTHETIC")),
             _fields(240, (1, "00000011E"), (143, f"{s.bank[0].day:%d%m%Y}"), (151, f"{_cents(s.opening):018d}{mark(s.opening)}"))]
    for number, e in enumerate(s.bank, start=1):
        lines.append(_fields(240, (1, "00000013"), (9, f"{number:05d}E"), (143, f"{e.day:%d%m%Y}"),
                             (151, f"{_cents(e.amount):018d}{mark(e.amount)}"), (177, e.name[:25]),
                             (202, (e.reference or "")[:39])))
    lines.append(_fields(240, (1, "00000015"), (60, f"{_cents(s.closing):018d}{mark(s.closing)}"),
                         (79, f"{s.bank[-1].day:%d%m%Y}")))
    lines.append(_fields(240, (1, "00099999")))
    return "\n".join(lines).encode("latin-1")


FORMATS: dict[str, Format] = {
    "MT940": Format("sta", "EUR", write_mt940),
    "CAMT053": Format("xml", "EUR", write_camt053),
    "BAI2": Format("bai", "USD", write_bai2),
    "NACHA": Format("ach", "USD", write_nacha),
    "ABA": Format("aba", "AUD", write_aba, direction=-1),
    "CFONB120": Format("cfonb", "EUR", write_cfonb120),
    "CNAB": Format("ret", "BRL", write_cnab240),
    "CSV": Format("csv", "EUR", write_csv),
    "XLSX": Format("xlsx", "EUR", write_xlsx),
}


def damage(name: str, content: bytes) -> bytes:
    """Breaks a file the way it happens in practice, to show how the worker reports it."""
    if name == "XLSX":
        return content[: len(content) // 2]  # interrupted transfer
    lines = content.split(b"\n")
    middle = len(lines) // 2
    if name in ("MT940", "CAMT053", "BAI2", "CFONB120", "CNAB"):
        # A lost transaction: every line is valid, but the balances do not add up
        while not any(key in lines[middle] for key in (b":61:", b"<Ntry>", b"16,", b"04", b"E ")):
            middle += 1
        del lines[middle]
    else:
        lines[middle] = lines[middle].replace(b"0", b"O")  # a scanner reads zeros as letters
    return b"\n".join(lines)
