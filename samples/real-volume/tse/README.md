# Real bank statements from Brazil

1,844,397 real rows from the bank statements of political parties, 2019 to 2025. By law the banks send these statements to the electoral court,
and the court publishes them. **One real side here: the bank.** So these files test the import, and nothing is matched.
The other side, the books of the parties, is published separately.

```bash
python3 samples/real-volume/tse/prepare.py                                          # 260 MB to download, then half a minute
python3 samples/real-volume/slices.py --source samples/real-volume/tse/out --files 40 --rows 20000
python3 samples/real-volume/import.py samples/real-volume/tse/out
```

Only Python 3.11 is needed. The download goes to `samples/real-volume/.cache/tse/`, the files to `out/`; git ignores both.
`out/source.json` has the facts of the run for other scripts.

| | |
|---|---|
| Source | Tribunal Superior Eleitoral (TSE), [accounts of the parties](https://dadosabertos.tse.jus.br/dataset/prestacao-de-contas-partidarias-2024), file "Extrato bancário" of each year, downloaded on 2026-12-25 |
| Licence | Creative Commons Attribution. The publisher names no version. Read at the source on 2026-12-25 |
| Notice | Source: Tribunal Superior Eleitoral (TSE), dadosabertos.tse.jus.br, Creative Commons Attribution. Changed as written below |
| SHA-256 | in `prepare.py`. The court makes the files anew every week. If a sum is another one, the script says so and the numbers may change |
| `robots.txt` | forbids `/api/` of the portal. The script does not use it, only the files that the pages link to |

## What is left out

| Rows | |
|---|---|
| 5,938,090 | published, for all parties and seven years |
| 4,089,462 | dropped: the other side is not clearly an organization |
| 3,910 | dropped: `*` instead of debit or credit, mostly blocked deposits |
| 227 | dropped: the document number may be the tax number of a person |
| 94 | dropped: also in the file of an earlier year |
| **1,844,397** | kept |

A company number (CNPJ) does not prove an organization. Candidates have one for their campaign, and people who work for themselves have one under
their own name. In 2024 alone, 153,468 rows belong to campaigns. So the name has to say it too. The rule is in
[one place](../../real-pairs/tse/organizations.py) for all scripts. Companies may still carry the name of their owner.

These columns are not written: the party, the holder, all numbers of accounts, the text of the bank (it can name a person) and the tax numbers.
All parties and all years are in, so nobody had to choose one.

## What is changed

A debit gets a minus, `1.234,56` becomes `1234.56`, and `31/12/2024` becomes `2024-12-31`. `row` is the year of the file and the number of the row in it.

## How many files

92 files with 20,000 rows, or one run with up to 1,844,397 rows.

## Measured

On 2026-12-25, 4 cores and 16 GB, all services on one machine, worker with a heap of 768 MB, without the AI model:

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
| The document number is not unique | 711,914 |
| of them only zeros | at least 34,750 |
| Looks exactly like an earlier row, the same one up to 661 times | 70,959 |
| Money in | 120,955 |
| No document number | 2,784 |
| Date before 2019, back to 2014 | 213 |
| On a Saturday or Sunday | 64 |
| Amount of zero | 2 |
| `¿` in the name, where a letter was lost before the court published it (number of signs) | 292 |

Because more than half of the rows are with one bank, these files are not like the statement of a normal company. A document number
means something only within one account.
