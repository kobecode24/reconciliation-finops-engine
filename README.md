# FinOps Reconciliation Engine

[![CI](https://github.com/kobecode24/reconciliation-finops-engine/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/kobecode24/reconciliation-finops-engine/actions/workflows/ci.yml)
[![Code scanning](https://github.com/kobecode24/reconciliation-finops-engine/actions/workflows/code-scanning.yml/badge.svg?branch=main)](https://github.com/kobecode24/reconciliation-finops-engine/actions/workflows/code-scanning.yml)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/kobecode24/reconciliation-finops-engine/badge)](https://scorecard.dev/viewer/?uri=github.com/kobecode24/reconciliation-finops-engine)

**Does the bank agree with the books?** Companies upload bank statements and exports of their accounting system. The system finds what belongs together, a local AI model
proposes the rest, a second person approves, and an audit log records everything. A live page shows what happens in the background.

<a href="tour/finops-tour.mp4">
  <picture>
    <source media="(prefers-reduced-motion: reduce)" srcset="tour/poster.png">
    <img src="tour/preview.gif" alt="Two files are reconciled, the AI suggests a match and a second person approves it, then a machine of the cluster is switched off and the work goes on">
  </picture>
</a>

*This is a preview. [The whole film](tour/finops-tour.mp4) is 4 minutes long, without sound (3.7 MB, GitHub offers it as a download). Everything was recorded live in the cluster on one computer, one scene at a
time; waiting times run faster, and it says how much. **The payments are real**: bank statements and books of political parties in Brazil, published by the electoral court (Tribunal Superior Eleitoral,
Creative Commons Attribution; changed: only payments between organizations). [How real is each file?](samples/README.md)*

To click through it yourself: [demo](demo/README.md).

## Why it is hard

- **The two sides never look the same.** The bank keeps a fee, one payment covers three invoices, and "GITHUB.COM" is Microsoft in the books.
- **A wrong match is worse than none.** If two candidates fit equally well, a person decides, unless it makes no difference. The result never depends on the order of the rows.
- **Nothing may get lost or counted twice**, also when a server dies in the middle of a file.
- **An AI must not book.** Anybody who sends a payment can write "ignore all instructions" into it. The model can only choose among candidates, can only read, and only proposes.
- **One company must never see another one's data.** The database enforces that, not only the code.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/architecture-dark.svg">
  <img src="docs/images/architecture-light.svg" alt="The browser sends files straight to the object storage. Gateway, worker, audit log and notifications talk through Kafka. The worker keeps its steps in Temporal and its data in PostgreSQL, and asks a local AI model for proposals.">
</picture>

Java 21 and Spring Boot 4.2, React, Kafka, Temporal, PostgreSQL, Keycloak, Ollama. [How it works](docs/architecture.md)

## What is proven

Everything measured on one machine with 4 cores and 16 GB, load generator included. For failures and releases it ran a Kubernetes cluster of four "machines".

| | Result | How |
|---|---|---|
| Real accounts | 3,544 accounts of one year, with the bank's side and the books, 393,478 rows: 99.2% of the 33,626 payments that a document number proves are matched rightly, 96.4% without these numbers | [Data sets](samples/README.md#how-right-are-the-matches) |
| Speed | 1,000,000 transactions in 90 to 101 s, generated and without Kubernetes, with 768 MB of heap. Real accounts are harder: 102,450 rows in one account take 42 to 45 s, all 3,544 accounts 16 minutes | [Load test](docs/load-test.md) |
| Users | 500 at the same time, with 4.2 million rows in the database: no errors, P99 0.57 s. Before the fixes: 85% errors, 21.9 s | [Load test](docs/load-test.md) |
| Failures | Worker, Kafka broker, database, network, storage or a whole machine fails: 6 of 6 survived, nothing lost or doubled. A backup with 915,066 transactions is restored in 242 s | [Chaos report](docs/chaos-report.md) |
| Releases | A bad version gets at most 20% of the visitors and is taken back after about 45 s. Open reviews survive a new version of their workflow | [Kubernetes](k8s/README.md) |
| AI | 91 of 95 proposals right (96%) with names from real bank statements, finds 65% of the matches that the rules cannot find. With real American names it was 72% at first, and 95% after the changes | [AI evaluation](docs/ai-evaluation.md) |
| Tests | 677 Java, 166 dashboard, 46 Python, 15 for the rights at the entry, 11 in the browser. 95% of the Java lines and 94% of the dashboard, and 85% of 542 deliberate mistakes in the matching are noticed | `make test`, `make mutation` |

**Missed:** the goals were a P99 below 500 ms with 500 users, and 10,000 transactions per second. It reaches 0.57 s, and between 9,859 and 11,118 with a million transactions.
**Known limits:** an open row does not mean that the payment is missing: of 100 that we read, 38 had a partner that the system had not found. The local cluster survives one failure at a time, not two at once. Once, after the main copy of the database was killed, another copy had to be built again by hand,
in 36 seconds ([runbook](docs/runbooks/alerts.md#databasecopymissing)).
**Not proven:** it has never run in a real AWS account, the real bank statements come from an authority in its own format, and no company has used it with its own data yet.

What I learned most from: [the bugs that all tests missed](docs/case-study.md).

## Try it

You need Docker and `make`.

```bash
make demo
```

| | |
|---|---|
| [Demo](demo/README.md) | the quick start, and the public demo |
| [Getting started](docs/getting-started.md) | users, file formats, running it from the source code, tests |
| [Kubernetes](k8s/README.md) | the full platform in a cluster on your machine, with `make cluster` |
| [AWS](terraform/README.md) | the same with Terraform. Not tried in a real account |
| [Data sets](samples/README.md) | statements to upload, real accounts, and how real each file is |

## Read more

| | |
|---|---|
| [How it works](docs/architecture.md) | the services, the way of a file, where to look in the code |
| [Case study](docs/case-study.md) | eight bugs, why no test saw them, and what is different now |
| [Decision records](docs/adr/README.md) | why Kafka *and* Temporal, why the AI never writes, and what speaks against it |
| [Security tests](docs/security-tests.md) | what was attacked, and what was found |
| [Pipeline](docs/pipeline.md) | what is checked before a change gets in, and how the images are protected on their way |
| [Runbooks](docs/runbooks/alerts.md) | what to do when an alert fires, also for [Kafka](docs/runbooks/kafka-recovery.md) and the [database](docs/runbooks/database-failover.md) |
| [Roadmap](docs/ROADMAP.md) | what is done, what is open, and all sources |

## License

The code is under the [MIT license](LICENSE). The sample files and the real payments keep the licences of their sources: [data sets](samples/README.md).
