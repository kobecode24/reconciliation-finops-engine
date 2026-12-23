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

![P99 before and after](images/load-test.svg)

**The goal, a P99 below 500 ms with 500 users, is missed.** Nothing fails, but from about 300 users on the four cores are busy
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

`k6/throughput.py`: one bank statement and one list of the accounting system, each with the given number of rows, from the
upload to the finished reconciliation. 1% of the rows have no counterpart. Every run found exactly these.

| Transactions | Import | Matching | Together | Per second |
|---|---|---|---|---|
| 100,000, before the changes below | 26 s | 53 s | 79 s | 1,270 |
| 100,000 | 8 s | 19 s | 28 s | 3,629 |
| 200,000 | 9 s | 32 s | 41 s | 4,936 |
| 500,000 | 18 s | 87 s | 105 s | 4,744 |
| **1,000,000** | 39 s | 218 s | **4 min 17 s** | **3,889** |

The worker had 768 MB of heap in all runs. The matching itself is fast; the time goes into writing the results: a matched
pair means three new rows and two changed ones. What made it faster:

- The option that sends many rows in one statement was part of the database URL, and every environment replaces that URL.
  It is a setting of its own now.
- Six indexes that no query used are gone (migration 023). Every changed transaction had to update all of them.
- Changes go to the database as arrays, 10,000 rows per statement.
- New ids begin with the time (UUID version 7), so new rows go to the end of an index and not to random places in it.

## Repeat it

```bash
make up build services
python3 k6/prepare.py                      # 100 users with some reconciliations
VUS=300 k6 run k6/api-load.js
python3 k6/throughput.py 500000            # rows per side
```
