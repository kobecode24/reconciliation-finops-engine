# How it works

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/architecture-dark.svg">
  <img src="images/architecture-light.svg" alt="The parts of the system and what they send to each other">
</picture>

| Service | Port | Does |
|---|---|---|
| `api-gateway` | 8080 | the only way in: checks the token, limits requests, signs uploads, forwards the rest |
| `reconciliation-worker` | 8081 | imports files, matches, asks the model, keeps proposals and open items, makes the reports |
| `notification-service` | 8082 | sends events to the browser, by mail and to Slack |
| `audit-service` | 8083 | writes and checks the audit log |
| `data-synthesis-service` | 8000 | makes demo files whose right answer is known. Python, only for tests and demos |
| `dashboard` | 5173 | React |

In Kubernetes the worker runs as two parts from the same program: `reconciliation-api` answers people and reads events, `reconciliation-worker` only runs workflows, one
deployment per version ([why](adr/0013-pinned-workflow-versions.md)). There everything comes in through one address, and
[the rights are checked at the entry too](adr/0015-rights-checked-twice.md).

`common/` is code that the services share: tenants, tokens and dead-letter topics.

## From the file to the signed report

1. **Upload.** The browser asks the gateway for an address, sends the file straight to the object storage and confirms. The gateway puts a small message
   into Kafka. The file itself never passes through the services or Kafka.
2. **Import.** The worker finds the format from the content, checks that opening balance plus movements gives the closing balance, and stores all rows or none.
3. **Matching.** A run takes everything that is open on an account until the end of the period. Five passes, from strict to tolerant: same reference, same amount,
   similar amount and name, one payment for several invoices, other currency. If two candidates fit equally well, a person decides, unless it makes no difference which one is taken.
4. **Suggestions.** For what is left, code picks up to 8 candidates whose amount and date fit, and a local language model says which company it is, if any. If people have
   decided before who is behind a name, that is looked up instead, and short forms like "CEF" are recognized by code. The result is only a proposal.
5. **Open items.** What has no match gets a reason, a due date and an assignee, and is offered to the next run again.
6. **Second person.** Nobody can approve their own proposal or a match in a file they uploaded.
7. **Sign-off.** Freezes the run and stores its report.

Steps 2 to 7 are workflows in Temporal. They survive restarts and can wait for days.

## What makes it hard

**Two systems, one truth.** A change and its events are stored in one transaction (*outbox*). A relay sends them to Kafka inside a transaction that locks them. A crash
can make it send one twice but never lose one, and the worker and the audit log ignore what they already know.
Only a notification can come twice.

**Tenants.** The organization in the token decides what a user sees. PostgreSQL enforces it with row-level security: the services connect as `finops_app`, which owns no table, and every
connection is told its tenant. A forgotten `WHERE` shows nothing instead of somebody else's data. It protects against mistakes, not against somebody who has taken over a service
([known limits](security-tests.md#known-limits)). Messages and workflows carry the tenant with them.

**The audit log.** Every entry contains the hash of the one before it, and the database refuses changes. Once a day the newest hash goes to a locked bucket, which finds even a
log that was rewritten as a whole. Months older than 13 move to that bucket and stay for seven years.

**The model cannot be trusted.** It reads texts from strangers. So it can only choose among candidates that code gave it, its database user can only read, and a person decides.

**Seeing what happens.** The page *System* shows where the work is right now, and each reconciliation has a timeline. The browser asks one small read-only API for it, which asks the database, Temporal and
Prometheus. An organization sees only its own numbers. The totals are for the role `finops-operator`, who runs the platform, belongs to no organization and sees no payment; not even an admin has that
right. What nobody measured is shown as "not measured", never as zero.

**One trace.** A request keeps its trace through Kafka, Temporal and the outbox, up to the entry in the audit log.

## Where to look in the code

| Part | Where |
|---|---|
| Matching rules | `reconciliation-worker/.../matching/Matcher.java` |
| Questions to the model | `reconciliation-worker/.../ai/` |
| The page System and the timeline | `reconciliation-worker/.../system/` |
| The dashboard and its design | [`dashboard/`](../dashboard/README.md) |
| File formats | `reconciliation-worker/.../parser/` and `.../pdf/` |
| Workflows | `reconciliation-worker/.../workflow/` |
| Outbox | `reconciliation-worker/.../service/OutboxRelay.java` |
| Tables | `*/src/main/resources/db/changelog/changes/` |
| Which package may use which | `reconciliation-worker/.../ArchitectureTest.java` |
| What services expect from each other | [`contracts/`](../contracts/README.md) |
| Metrics, alerts, dashboards | `monitoring/` |

Why it is built like this, and what speaks against it: [decision records](adr/README.md).
