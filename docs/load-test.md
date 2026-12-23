# Load test

How many people can use it at the same time, and how many transactions per second does it process?
Everything ran on **one virtual machine with 4 CPU cores and 16 GB**: the four services, PostgreSQL, Kafka,
Temporal, Keycloak, MinIO, Redis **and the load generator**. A separate machine for k6, as planned, was not available,
so the limits below are lower than they would be otherwise.

## 500 users

`k6/api-load.js`: people look at the dashboard, at reconciliations and at open items, wait 1 to 5 seconds, and every
200th step upload a file, which is then imported and reconciled.

| | Users | Requests per second | Failed | Median | P99 |
|---|---|---|---|---|---|
| Saved run from before these changes | 500 | 79 | **99.6%** | - | 15 s |
| Before the changes below | 500 | 69 | 0% | 4.5 s | 11.2 s |
| After | 100 | 55 | 0% | 15 ms | 82 ms |
| After | 200 | 110 | 0% | 14 ms | 59 ms |
| After | 300 | 161 | 0% | 24 ms | **186 ms** |
| After | 500 | 252 | 0% | 143 ms | **1.7 s** |

**The goal, P99 below 500 ms, is reached with 300 users and missed with 500.** Nothing fails, but at 500 the four cores
are busy all the time. Page views need little (see below), so a second instance on another machine should help; that is not
measured.

The first minute after a start is several times slower, until Java has compiled the code. The numbers are from a warm system.

### What made the difference

CPU time per request in all processes together, in milliseconds:

| Page | Before | After | Why |
|---|---|---|---|
| Statistics | 34 | 4 | Counted all transactions on every call. Now one answer serves everybody for 10 seconds |
| Reconciliations | 20 | 10 | The signature of the token was checked on every request, in two services. Now once a minute |
| One reconciliation | 14 | 7 | same |
| Its matches | 18 | 8 | same |
| Open items | 22 | 13 | same, and a query that PostgreSQL planned anew each time |
| Upload, import and reconciliation | 326 | not changed | |

Also: the health check of Kafka started a Java process every 10 seconds, which alone kept a core busy. And the first version
of this test had every 33rd step upload a file. That would be 13,000 files an hour, so it is every 200th now; the first row
"before" still has the old mix.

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
docker compose up -d && make run
python3 k6/prepare.py                      # 100 users with some reconciliations
VUS=300 k6 run k6/api-load.js
python3 k6/throughput.py 500000            # rows per side
```
