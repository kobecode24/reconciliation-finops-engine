# Two real sides: a bank statement and the books for it

**Level 1.** Nothing here is made up or derived. A bank wrote one side, an organization wrote the other one, and the electoral
court of Brazil published both, from two separate systems.

| | |
|---|---|
| Source | Tribunal Superior Eleitoral (TSE), Portal de Dados Abertos: [Prestação de Contas Partidárias - 2025](https://dadosabertos.tse.jus.br/dataset/prestacao-de-contas-partidarias-2025) |
| Bank side | "Extrato bancário": the banks send the statements of all political parties to the court |
| Books | "Prestação de contas anual partidária": the parties declare their payments and receipts themselves |
| Licence | Creative Commons Attribution, named on the page of the 2024 data set. No version is named there. The page with the terms of use (www.tse.jus.br) answered "403", so we have not read it |
| Changed | A few accounts and months were chosen, and rows were left out (see below). Amounts, dates, names and references are as published. Dates and amounts have another form, and money out has a minus |
| Read on | 2026-12-25 |

This is about bookkeeping, not about politics. The accounts were chosen by a rule that knows nothing about whose they are, and have neutral names.

## The files

`tse/cases.json` lists six months of five accounts. All of it is in Git, so nothing has to be downloaded.

| Case | Month | Bank | Books | Proven by number | What is in it |
|---|---|---|---|---|---|
| Party account A | 2025-07 | 21 | 24 | 4 | one payment for two invoices, a company with another name on each side |
| Party account A | 2025-08 | 19 | 22 | 8 | the month after it |
| Party account B | 2025-02 | 19 | 17 | 6 | bills that were paid weeks later |
| Party account C | 2025-01 | 15 | 27 | 7 | an invoice paid through a payment service |
| Party account D | 2025-03 | 21 | 34 | 9 | a payment that is 10.00 smaller than the invoice, purchases that are not on this account |
| Party account E | 2025-04 | 14 | 19 | 5 | short names at the bank, a payment that is 5.30 smaller |

In each folder:

- `bank.csv` and `ledger.csv`: what our system gets.
- `answers.csv`: what it does not get. `partner` is the first eight digits of the registration number (CNPJ) of the other side: the company without its branch.
  `proof` is the same for rows that have the same document number **and** the same company on both sides. Names, amounts and dates are not used for it.

```bash
python3 samples/check.py samples/real-pairs/tse --at-once 1
python3 samples/check.py samples/real-pairs/tse --at-once 1 --hide-references
```

## Result

Measured on 2026-12-25, only with the rules, without the AI model:

| | With references | References hidden at the bank |
|---|---|---|
| Matches | 73 | 68 |
| Right company | 73 | 68 |
| Pairs proven by number: right / wrong / open | 39 / 0 / 0 | 34 / 0 / 5 |
| Open rows, bank | 35 of 109 | 40 of 109 |
| Open rows, books | 65 of 143 | 70 of 143 |

The cases are small, and they were chosen because they have something to show. So this is no measure of how good the matching is in general.
"Right company" does not prove the right payment if a company got the same amount twice.

**Why rows of the bank stay open**, for accounts B to E with references, 28 rows, each looked up:

| Rows | Reason |
|---|---|
| 12 | same company and same amount, but more than three days apart |
| 8 | same company, but another amount: interest, a discount, several taxes in one payment |
| 5 | same amount, but the books name another company: the office that a tax is for, or the shop behind a payment service |
| 3 | same company and amount within three days, but the names have nothing in common: "Cef Matriz" is "Caixa Econômica Federal" |

## What was left out

Of all rows of 2025, over all parties:

| | Bank | Books |
|---|---|---|
| Published | 694,902 | 720,742 |
| The other side is a person | 264,481 | 399,602 |
| The other side is not clearly an organization | 120,814 | 90,118 |
| Transfer within a party | 78,068 | 32,721 |
| Neither money in nor out, or zero | 1,344 | 8 |
| The document number has words in it, or may be the tax number of a person | 3 | 1,938 |
| **Left** | **230,192** | **196,355** |

In the six months of the cases 252 rows are left and 182 are gone. A row can therefore be open because we dropped its partner.

- **A registration number does not prove an organization.** Candidates have one, and sole traders have one under their own name. So the name has to
  show it too: [`organizations.py`](tse/organizations.py) has the rule and invented examples. A company whose name has only words that also occur in names of persons is dropped.
- The rule is not perfect. For the files in Git, somebody looked at each of the 83 names. Nobody did that for all the others, so they are not in Git.
- The texts of the bank are not used, because they can contain the name of a receiver. The same goes for the account numbers.

## How the cases were chosen

`tse/prepare.py` does it, and its rules only look at the data:

1. The books do not say which account paid, only the kind of money. So only accounts count that are the only one of their holder for one kind of money.
2. At least half of the rows of a month are left, with 10 or more on each side, 7 or more companies, at most 40% bank fees, and 3 or more proven pairs.
3. Months come first that have most of these: a company with another name on each side, one payment for several, a small difference. Then those with most proven pairs.
4. Account A is the best with two months in a row, the others are the best month of four other holders.

```bash
python3 samples/real-pairs/tse/prepare.py            # makes the files again, downloads 58 MB
python3 samples/real-pairs/tse/prepare.py --names    # out/names.csv, 3,588 pairs of names, not in Git
```

The court publishes new files every week. If they changed, the script says so, and it may choose other months.

## What one learns from it

- The bank writes its own number, the books often have the number of the invoice. Only some rows, mostly fees, have the same number on both sides.
- Of 108,838 payments in 2023 to a registration number that have no partner with the same number and amount, about half have the same amount within three days under **another**
  number. Taxes and bills are paid through a bank or a collecting office. Withheld tax, our first guess, can explain 5% at most.
- The same company has several names: "Aguas de Manaus" is "Manaus Ambiental", and "Client Co Servicos de Rede Nordeste" is "Oi Fibra".

## Looked at and not taken

| Source | Why not |
|---|---|
| Town of Černošice, Czech Republic | The town says that it pays every invoice from a public account. But robots.txt of the bank forbids the address the rows come from, and we found no licence for them |
| Village of Běloky, Czech Republic | Its whole account is public since May 2026. We found no list of invoices |
| Open Collective, Hack Club HCB | Payer and receiver are on the same platform, so it is one source and not two. Terms not read |
| Federal Election Commission, USA | Both sides are real, but no bank is involved and there is no common number. Used for the [cases of the AI](../../docs/ai-evaluation.md) |
