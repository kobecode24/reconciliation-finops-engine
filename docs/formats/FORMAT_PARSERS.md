# Supported Format Parsers — Reference Guide

## Parser Architecture

All parsers implement the `FormatParser` SPI (Service Provider Interface) and are auto-discovered by Spring via `List<FormatParser>` injection. File format is auto-detected by `FormatDetector` using 512-byte header sniffing.

```
FormatParser (interface)
├── CsvFormatParser          — Generic CSV (uniVocity streaming)
├── XlsxFormatParser         — Excel (fastexcel-reader streaming)
├── MT940FormatParser        — SWIFT FIN bank statements
├── BAI2FormatParser         — US banking (hierarchical records)
├── CAMT053FormatParser      — ISO 20022 XML (StAX streaming)
├── CNAB240FormatParser      — Brazil FEBRABAN (240-char fixed-width)
├── ABAFormatParser          — Australia Cemtext (120-char fixed-width)
├── NACHAFormatParser        — US ACH (94-char fixed-width)
└── CFONB120FormatParser     — France (120-char fixed-width, zoned decimal)
```

## Format Quick Reference

| Format | Region | Width | Encoding | Decimal | Scale Factor | Key Feature |
|--------|--------|-------|----------|---------|--------------|-------------|
| CSV | Global | Variable | Auto-detected | `.` | 1 | uniVocity streaming |
| XLSX | Global | Binary | N/A | `.` | 1 | fastexcel streaming |
| MT940 | Global | Variable | ISO-8859-1 | `,` | 1 | D/C indicators, :86: enrichment |
| BAI2 | 🇺🇸 US | Variable | US-ASCII | none | **100** | Cents trap, type codes |
| CAMT.053 | Global | XML | UTF-8 | `.` | 1 | StAX (JAXB forbidden), XXE prevention |
| CNAB 240 | 🇧🇷 Brazil | 240 | ISO-8859-1 | none | **100** | Segments A/J, centavos |
| ABA | 🇦🇺 Australia | 120 | US-ASCII | none | **100** | Cents unsigned, BSB codes |
| NACHA | 🇺🇸 US | 94 | US-ASCII | none | **100** | Record types 1-9, trace numbers |
| CFONB 120 | 🇫🇷 France | 120 | ISO-8859-1 | none | **100** | EBCDIC zoned decimal sign |

## Amount Handling — The "BigDecimal Cents Trap"

**CRITICAL:** Many banking formats store amounts as integers in cents/centavos:
- `000000050000` in BAI2 = **$500.00**, NOT $50,000
- `000000050000` in ABA = **AU$500.00**, NOT AU$50,000
- `000000050000` in CNAB = **R$500.00**, NOT R$50,000

Each parser declares `amountScaleFactor()`:
- Returns `1` → amounts are already decimal (CSV, XLSX, CAMT.053)
- Returns `100` → divide raw integer by 100 (BAI2, ABA, NACHA, CNAB, CFONB)

## Detection Priority

FormatDetector checks in this order (most specific first):
1. **PK zip signature** (bytes 0x50 0x4B) → XLSX
2. **`<?xml` + `BkToCstmrStmt`** → CAMT.053
3. **`:20:`** tag → MT940
4. **`01,`** prefix → BAI2
5. **`01REMESSA` / `02RETORNO`** → CNAB
6. **94-char + `101`** header → NACHA
7. **120-char + type `0`** → ABA
8. **120-char + `01` prefix** → CFONB 120
9. **Extension fallback** → based on file extension
10. **Default** → CSV (most permissive)
