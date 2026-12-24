# Sample files

Files of banks and of open-source libraries for the formats we read, and a script that builds a large case
from real payments. The tests read every file (`RealSamplesTest`, `PdfSamplesTest`) and compare it with
[`expected.csv`](expected.csv): number of rows, sum, balances, and the reason if a file has to be refused.

## How real are they?

**No file here is an untouched statement of a real account.** Nobody publishes those, and we would not commit one.
The column `origin` in `expected.csv` says what a file is, as far as its source tells:

| Origin | Meaning |
|---|---|
| `anonymized` | comes from a bank. Somebody changed names, numbers and often amounts before publishing it |
| `example` | an example of a bank, of its test system or of the specification |
| `test` | written by the authors of a library for their tests |

- In many anonymized files the balances no longer add up, because the amounts were changed and the balances were not.
  They have to be refused, like a file with missing rows. The test still checks that every row is read.
- The CNAB 240 files are lists of paid boletos (segments T and U). We found no account statement (segment E) that may
  be used. Our reader for it is only tested with files we made.
- The three PDF files are made up, bank included. We found no real statement in PDF with a usable licence.
- NACHA has only test files, and for Excel there are only the test files that `download.py` fetches.
- We replaced names and account numbers that could belong to a private person with `X` and `9`, without changing the length.

## The large case

```bash
python3 samples/large.py                    # everything, 915,066 rows, 47 seconds without the download
python3 samples/large.py --rows 10000       # a quick look
python3 samples/reconcile.py                # upload, reconcile, compare with expected.json
```

The files go to `samples/out/`, the download to `samples/.cache/`; git ignores both. Only Python 3.11 is needed.

