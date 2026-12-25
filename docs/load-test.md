# Load test

How many people can use it at the same time, and how many transactions per second does it process?
Everything ran on **one virtual machine with 4 CPU cores and 16 GB**: the four services, PostgreSQL, Kafka,
Temporal, Keycloak, MinIO, Redis **and the load generator**. A separate machine for k6, as planned, was not available,
so the limits below are lower than they would be otherwise.

## 500 users

`k6/api-load.js`: people look at the dashboard, at reconciliations and at open items, wait 1 to 5 seconds, and every
200th step upload a file, which is then imported and reconciled.

"Before" is the version before this work, measured on the same day, on the same machine and with the same script.
Both had to work with a database of 3.3 million transactions.

| Version | Users | Requests per second | Failed | Median | P99 |
|---|---|---|---|---|---|
| Before | 300 | 30 | **84%** | 5.4 s | 16.7 s |
| After | 300 | 160 | 0% | 67 ms | **0.63 s** |
| Before | 500 | 36 | **85%** | 10.5 s | 21.9 s |
| After | 500 | 248 | 0% | 203 ms | **1.4 s** |
| After | 100 | 53 | 0% | 12 ms | **0.06 s** |

**Repeated on 2026-12-25** on another machine of the same size, with all later changes, with uploads of [real accounts](../samples/README.md) and 4.2 million rows in the database, half of them real:

| Users | Requests per second | Failed | Median | P99 |
|---|---|---|---|---|
| 500 | 274 | 0% | 55 ms | **0.57 s** |
| 300 | 177 | 0% | 6 ms | **0.03 s** |
| 100 | 56 | 0% | 7 ms | **0.02 s** |

![P99 before and after](images/load-test.svg)

**The goal, a P99 below 500 ms with 500 users, is missed**, in the second measurement only by a little. Nothing fails, but above about 300 users the four cores are busy
all the time, a good part of it with the load generator itself. No query of the page views takes longer than 25 ms, so
a second instance on another machine should help. That is not measured.

The first minute after a start is several times slower, until Java has compiled the code. The numbers are from a warm system.

### What made the difference

My first measurement after the changes looked much better: a P99 of 0.19 s with 300 users. But the database was nearly empty.
With 3.3 million transactions in it, the same version needed 6.5 s. These were the reasons:

| Page | Before | After | Why |
|---|---|---|---|
| Statistics on the start page | 1.3 s | 5 ms | Counted the transactions of all organizations on every call. Now there is an index per organization, and one answer serves everybody for 10 seconds |
| A run with a million transactions | 9.5 s | 45 ms | Added up all its matches and searched its files through all its transactions. Now both are kept (migration 024) |
| The list of reconciliations | 7.8 s | 80 ms | same |
| The rows of a file with 500,000 | 0.6 s | 0.1 s | Counted them, although the number is known |

And for every request:

- Two services checked the signature of the same token each time, which took a quarter of the CPU. Now once a minute.
- The query for open items was planned anew by PostgreSQL on every call. Now it contains only the filters in use.
- The health check of Kafka started a Java process every 10 seconds, which alone kept a core busy.

## Throughput

`k6/throughput.py --generated`: one bank statement and one list of the accounting system, from the upload to the finished reconciliation. **These rows are generated** (level 3), because no real
account that we found has a million of them. 1% have no counterpart. Every run found exactly these.

| Transactions | Import | Matching | Together | Per second |
|---|---|---|---|---|
| 100,000, before the changes below | 26 s | 53 s | 79 s | 1,270 |
| 100,000 | 6 s | 16 s | 22 s | 4,569 |
| 200,000 | 12 s | 29 s | 42 s | 4,817 |
| 500,000 | 19 s | 64 s | 83 s | **5,998** |
| **1,000,000** | 40 s | 161 s | **3 min 21 s** | **4,969** |

The table is from 2026-12-23. **Repeated on 2026-12-25**, on another machine of the same size and with all later changes: 1,000,000 transactions in **1 min 53 s** (import 26 s, matching 88 s), 8,826 per second.
Four runs with 500,000 gave 8,111 to 10,812 per second. How much of the difference comes from the machine and how much from the changes was not examined.

**With the improved matching, also on 2026-12-25:** 90 s (11,118 per second) with a nearly empty database, and 101 s (9,859) with 3.2 million transactions in it.

**The goal of 10,000 per second** was missed at first. Now it is reached with a nearly empty database and just missed with a full one. The worker had a heap of 768 MB in all runs. The matching itself is fast; the time
goes into writing the results: a matched pair means three new rows and two changed ones. What made it faster:

- The option that sends many rows in one statement was part of the database URL, and every environment replaces that URL.
  It is a setting of its own now.
- Six indexes that no query used are gone (migration 023). Every changed transaction had to update all of them.
- Changes go to the database as arrays, 5,000 matches per statement.
- New ids begin with the time (UUID version 7), so new rows go to the end of an index and not to random places in it.

### Memory

The first run with a million rows succeeded, the second one ran out of memory: all matches went to the database as one package.
Now they are saved in portions. And because one large run must not stop the worker for everybody:

- All runs of a worker together may only use half of its heap; the others wait.
- A larger run gets the memory for itself.
- A run that can never fit is refused with a message.

How many fit depends on the length of their texts, which are counted: 550 bytes for each transaction plus its texts, one byte for each Latin letter and two for others,
for example Greek or Chinese. With 768 MB that is about 1.3 million transactions with 60 Latin letters each.

### Real accounts

Bank statements and books of [real accounts](../samples/README.md#how-right-are-the-matches), both sides real (level 1), measured on 2026-12-25 with 4 cores.

| | Rows | Time |
|---|---|---|
| All 3,544 accounts of 2023, each reconciled by itself, 8 at a time, from the upload to the result | 393,478 | 16 min 6 s |
| The 19 largest accounts of 2022 in one run (`k6/throughput.py`) | 102,450 | 42 and 45 s |
| Only the import of bank statements, 3 files | 2,018,605 | 54 s |
| Only the import, in the cluster, 40 files, 2 to 6 workers | 800,000 | 5 min 3 s |

**Many small accounts cost more than one large one.** Each reconciliation is about 0.27 seconds of work for the whole system, however few rows it has: two files, two imports, a run, an audit log.

**Real accounts are harder than generated ones.** The largest one of 2022 has 16,816 rows, most of them fees of one bank. The matching alone took 9.5 s for it and takes 1.5 s now, with more
matches: names are compared once, and currencies only if there are several. Every open name of the bank is compared with every open name of the books, and that is the limit: the 20 largest accounts
together, with 105,162 rows, take 29 s, and all 571,074 rows of 2022 in **one** run were not done after 7 minutes. No real account of 2022 comes near that.

**The search for earlier decisions** about a name read every payment of the tenant, and right after a very large reconciliation it once took longer than the minute that the worker waits for the
database. Now it uses an index: 3 ms for a name with 20 payments and 37 ms for one with 6,990, among 521,008 transactions. Before, it took 2.6 s.

**In the cluster on one computer** everything takes longer, because three copies of the database and all the rest want to compute at the same time. The process of the database got only 12 to 20% of
one processor core while matches were stored. It asks for more now.

## Repeat it

```bash
make up build services
python3 k6/prepare.py                      # 100 users with some reconciliations
VUS=300 k6 run k6/api-load.js
python3 samples/real-volume/tse/cases.py   # real accounts, 120 MB to download
python3 k6/throughput.py                   # 100,000 real rows
python3 k6/throughput.py --generated 1000000
```
