# Real bank statements and books from Brazil

Political parties in Brazil have thousands of local organizations. By law their banks send the statements to the electoral court, and
they declare their books there themselves. The court publishes both. That gives two data sets:

| | Rows | Level |
|---|---|---|
| `cases.py`: one bank statement and one ledger for each organization and year | 2022: 298,799 + 272,275 in 4,260 cases. 2023: 195,075 + 198,403 in 3,544 cases | **1, both sides are real and come from different hands** |
| `prepare.py`: only the statements, 2019 to 2025, for tests of the import | 2,018,605 | one real side, nothing is matched |

```bash
python3 samples/real-volume/tse/cases.py                                  # 120 MB to download for two years, then a minute
python3 samples/check.py samples/real-volume/tse/out/2022 --cases 100     # reconcile the largest ones and check every match
python3 samples/real-volume/tse/prepare.py                                # 260 MB to download, then a minute
python3 samples/real-volume/slices.py --files 40 --rows 20000
python3 samples/real-volume/import.py samples/real-volume/tse/out
```

Only Python 3.11 is needed. The download goes to `samples/real-volume/.cache/tse/`, the files to `out/`; git ignores both.
`out/source.json` and `out/<year>/cases.json` have the facts of the run for other scripts.

| | |
|---|---|
| Source | Tribunal Superior Eleitoral (TSE), [accounts of the parties](https://dadosabertos.tse.jus.br/dataset/prestacao-de-contas-partidarias-2024), files "Extrato bancário" and "Prestação de contas anual partidária" of each year, downloaded on 2026-12-25 |
| Licence | Creative Commons Attribution. The publisher names no version. Read at the source on 2026-12-25 |
| Notice | Source: Tribunal Superior Eleitoral (TSE), dadosabertos.tse.jus.br, Creative Commons Attribution. Changed as written below |
| SHA-256 | in `prepare.py` and `../../real-pairs/tse/source.py`. The court makes the files anew every week. If a sum is another one, the script says so and the numbers may change |
| `robots.txt` | forbids `/api/` of the portal. The script does not use it, only the files that the pages link to |

## The cases with two sides

`out/<year>/<number>/` has `bank.csv`, `ledger.csv` and `answers.csv`, the largest organization is 0001. The system sees only the first two. The reader and the rules are in
[real-pairs/tse](../../real-pairs/tse), one for all scripts. 2022 is for
improving the matching, 2023 for measuring the result.

- **Amount and document.** The books have three amounts, we take what was paid (`VR_PAGAMENTO`), and one document number. Some write the invoice there,
  others the number that the bank shows.
- **Same company**: the first 8 digits of the CNPJ are the same. The other digits are the branch. In 2022, 47,976 fees have the same day and amount on both sides, but
  another branch of the same bank.
- **Proof**: the same company and the same document number, at least 4 digits long without the zeros in front. Amount and date are never used for it.
  2022 has 56,085 proofs, 2023 has 33,626. 55,047 of those in 2022 are one row on each side, and 97% of them have the same amount to the cent. Why the
  others differ was not examined. One number can also stand for several payments.
- **Not every row has a partner.** The books are often incomplete, and most rows with persons are gone, sometimes only on one side.

| 2022 | Rows | |
|---|---|---|
| Statement | 930,665 | published |
| | 467,537 | dropped: a person, or not clearly an organization |
| | 86,758 | dropped: transfer within a party |
| | 60,427 | dropped: amount of zero |
| | 1,754 | dropped: neither debit nor credit, or a document number that may name a person |
| Books | 969,600 | published, money out and in |
| | 85,005 | dropped: no payment, or received but not as money |
| | 573,579 | dropped: a person, or not clearly an organization |
| | 32,379 | dropped: transfer within a party |
| | 1,970 | dropped: amount of zero, or a document that may name a person |
| Both | 19,782 | dropped: the organization has only one side |

The bank names nobody for 36,150 of its own bookings in 2022. They have no name in `bank.csv` and no partner in `answers.csv`: nothing is known there, which does
not mean that a match is wrong.

**Bank fees** are most of the rows. Counted before any row is dropped: in 2022 the statements have 196,062 debits with a bank on the other side, 186,361 of them of organizations with books:

| How the books show them | Rows on the statement |
|---|---|
| One by one, same day and same amount | 97,590 |
| One sum for all fees of an account and day, for 2 to 9 of them mostly | 36,491 |
| Neither, for example another day, another sum or not at all | 52,280 |

## The statements only: what is left out

| Rows | |
|---|---|
| 5,938,090 | published, for all parties and seven years |
| 3,254,320 | dropped: the other side is a person, or not clearly an organization |
| 588,385 | dropped: transfer within a party |
| 60,472 | dropped: amount of zero |
| 14,976 | dropped: `*` instead of debit or credit, mostly blocked deposits |
| 1,089 | dropped: the document number may name a person |
| 243 | dropped: also in the file of an earlier year |
| **2,018,605** | kept |

A company number (CNPJ) does not prove an organization. Candidates have one for their campaign, and people who work for themselves have one under
their own name. In 2024 alone, 153,468 rows belong to campaigns. So the name has to say it too. The rule is in
[one place](../../real-pairs/tse/organizations.py) for all scripts. Companies may still carry the name of their owner.

These columns are not written: the party, the holder, all numbers of accounts, the text of the bank (it can name a person) and the tax numbers.
All parties and all years are in, so nobody had to choose one.

## What is changed

A debit gets a minus, `1.234,56` becomes `1234.56`, and `31/12/2024` becomes `2024-12-31`. `row` is the year of the file and the number of the row in it.

## How many files

100 files with 20,000 rows, or one import with up to 2,018,605 rows.

## Measured

With the files from before the last change of the rule about names, which had 1,844,397 rows. On 2026-12-25, 4 cores and 16 GB, all services on one machine, worker with a heap of 768 MB, without the AI model:

| Files | Rows | Upload | Import | Memory of the worker |
|---|---|---|---|---|
| 3 | 1,844,397 (132 MB) | 1.0 s | 41.8 s | 895 MB |
| 40 | 800,000 (56 MB) | 4.1 s | 15.0 s | 1,247 MB |

Each was run once. In the database, the number of rows and their sum (7,675,965,833.50 and 666,170,942.68) are the same as in the files, and
every `row` is there once in each import. The reader refused nothing.

What real rows of a bank look like:

| | Rows |
|---|---|
| The other side is one and the same bank, mostly fees | 1,082,244 |
| The bank names nobody, its own bookings | 374,326 |
| The document number is not unique | 848,698 |
| of them only zeros | 92,892 |
| Looks exactly like an earlier row, the same one up to 1,299 times | 207,289 |
| Money in | 98,983 |
| No document number | 41,609 |
| Date before 2019, back to 2014 | 210 |
| On a Saturday or Sunday | 64 |
| `¿` in the name, where a letter was lost before the court published it | 204 |

Because more than half of the rows are with one bank, these files are not like the statement of a normal company. A document number
means something only within one account.