**The ledger is real.** It has the vendor payments of the City of Chicago
([dataset s4vu-giwb](https://data.cityofchicago.org/d/s4vu-giwb)): date, voucher number, amount, vendor, department and
contract as published. Four things are ours:

- The city publishes payments older than about two years as one sum per vendor, contract and year. There are 120,353 of
  them. They count as December 31st, with contract and year as reference.
- It writes "Multiple" instead of a voucher number for some payments. They get a running number.
- Payments are money out, so the amounts are negative. A dozen payments of zero are left out.
- Payments after 2026-11-30 are left out, because the city adds new ones every day.

**The bank statement is derived** from the ledger, with a fixed seed. No bank ever wrote it:

| Rule | In the full case |
|---|---|
| 35% of the vendors get one transfer a day for all their vouchers, at most 20 in a line. The others get one check per voucher | 38,105 groups |
| The bank books one to three days later, never on a weekend | all |
| Names are in capitals, without accents and cut after 35 characters | all |
| The voucher number is missing | 14,628 |
| A small part of the amount is missing, up to 4 dollars | 446 |
| A transfer for up to five vouchers names none of them | 91 |
| Two digits of the amount are swapped | 585 |
| The bank does not book a payment | 585 |
| The bank books a payment twice | 585 |
| The bank books the last payment only in the next period | 1 |
| Bank fee once a month, which the ledger does not know | 79 |

Mistakes are only made where no other payment could be confused with them. Otherwise the system would rightly
ask a person, and `expected.json` could not say exactly what has to come out.

**Measured** on 4 cores and 16 GB, all services on one machine, without the AI model:

| Rows (ledger + bank) | Import | Matching | Heap of the worker | Result |
|---|---|---|---|---|
| 115,040 + 85,406 | 9 s | 24 s | 768 MB | as in `expected.json` |
| 492,000 + 423,066 | 55 s | 159 s | 4 GB (1.5 GB in use) | as in `expected.json` |

The number of matches of every rule and the number of open rows were compared too. `scripts/services.sh` gives the worker
768 MB, which is not enough for the full case: the matching then fails for lack of memory.

**Terms.** The portal says "See Terms of Use" and names no open licence, so nothing of it is in this repository. We could
not open the terms from the machine where this was made: read them before you publish anything made from the data. The
list also has names of private persons who got money from the city. Do not show it in public.

The sum of the download is checked again on every use. If the city corrects old payments, the script says so and
the numbers change a little; `expected.json` always fits the files next to it.

We did not take the Czech bank data of PKDD'99 ("Berka", 1,056,320 transactions), because its licence is unclear.

## Files we may not copy

```bash
python3 samples/download.py
```

This fetches 11 more files into `samples/downloaded/`, which git ignores. Their licences are AGPL (OCA, monopoly) and LGPL
(python-cfonb), which do not fit into this repository. The tests skip them if they are not there.

## Sources

All copied on 2026-12-24.

| File | Source | Commit | Licence | Changed |
|---|---|---|---|---|
| `mt940/abn-amro.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/abnamro.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) | names and numbers masked |
| `mt940/asn-bank.sta` | wolph/mt940 `mt940_tests/ASNB/mt940_with_spaces_for_entry_date.txt` | `043d814` | [BSD-3-Clause](licences/wolph-mt940.txt) | names and numbers masked |
| `mt940/citibank.sta` | wolph/mt940 `mt940_tests/citi/mt940.txt` | `043d814` | [BSD-3-Clause](licences/wolph-mt940.txt) |  |
| `mt940/commerzbank.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/commerzbank.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) |  |
| `mt940/deutsche-bank-saas.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/bug-core-5401.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) |  |
| `mt940/german-currencies.sta` | railslove/cmxl `spec/fixtures/mt940-deutsche_bank.txt` | `191c119` | [MIT](licences/cmxl.txt) |  |
| `mt940/handelsbanken.sta` | railslove/cmxl `spec/fixtures/mt940-handelsbank.txt` | `191c119` | [MIT](licences/cmxl.txt) |  |
| `mt940/ing.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/ing-unix.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) | names and numbers masked |
| `mt940/knab.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/knab.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) |  |
| `mt940/lbbw.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/lbbw.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) | names and numbers masked |
| `mt940/mbank.sta` | wolph/mt940 `mt940_tests/mBank/mt940.sta` | `043d814` | [BSD-3-Clause](licences/wolph-mt940.txt) |  |
| `mt940/mbank-mt942.sta` | wolph/mt940 `mt940_tests/mBank/mt942.sta` | `043d814` | [BSD-3-Clause](licences/wolph-mt940.txt) |  |
| `mt940/multicash-old.sta` | wolph/mt940 `mt940_tests/self-provided/raphaelm.sta` | `043d814` | [BSD-3-Clause](licences/wolph-mt940.txt) |  |
| `mt940/oldenburgische-landesbank.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/K4262927_20200905-080000-952.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) | names and numbers masked |
| `mt940/postbank-sepa-test.sta` | wolph/mt940 `mt940_tests/betterplace/sepa_mt9401.sta` | `043d814` | [Apache-2.0, betterplace](licences/betterplace-mt940_parser.txt) | names and numbers masked |
| `mt940/postfinance.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/postfinance.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) |  |
| `mt940/rabobank.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/rabobank.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) | names and numbers masked |
| `mt940/rabobank-iban.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/rabobank-iban.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) |  |
| `mt940/raiffeisen-hungary.sta` | wolph/mt940 `mt940_tests/self-provided/raiffeisen-cmi.sta` | `043d814` | [BSD-3-Clause](licences/wolph-mt940.txt) |  |
| `mt940/sberbank-hungary.sta` | wolph/mt940 `mt940_tests/sberbank/171011_01234945.sta` | `043d814` | [BSD-3-Clause](licences/wolph-mt940.txt) |  |
| `mt940/sns-bank.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/sns.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) | names and numbers masked |
| `mt940/sparkasse.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/sparkasse.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) |  |
| `mt940/sparkasse-february-30.sta` | wolph/mt940 `mt940_tests/self-provided/february_30.sta` | `043d814` | [BSD-3-Clause](licences/wolph-mt940.txt) |  |
| `mt940/triodos.sta` | sandermarechal/jejik-mt940 `tests/Jejik/Tests/MT940/Fixture/document/triodos.txt` | `d9c856e` | [MIT](licences/jejik-mt940.txt) |  |
| `camt/camt052-vr-bank.xml` | viafintech/camt_parser `spec/fixtures/052/valid_example.xml` | `e00f0d7` | [MIT](licences/camt_parser.txt) |  |
| `camt/camt053-vr-bank.xml` | viafintech/camt_parser `spec/fixtures/053/valid_example.xml` | `e00f0d7` | [MIT](licences/camt_parser.txt) |  |
| `camt/camt053-postfinance-v04.xml` | viafintech/camt_parser `spec/fixtures/053/valid_example_v4.xml` | `e00f0d7` | [MIT](licences/camt_parser.txt) |  |
| `camt/camt053-zkb-v08.xml` | viafintech/camt_parser `spec/fixtures/053/valid_example_v8.xml` | `e00f0d7` | [MIT](licences/camt_parser.txt) |  |
| `camt/camt053-ing-batch.xml` | viafintech/camt_parser `spec/fixtures/053/valid_example_with_batch.xml` | `e00f0d7` | [MIT](licences/camt_parser.txt) |  |
| `camt/camt053-iso-example.xml` | sebastienrousseau/bankstatementparser `tests/test_data/camt.053.001.02.xml` | `80c3857` | [MIT or Apache-2.0](licences/bankstatementparser.txt) |  |
| `camt/camt053-two-statements.xml` | genkgo/camt `test/data/camt053.v2.multi.statement.xml` | `96ffa76` | [MIT](licences/genkgo-camt.txt) |  |
| `camt/camt054-postfinance-v04.xml` | viafintech/camt_parser `spec/fixtures/054/valid_example.xml` | `e00f0d7` | [MIT](licences/camt_parser.txt) |  |
| `camt/camt054-iso-example-v08.xml` | genkgo/camt `test/data/camt054.v8.xml` | `96ffa76` | [MIT](licences/genkgo-camt.txt) |  |
| `bai2/citibank-uk.bai` | ministryofjustice/bai2 `tests/data/citi_example.bai2` | `6696a72` | [MIT](licences/ministryofjustice-bai2.txt) | names and numbers masked |
| `bai2/natwest.bai` | ministryofjustice/bai2 `tests/data/nwb_example.bai2` | `6696a72` | [MIT](licences/ministryofjustice-bai2.txt) |  |
| `bai2/silicon-valley-bank.bai` | ministryofjustice/bai2 `tests/data/svb_us_example.bai2` | `6696a72` | [MIT](licences/ministryofjustice-bai2.txt) |  |
| `bai2/canada-value-dates.bai` | moov-io/bai2 `test/testdata/sample1.txt` | `8a7261b` | [Apache-2.0](licences/moov-io.txt) |  |
| `bai2/specification-example.bai` | moov-io/bai2 `test/testdata/sample2.txt` | `8a7261b` | [Apache-2.0](licences/moov-io.txt) |  |
| `bai2/records-on-one-line.bai` | moov-io/bai2 `test/testdata/sample3.txt` | `8a7261b` | [Apache-2.0](licences/moov-io.txt) |  |
| `bai2/goldman-sachs-example.bai` | moov-io/bai2 `test/testdata/sample4-continuations-newline-delimited.txt` | `8a7261b` | [Apache-2.0](licences/moov-io.txt) |  |
| `cfonb120/two-banks.cfonb` | pennylane-hq/cfonb `spec/files/example.txt` | `de2e631` | [MIT](licences/pennylane-cfonb.txt) |  |
| `cfonb120/no-new-balance.cfonb` | pennylane-hq/cfonb `spec/files/new_statement_without_previous_ended.txt` | `de2e631` | [MIT](licences/pennylane-cfonb.txt) |  |
| `cnab240/banco-do-brasil.ret` | kivanio/brcobranca `spec/arquivos/CNAB240.RET` | `9e28ee2` | [MIT text](licences/brcobranca.txt) |  |
| `cnab240/caixa.ret` | eduardokum/laravel-boleto `tests/Retorno/files/cnab240/caixa.ret` | `50024ae` | [MIT](licences/laravel-boleto.txt) |  |
| `cnab240/santander.ret` | kivanio/brcobranca `spec/arquivos/CNAB240SANTANDER.RET` | `9e28ee2` | [MIT text](licences/brcobranca.txt) | names and numbers masked |
| `cnab240/btg-wrong-trailer.ret` | eduardokum/laravel-boleto `tests/Retorno/files/cnab240/btg.ret` | `50024ae` | [MIT](licences/laravel-boleto.txt) |  |
| `cnab240/no-details.ret` | eduardokum/laravel-boleto `tests/Retorno/files/cnab240/retorno_sem_detalhe.ret` | `50024ae` | [MIT](licences/laravel-boleto.txt) |  |
| `nacha/web-debit.ach` | moov-io/ach `test/testdata/web-debit.ach` | `819db47` | [Apache-2.0](licences/moov-io.txt) |  |
| `nacha/web-return.ach` | moov-io/ach `test/testdata/return-WEB.ach` | `819db47` | [Apache-2.0](licences/moov-io.txt) |  |
| `nacha/ctx-debit.ach` | moov-io/ach `test/ach-ctx-read/ctx-debit.ach` | `819db47` | [Apache-2.0](licences/moov-io.txt) |  |
| `nacha/telephone-reversal.ach` | moov-io/ach `test/testdata/NACHA_SAMPLE_TEL_REVERSAL.ach` | `819db47` | [Apache-2.0](licences/moov-io.txt) |  |
| `nacha/no-line-breaks.ach` | moov-io/ach `test/testdata/ppd-debit-fixedLength.ach` | `819db47` | [Apache-2.0](licences/moov-io.txt) |  |
| `nacha/notification-of-change.ach` | moov-io/ach `test/testdata/cor-example.ach` | `819db47` | [Apache-2.0](licences/moov-io.txt) |  |
| `nacha/international.ach` | moov-io/ach `test/ach-iat-read/iat-credit.ach` | `819db47` | [Apache-2.0](licences/moov-io.txt) |  |
| `nacha/no-file-control.ach` | moov-io/ach `test/testdata/return-no-file-header-control.ach` | `819db47` | [Apache-2.0](licences/moov-io.txt) |  |
| `aba/cba-sweep.aba` | flash-oss/aba-parser `test/ABA-files/aba_second.file` | `c793301` | MIT (says package.json) |  |
| `aba/commonwealth-bank.aba` | mjec/aba `sample-with-comments.aba` | `6d25cc0` | [CC BY 3.0 AU, Michael Cordover](licences/mjec-aba.md) | comments behind the file removed |
| `csv/bank-of-ireland.csv` | bank2ynab/bank2ynab `test/test-data/test_BOI_TransactionExport.csv` | `9f3b3e8` | [MIT](licences/bank2ynab.txt) |  |
| `csv/commerzbank.csv` | bank2ynab/bank2ynab `test/test-data/Umsaetze_KtoNr538917600_EUR_02-03-2018_1503.CSV` | `9f3b3e8` | [MIT](licences/bank2ynab.txt) | names and numbers masked |
| `csv/kbc.csv` | bank2ynab/bank2ynab `test/test-data/export_BE11123456789012_20180304_1422.csv` | `9f3b3e8` | [MIT](licences/bank2ynab.txt) |  |
| `csv/kbc-mastercard.csv` | bank2ynab/bank2ynab `test/test-data/export_KBC-Mastercard Business Essential_20200204_1604.csv` | `9f3b3e8` | [MIT](licences/bank2ynab.txt) |  |
| `csv/monzo.csv` | bank2ynab/bank2ynab `test/test-data/MonzoDataExport_February2018_2018-02-26_174335.csv` | `9f3b3e8` | [MIT](licences/bank2ynab.txt) |  |
| `csv/n26.csv` | bank2ynab/bank2ynab `test/test-data/20171001-20171106.csv` | `9f3b3e8` | [MIT](licences/bank2ynab.txt) |  |
| `csv/pko-poland.csv` | bank2ynab/bank2ynab `test/test-data/Lista_operacji_20240920_012205.csv` | `9f3b3e8` | [MIT](licences/bank2ynab.txt) |  |
| `csv/ambiguous-date.csv` | bank2ynab/bank2ynab `test/test-data/20180226_12345678.csv` | `9f3b3e8` | [MIT](licences/bank2ynab.txt) |  |
| `pdf/made-up-us-bank.pdf` | AyonPal/bank-statement-pdf-parser `samples/pdfs/astra-premier-checking-jan-2026.pdf` | `c781b5f` | [MIT](licences/bank-statement-pdf-parser.txt) |  |
| `pdf/made-up-indian-bank.pdf` | AyonPal/bank-statement-pdf-parser `samples/pdfs/meridian-salary-account-feb-2026.pdf` | `c781b5f` | [MIT](licences/bank-statement-pdf-parser.txt) |  |
| `pdf/made-up-uk-bank.pdf` | AyonPal/bank-statement-pdf-parser `samples/pdfs/northstar-business-current-mar-2026.pdf` | `c781b5f` | [MIT](licences/bank-statement-pdf-parser.txt) |  |
