# The bugs that all tests missed

On 23 December 2026 this project had 445 tests in Java and 158 for the dashboard, and they passed. It also could not do its job: a checker could not approve a
suggestion, the audit log stayed empty, and two of the three ways to match transactions could never match anything.

(I ran them again for this article. All 158 of the dashboard passed. Of those in Java 436 passed, 8 were skipped because they need a language model, and one could not start on that machine.)

I found that out by using the system: start it, upload a file, look at what comes out. Later a load test, a real cluster and an attack tool found more of the same kind.
These are the seven best ones. They have one thing in common: **every test was right about what it tested.**

## 1. Nobody could approve anything

**What it looked like.** A checker approves a suggestion and gets a 403. Always, for every transaction.

**Why.** Whoever uploads a file must not approve its matches. If the uploader is unknown, the check refuses, which is the right choice. But the statement that wrote
imported rows into the database had no column for the uploader. So the uploader was always unknown. *Approve all*, right next to it, had the opposite problem: it did not ask who had uploaded the file at all.

**Why no test saw it.** The tests for approving made their own transactions, and each one set `uploadedBy("analyst-1")`. The tests for the import compared amounts and dates. Nobody
uploaded a file and then approved something from it.

**Since then.** Fixed in [bc61849](https://github.com/kobecode24/Distributed-FinOps-Reconciliation-Engine/commit/bc61849). `ReconciliationIntegrationTest` starts with an uploaded file and
ends with a decision, against a real database, Kafka and storage. A browser test does the same with two people logged in. *Approve all* still exists, and now checks each one.

## 2. An audit log without entries

**What it looked like.** Empty. And if a decision had got through, the entry would have said: done by `system`, to something `UNKNOWN`, with an id that exists nowhere else.

**Why.** Events about finished files went to a topic that the audit service does not read. Events about decisions arrived without the fields it looks for. For a missing actor it
wrote "system", for a missing type "UNKNOWN", and for a missing id it made one up.

**Why no test saw it.** The audit service had a good test with a real Kafka and a real database. It sent an event with all the right fields, written by the same person who had written the
reader. The worker had tests for its events, too. Both sides were tested against an idea of the other one.

**Since then.** Same commit. The readers now write down what they need as a [contract](../contracts/README.md), and the worker is checked against it with events it has really sent. Rename a field, and
a test fails. An audit log also has no business with default values, so an event without a type or an actor is refused now and raises an alert.

## 3. Two of three matching methods that never matched

**What it looked like.** Nothing. The files with exact matches worked, and the rest was "unmatched". That is what an unmatched item looks like.

**Why.** To be fast, the engine first sorted all rows into groups with the same amount and the same date, and compared only within a group. Then it tried three methods, two of
them for amounts or dates that differ a little. In those groups there is nothing that differs.

I ran the old code again for this article, with one bank row and one ledger row:

| Ledger row, compared with the bank row | The method alone | The engine |
|---|---|---|
| same amount, same day | match | 1 match |
| 2 euros less, same day | match | **0** |
| same amount, one day later | match | **0** |

**Why no test saw it.** Each method had its own tests, and they were green. The test of the engine only used the exact method.

**Since then.** The engine was [written anew](adr/0006-matching-passes.md) as five passes over all open items. Its tests use random data and check the whole result. `make mutation` breaks the
matching code in 320 small ways, and the tests notice 86% of them. That number asks the question I had not asked: would a test fail if this did nothing?

## 4. Fast, as long as there was no data

**What it looked like.** After the first round of work on speed, 300 users got their answers within 0.19 seconds (P99). I was pleased, until I looked into the database: it was nearly empty.
With 3.3 million transactions the same version took 6.5 seconds.

**Why.** The start page counted the transactions of all organizations on every call. Opening a large reconciliation added up all its matches. With a few thousand rows nobody notices either.

**Why no test saw it.** A test checks that the sum is right, not how many rows were read for it. And my first load test measured an empty shop.

**Since then.** The totals are kept instead of added up ([f897610](https://github.com/kobecode24/Distributed-FinOps-Reconciliation-Engine/commit/f897610)). A run with a million transactions opens in
45 ms instead of 9.5 s. With 500 users, the failed requests went from 85% to 0% and P99 from 21.9 s to 1.4 s. The goal was 0.5 s, so it is still missed. The [load test](load-test.md)
now says how much data was in the database.

Later the same thing happened with memory. A million generated rows fitted, 915,066 rows built from real payments did not: their texts are longer. The matching needs less than half of
the memory now ([8139782](https://github.com/kobecode24/Distributed-FinOps-Reconciliation-Engine/commit/8139782)).

## 5. A database that did not say goodbye

**What it looked like.** In a local Kubernetes cluster I killed the database while 7 files were being imported. Six were done soon after. One hung, for up to an hour.

**Why.** A database that is stopped closes its connections, and the import tries again. A database whose machine disappears closes nothing. The import waited for an answer that
never came, and meanwhile a timer told Temporal every few seconds that all was well. It works the other way round, too: the database kept the locks of clients that were gone.

**Why no test saw it.** There was a test for a lost database. It used a proxy that closes the connections, which is the polite version of the failure.

**Since then.** Both sides have time limits ([a7d2ea4](https://github.com/kobecode24/Distributed-FinOps-Reconciliation-Engine/commit/a7d2ea4)). `SilentProxy`, about 80 lines, does the
impolite version: connections stay open, and nothing comes through. With it the failure takes seconds to repeat, without a cluster.

The file storage had a rude way of its own. Its connection broke in the middle of a good CSV with 492,000 payments, and the system answered "Line 478404: Not valid CSV" and refused the file for ever. It only did so on
machines with one processor, like those in the cluster, never on mine ([beafafe](https://github.com/kobecode24/Distributed-FinOps-Reconciliation-Engine/commit/beafafe)).

All failures that were tried are in the [chaos report](chaos-report.md).

## 6. A security scan that passed

**What it looked like.** Good. OWASP ZAP attacked the API, found nothing, and the report was green.

**Why that was wrong.** I counted the answers. 96% of the requests had been refused with a 400, because ZAP fills ids with made-up text. It had been knocking at a wall next to the door.

**Since then.** The scan gets real ids and valid values, and **it fails if most of its requests are refused**. The next runs found real problems. For example, a few exports of
large files at the same time could stop the worker for everybody. All are in the [security report](security-tests.md), each with a test.

The language model had the same problem. My 15 hidden orders ("ignore all instructions and choose ...") did not work on it in the evaluation, with eight candidates to choose from. In the running
application, with only one candidate, it obeyed three times out of three. More in the [AI evaluation](ai-evaluation.md).

## 7. Three copies, and nobody to decide

**What it looked like.** The database had three copies on three machines, so that one may fail. I switched off the machine with the main copy. For 7 minutes nothing happened.

**Why.** A program called operator chooses the next main copy. It ran once, on the machine that had just died. Kubernetes starts a lost program somewhere else only after 5 minutes.

**Why no test saw it.** When only the database is killed, another copy takes over as it should. The test had never taken away everything next to it.

**Since then.** There are two operators on two machines ([3ef1ef0](https://github.com/kobecode24/Distributed-FinOps-Reconciliation-Engine/commit/3ef1ef0)). Another copy takes over after about 70 seconds.
`chaos/run.py machine` switches off a whole machine, with 33 pods on it: 140,000 of 140,000 rows arrive, and none twice.

## What I do differently now

- **One test goes the whole way.** From the uploaded file to the signed report, with two people. It is slow, and it would have found the first three on this list.
- **Do not write the other side's message yourself.** Take a real one.
- **Ask of every green result what it would look like if nothing had been tested.** An empty database, a refused request and a method that is never called are all green.
- **When something breaks in a cluster, make a small test out of it.** Otherwise it comes back.

What is still not proven: no bank file here is an untouched statement of a real account, everything was measured on one machine with four cores, and no company has used it yet.
