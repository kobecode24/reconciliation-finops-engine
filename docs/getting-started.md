# Getting started

## Run it

You need Docker, Java 21, Maven, Node 22 and `make`. The first start takes a few minutes, because
MinIO is built from source (it publishes no images any more).

On a laptop with 16 GB, read the [workstation guide](developer-setup.md) first.

```bash
make up build services
```

```bash
make dashboard
```

Open <http://localhost:5173> and sign in. The password is the user name plus `123`, for example
`maker` / `maker123`.

| User | Organization | May |
|---|---|---|
| `maker`, `analyst` | Acme | upload, start reconciliations, propose matches, correct |
| `checker` | Acme | approve, reject, settle open items, sign off |
| `auditor` | Acme | read everything, including history and audit log |
| `admin` | Acme | all of it, and change the matching rules |
| `globex-maker`, `globex-checker` | Globex | the same in another organization, which sees nothing of Acme |

The quickest tour: sign in as `maker`, choose **Demo data**, then look at **Reconciliations**. Sign in
as `checker` in a private window to decide on the proposals and sign off.

| Address | What |
|---|---|
| <http://localhost:8080/swagger-ui.html> | API of all services |
| <http://localhost:8025> | mail that was sent (Mailpit) |
| <http://localhost:8088> | workflows (Temporal) |
| <http://localhost:8180> | users and organizations (Keycloak, `admin` / `admin`) |
| <http://localhost:9001> | files (MinIO) |

`scripts/services.sh stop` and `make down` stop everything. Logs of the services are in `logs/`.

**AI suggestions** need Ollama: `docker compose up -d ollama ollama-init` (the file asks for an NVIDIA
card; without one, install Ollama on your machine and run `ollama pull qwen3:4b`). Without a model
everything else works, and the items it would have looked at stay open.

**Monitoring:** `docker compose up -d prometheus grafana tempo loki otel-collector`.

## How it works

```
Browser ── 1. ask for an address ──► Gateway ── 3. "file is there" ──► Kafka ──► Worker
   └────── 2. the file itself ─────► MinIO  ◄──────── 4. reads it ────────────────┘
```

1. **Import.** The worker finds the format from the content, checks that opening balance plus
   movements gives the closing balance, and stores all rows or none.
2. **Matching.** A run takes everything that is open on an account until the end of the period.
   Five passes, from strict to tolerant: same reference, same amount, similar amount and name, one
   payment for several invoices, other currency. If two candidates fit equally well, a person decides.
3. **Open items.** What has no match gets a reason, a due date and an assignee, and is offered to the
   next run again.
4. **Second person.** Nobody can approve their own proposal or a match in a file they uploaded.
5. **Sign-off.** Freezes the run and stores its report.

| Part | Where |
|---|---|
| Matching rules | `reconciliation-worker/.../matching/Matcher.java` |
| File formats | `reconciliation-worker/.../parser/` |
| Workflows | `reconciliation-worker/.../workflow/` |
| Tables | `*/src/main/resources/db/changelog/changes/` |
| Tenants, tokens, dead-letter topics | `common/` |

**Tenants.** The organization in the token decides what a user sees. PostgreSQL enforces it with
row-level security: the services connect as `finops_app`, which owns no table, and every connection
is told its tenant. Kafka messages and workflows carry the tenant with them.

**Events.** A change and its events are stored in one transaction (outbox). The relay sends them
inside a transaction that locks them, so a crash cannot lose one; it can only send one twice, and
the audit log ignores the second.

**Audit log.** Every entry contains the hash of the one before it, and the database refuses changes.
Once a day the newest hash goes to a locked bucket, which finds even a log that was rewritten as a
whole. Months older than 13 move to that bucket and stay for seven years.

## File formats

| Format | Extensions | Balance check |
|---|---|---|
| SWIFT MT940 | `.sta` `.mt940` `.940` | yes |
| ISO 20022 camt.053, camt.052, camt.054 (all versions) | `.xml` `.camt053` … | camt.053 |
| BAI2 | `.bai` `.bai2` | yes |
| CFONB 120 | `.cfonb` `.afb` | yes |
| CNAB 240 | `.ret` `.rem` | yes |
| NACHA | `.ach` `.nacha` | the format has none |
| ABA | `.aba` `.cemtext` | the format has none |
| CSV, Excel | `.csv` `.xlsx` | if you enter the balances |

CSV and Excel need a header line with `date` and `amount` (or `debit` and `credit`). `reference`,
`currency`, `counterparty` and `description` are used if they are there. A column `source_type` with
`BANK` or `ERP` makes one file hold both sides. Dates like 03/04/2026 are refused, because they mean
March 4th in one country and April 3rd in another.

**SFTP pickup** is off by default; see `sftp:` in the worker's `application.yml` for the settings. The
key of the server must be in the `known_hosts` file.

## Test

```bash
make test
```

This runs the tests of all services; Testcontainers starts what they need. The browser tests need the
running system: `make e2e`.

## Coming from an older version

- Run `docker compose up postgres-roles` once. The services now use a database user of their own.
- Data from before belongs to the organization `acme` (`LEGACY_TENANT` changes that).
- Keycloak imports a realm only if there is none. Delete the realm `finops` in its admin console and
  restart it, to get the organizations.
- ZooKeeper is gone, and Kafka starts with an empty volume. Let the old version finish its work first.
