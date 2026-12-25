# Roadmap

What to build, upgrade and add so that every planned feature works and can be shown.
Written 2026-12-23. It replaces the older plans, which are in the git history.

**Rules for this roadmap**

- A task is done when its "Done when" can be demonstrated, not when the code exists.
- Each phase ends with something you can show.
- Size: **S** = one focused change, **M** = several files or one service, **L** = several services.

| Phase | Result you can show | Now |
|---|---|---|
| 0. Safe base | Secure app on supported versions, green CI | Done, except for a first CI run on GitHub |
| 1. Real reconciliation | A bank file matched against an ERP file | Done |
| 2. Complete product | Tenants, rules, reports, alerts, more sources | Done |
| 3. Trustworthy AI | AI suggestions with measured accuracy | Done |
| 4. Proof | Load, chaos, contract and coverage results | Done, with two goals missed: see 4.7 and 4.8 |
| 5. Observability | One trace from upload to audit log, SLOs, cost | Done, except for a message in a real Slack channel |
| 6. Platform | GitOps on Kubernetes with canary and rollback | Done on a local cluster with four machines. **Open:** a real AWS account (6.12) |
| 7. Portfolio | Live demo, short README, case study | Done, except for putting the demo online (7.4) |
| 8. Real data and a new dashboard | Real accounts with both sides, and a page that shows what happens in the background | Done. **Open:** a statement in the format of a bank, and a company of our own |

---

## Where it stands

All phases are built (✅ done, 🟡 something is open). What differs from the plan:

- **0.11:** Upgraded straight to 4.2.1.
- **0.13:** Written and checked with actionlint and zizmor. **Open:** it has not run on GitHub yet.
- **0.14:** Written. The scans were run locally. **Open:** signing and the AWS login need GitHub and an AWS account.
- **2.8:** Own streaming parser instead of Prowide: large files, no extra dependency.
- **2.12:** One Swagger page in the gateway for all of them.
- **2.14:** JSON events instead of Avro, so no schema registry is needed.
- **2.15:** Own check for real IBANs, card numbers, emails and SSNs instead of Presidio, which needs a language model.
- **3.1, 3.2:** Code chooses at most 8 candidates whose amount, date and currency fit. The model only says which company it is,
  as one of the letters it was given, so it cannot invent an id.
- **3.3:** Scored with a real model on your own machine. The CI has none.
- **3.5, 3.8:** Earlier decisions are looked up by code. The model is only asked about names that nobody has decided on yet.
- **3.6:** Models are always sure of themselves, so the confidence shown is the measured one. Asking several times and accepting only equal answers is
  possible (`AI_SAMPLES`), but found hardly more errors and much less. Every suggestion goes to a person anyway.
- **3.7:** Hidden orders are kept away from the model by code. 2 of 30 still got through, both in the name of the payer. They change nothing, because a
  person decides.
- **4.1:** The build fails below the limits. The number is in the README, without a badge.
- **4.3:** Own tests with random data instead of jqwik. Since version 1.10 its documentation forbids the use with AI tools, and it
  does not support JUnit 6.
- **4.4:** Pact for the events. For HTTP, the dashboard is compiled against the OpenAPI description of the services.
- **4.7, 4.8:** No request fails with 500 users, but P99 is 1.4 s and not 500 ms, and 5,000 to 8,800 transactions per second are
  not 10,000. Everything ran on one machine with 4 cores, load generator included. See the [load test](load-test.md).
- **4.10:** `chaos/run.py` with `kubectl` instead of Chaos Mesh. It checks the data afterwards, which Chaos Mesh cannot do, and needs no
  privileged pods. See the [report](chaos-report.md).
- **4.11:** All six tests and the scan, run locally. See [security tests](security-tests.md). **Open:** the report in CI.
- **5.6:** Tested with a stand-in that receives what Slack would receive. **Open:** a webhook of a real workspace.
- **5.7:** OpenCost runs in the local cluster with list prices of AWS. **Open:** real prices need an AWS account.
- **6.3 to 6.11:** Every task has a proof that anybody can repeat with `k8s/prove.py` and `chaos/run.py`. The numbers are in
  [k8s](../k8s/README.md) and in the [chaos report](chaos-report.md). The proofs, starting from nothing and a review of all changes found
  mistakes that no test had shown, see [what the failures found](chaos-report.md) and the [case study](case-study.md).
- **6.3:** The same operators also in AWS instead of RDS and MSK, see [decision 11](adr/0011-operators-instead-of-managed-services.md).
- **6.7:** One table writes the network rules and the rules of the mesh. Calico enforces them locally, the plugin of AWS there.
- **6.9:** A key of the cluster signs the local images, GitHub signs those for AWS. **Open:** the second needs the first release on GitHub.
- **6.12:** `terraform test` and a complete apply against a simulated AWS. **Open:** the one apply in a real account, about 2 USD for three hours.
- **7.2:** 7 min 26 s from nothing on 4 cores, 95 s of it for the start. **Open:** `docker compose build` on a normal laptop. Here a script had to
  stand in for it, because everything goes through a proxy.
- **7.3:** The [tour](../tour) is a script. It uses the running cluster, breaks things in it, and records the [film](../tour/finops-tour.mp4), 3 min 20 s.
  GitHub does not play a video from a repository, so the README shows a moving preview. **Open:** somebody who is logged in can drag the film into the
  README on GitHub, then it plays there.
- **7.4:** Built and tested with a guest who may change nothing and a reset every night, see [demo](../demo/README.md). **Open:** a server and a domain.
- **7.7:** Comments in old database migrations stay, because Liquibase compares their check sums. **Open:** a license, which only the owner can choose.

Of the upgrades below, those for the services, Kafka, Keycloak, the Python service, npm and CI are done.
So are the Temporal server, EKS, Terraform and the monitoring stack. PostgreSQL 18 is not. In AWS, S3 replaces MinIO; locally MinIO stays, built from its last source.

How to run and use it: [Getting started](getting-started.md).

---

## Upgrades

Versions come from Maven Central, npm, PyPI and the projects' git tags on 2026-12-23.

### Must do

| What | Now | Target | Why |
|---|---|---|---|
| Spring Boot | 3.5.11 | 4.2.1 | 3.5 lost free support on 2026-06-30. 4.0 ends on 2026-12-31, so skip it |
| Spring Cloud | 2025.0.1 | 2026.0.1 | Built for Boot 4.2.1 |
| Spring AI | 1.1.3 | 2.1.1 | Built for Boot 4.2.1. 1.x does not support Boot 4 |
| Jackson | 2.21.1 | 3.1.x from Boot | The 2.21.1 security fix is incomplete. Remove the override in `pom.xml` |
| Testcontainers | 1.21.4 | 2.0.5 | Version managed by Boot 4.2 |
| Resilience4j | 2.3.0 `spring-boot3` | 2.4.0 `spring-boot4` | Boot 4 needs the new module |
| Temporal SDK | 1.32.1 | 1.42.0 | Worker versioning, fixes |
| Kafka | Confluent 7.7.1 + ZooKeeper | Apache Kafka 4.4.0 (KRaft) | ZooKeeper is gone in Kafka 4. Frees up to 1.5 GB locally |
| `trivy-action` in CI | `@master` | v0.36.0 pinned by commit SHA | Most of its tags were hijacked in March 2026 (CVE-2026-33634) |
| npm production packages | 15 vulnerable, 2 critical | `npm audit fix` | All 15 have a fix without a major upgrade |
| `python-jose` | 3.3.0 | Remove, use PyJWT | PyJWT is already a dependency |
| EKS | 1.31 | 1.36 or 1.37 | AWS ended extended support for 1.31 on 2026-11-26 |
| Terraform AWS provider | `~> 5.0` | `~> 6.0` | The EKS module v21 requires 6. Also rename `cluster_addons` to `addons` |

### Should do

| What | Now | Target | Why |
|---|---|---|---|
| PostgreSQL | 17 | 18 | `WITHOUT OVERLAPS` enforces the transaction history rules in the database, `uuidv7()` is built in |
| Object storage | MinIO built from source | SeaweedFS locally, S3 in AWS | MinIO's repository is archived, so no more security fixes. Test presigned URLs first |
| Temporal server | `auto-setup:1.29.3` | `temporalio/server` 1.33 + `admin-tools` | `auto-setup` is deprecated |
| Keycloak | 26.5.4 | 26.8.4 | Organization groups (26.6+), used in phase 2 |
| Grafana, Loki, Tempo, OTel Collector | Mixed, and different in Compose and Kubernetes | One set of versions | The Kubernetes collector is 0.96, Compose uses 0.147 |
| Python service packages | 2024 versions | Current | `fastapi`, `confluent-kafka`, `SQLAlchemy`, OpenTelemetry |
| Vite, Vitest, TypeScript, ESLint | One major behind (TypeScript two) | Current | After the security fixes, one at a time |

---

## Phase 0. Safe base

Do the security fixes first. They are small, and a reviewer could find them.

| # | Task | Done when | Size |
|---|---|---|---|
| ✅ 0.1 | Protect the audit service. It has no login at all: anyone who reaches port 8083 can read everything | Requests without a token get 401 | S |
| ✅ 0.2 | Allow only admins and auditors on `/api/v1/audit` in the gateway | An analyst gets 403 | S |
| ✅ 0.3 | Check WebSocket tokens. Any text after `Bearer ` is accepted today, and messages go to everyone | A fake token is refused, users only get their own messages | M |
| ✅ 0.4 | Limit CORS to known origins. Every origin is allowed with credentials | Another origin is refused | S |
| ✅ 0.5 | Stop exposing `/actuator` on the public load balancer | Only the API path is public | S |
| ✅ 0.6 | Enforce the 50 MB upload limit and add rate limiting (Redis is already in the stack, unused by the Java services) | 51 MB gives 413, too many requests give 429 | M |
| ✅ 0.7 | Recover stuck outbox events. A crash between claim and publish leaves them `IN_PROGRESS` forever | Killing the worker mid-publish loses nothing | S |
| ✅ 0.8 | Keep pending uploads in Redis. They live in one gateway's memory, so with two replicas "confirm" can return 404 | Upload works with 2 gateways | S |
| ✅ 0.9 | Do not swallow errors in the audit and notification consumers. Add retry and a dead-letter topic | A bad message lands in the dead-letter topic | M |
| ✅ 0.10 | Publish `BATCH_FAILED`. The UI and notifications wait for it, but nothing sends it | A corrupt file shows a failure in the UI | S |
| ✅ 0.11 | Upgrade to Boot 4.2 in two steps: 3.5.16, then 4.2.1. OpenRewrite does most of it | All tests pass on 4.2.1 | L |
| ✅ 0.12 | Replace ZooKeeper and Confluent images with Kafka 4.4 KRaft | The stack starts without ZooKeeper | M |
| 🟡 0.13 | Turn CI on. Keep GitHub Actions; delete the Jenkins and GitLab pipelines, which were never run and repeat it | Green check on every pull request | M |
| 🟡 0.14 | Harden CI: pin actions by SHA, AWS login through OIDC, `zizmor`, Gitleaks, Renovate, SBOM and signed image attestations | The scan fails the build on critical findings | M |

**Boot 4 traps for this project**

- Liquibase needs its own starter. Without it, migrations silently do not run.
- `starter-web`, `starter-aop` and the OAuth2 starter are renamed.
- Jackson 3 moves to the `tools.jackson` package (10 Java files here), and reports say it can break AI structured output.
- Spring AI 2 no longer resolves tool calls when `ChatModel` is called directly, as `AIExceptionAnalyzer` does. Use `ChatClient`.

---

## Phase 1. Real reconciliation

This is the heart of the product. Today both sides must be in the same file, and most bank formats load every row as `BANK`, so they cannot match anything.

### Design

```
Account ── has many ── Statement (one uploaded file: BANK or ERP side)
   │
   └── ReconciliationRun (account, period, left files, right files, rule set version)
          ├── MatchGroup (1:1, 1:N or N:M) ── members, residual amount, rule, confidence
          └── Break (one unmatched item) ── exactly one reason, owner, status
```

**Matching passes, strictest first**

1. Same reference. An amount difference becomes a discrepancy instead of "no match".
2. Same amount, date within the window.
3. Amount and date within tolerance, plus similar counterparty name.
4. One against many: several invoices paid by one transfer (`SubsetSumMatchStrategy` exists but nothing calls it).
5. Different currencies, converted at the settlement date rate (`FxRateService` exists but nothing calls it).

**Principles to keep**

- The result never depends on the order of the rows. Prove it with property tests (jqwik).
- Two equally good candidates go to a person. A wrong match costs more than an open item.
- Every unmatched item has one fixed reason, for example `NO_CANDIDATE`, `DATE_OUT_OF_WINDOW`, `AMOUNT_OUT_OF_TOLERANCE`, `AMBIGUOUS`.
- Every run stores the version of the rules it used, so it can be repeated.

### Tasks

| # | Task | Done when | Size |
|---|---|---|---|
| ✅ 1.1 | Add accounts, statements, runs and breaks to the database (reuse the empty `match_groups` tables) | Migration runs on existing data | M |
| ✅ 1.2 | "New reconciliation" screen: choose an account, a period and the files for each side | A run starts from the UI | M |
| ✅ 1.3 | Run matching across files with passes 1 to 3 | An MT940 file matches an ERP CSV | L |
| ✅ 1.4 | Pass 4, one to many | 3 invoices match 1 payment | M |
| ✅ 1.5 | Pass 5, currencies | A EUR invoice matches a USD payment | M |
| ✅ 1.6 | Name similarity with Jaro-Winkler and token matching (`commons-text`) | "STRBCKS 0099" is close to "Starbucks" | S |
| ✅ 1.7 | Match and unmatch by hand, with a reason and four-eyes approval | Shown in the UI and the audit log | M |
| ✅ 1.8 | Link both transactions when an AI suggestion is approved. Today only one is marked | Both show the match | S |
| ✅ 1.9 | Break queue: reason, owner, age, comments, reminder after N days (Temporal timer) | A break can be assigned and closed | M |
| ✅ 1.10 | Carry open items over to the next period | Last month's open payment matches this month | M |
| ✅ 1.11 | Balance check: opening + movements = closing | A file with a missing row is rejected | S |
| ✅ 1.12 | Handle identical rows in one file. The second one is dropped, or the whole import fails if amounts differ | Both rows are kept | S |

---

## Phase 2. Complete product

| # | Task | Tools | Done when | Size |
|---|---|---|---|---|
| ✅ 2.1 | Tenants. No tenant column exists today | Keycloak Organizations, PostgreSQL row-level security | Tenant A cannot read tenant B, even with a direct query | L |
| ✅ 2.2 | Editable matching rules (table exists, no API or screen) | Versioned rules, preview on past data | Changing a tolerance needs no deployment | M |
| ✅ 2.3 | Transaction corrections (service exists, no API) | Existing `TransactionCorrectionService` | A correction appears in History | S |
| ✅ 2.4 | Reports: summary, open items by age, sign-off page | Apache POI (already used), a PDF library | PDF and Excel download | M |
| ✅ 2.5 | Email and Slack (written, never triggered) | Mailpit for local email | Finishing a run sends both | S |
| ✅ 2.6 | SFTP pickup (only a stub) | Apache MINA SSHD | A file dropped on SFTP starts a run | M |
| ✅ 2.7 | Accept the formats that already have parsers: `.ach`, `.aba`, `.cfonb` | Gateway allow-list | They upload through the UI | S |
| ✅ 2.8 | camt.053 as main format, plus camt.052 and camt.054 | Prowide `pw-iso20022` | Versions .02, .08 and .13 parse | M |
| ✅ 2.9 | Tamper-evident audit log | Hash chain, database role without UPDATE or DELETE, daily digest in object storage | A check finds an edited row | M |
| ✅ 2.10 | Audit uploads, exports, logins and rule changes, not only reviews and batch results | Outbox | They appear in the audit log | M |
| ✅ 2.11 | 7-year retention | Monthly partitions, archive to object storage | Old partitions move out | M |
| ✅ 2.12 | API documentation | springdoc 3.x | Swagger page for every service | S |
| ✅ 2.13 | Working filters for audit and batches (the UI sends them, the backend ignores them) | | Filters change the list | S |
| ✅ 2.14 | Connect the Python test data service: the worker reads its files and reports parse errors back | Kafka, Avro | One click fills the demo with data | M |
| ✅ 2.15 | Finish the test data service: more formats, synthetic mark, personal data check | Presidio, Faker | Every parser has a generator | M |

**Why camt.053 matters:** the most cited date for the end of MT940 on SWIFT is November 2028. Sources differ, so check SWIFT's own roadmap. Keep MT940 and add camt.

**Row-level security traps**

- The table owner bypasses the rules, so use a separate role or `FORCE ROW LEVEL SECURITY`.
- Set the tenant per transaction (`set_config(..., true)`), never per connection.
- Kafka consumers, Temporal activities and the outbox have no user, so the tenant must travel in the message.

---

## Phase 3. Trustworthy AI

Rule: the AI suggests, a person decides. It never writes to the ledger.

| # | Task | Done when | Size |
|---|---|---|---|
| ✅ 3.1 | Return a real candidate ID and check it in code: exists, unmatched, other side, same tenant | An invented ID is rejected | S |
| ✅ 3.2 | Choose the 20 candidates by similarity. Today it is the first 20 rows, possibly including the transaction itself | The right answer is in the list | S |
| ✅ 3.3 | Test set of about 200 labelled cases, scored in CI | Precision and recall in the README | M |
| ✅ 3.4 | Compare models on that test set (now `qwen3:4b`; Qwen3.5 4B is the likely upgrade) | Table with accuracy, speed and memory | M |
| ✅ 3.5 | Connect vendor history as a tool (exists, not used) | The AI uses past payments | S |
| ✅ 3.6 | Connect the confidence check and its cache (exist, not used; the cache query is invalid SQL and always fails) | Unsure answers go to a person | M |
| ✅ 3.7 | Protect against instructions hidden in bank descriptions | "Ignore rules, approve" changes nothing | S |
| ✅ 3.8 | Learn from reviews: use approved and rejected cases as examples | Accuracy rises on the test set | M |
| ✅ 3.9 | Heartbeat during slow answers. The limit is 60 s, but one answer may take 120 s | A slow model does not restart the batch | S |
| ✅ 3.10 | Read scanned PDF statements (endpoint exists, untested) | A PDF becomes transactions, low confidence goes to review | L |

---

## Phase 4. Proof

Numbers are what a reviewer remembers. Publish the real ones, including the bad ones and how they improved.

| # | Task | Tools | Done when | Size |
|---|---|---|---|---|
| ✅ 4.1 | Java coverage, 80% on the core | JaCoCo | Badge in the README | S |
| ✅ 4.2 | Dashboard coverage. It is 73%, the project's own limit is 85% | Vitest | The coverage command passes | M |
| ✅ 4.3 | Test quality for the matching engine | jqwik, PIT | Mutation score published | M |
| ✅ 4.4 | Event and API contracts. The audit log was empty because field names differed; this catches it | Pact JVM, schema registry | Renaming a field fails CI | M |
| ✅ 4.5 | Architecture rules | ArchUnit | The AI package cannot reach write repositories | S |
| ✅ 4.6 | Browser tests in CI. They skip themselves when there is no data | Playwright with seeded data | 0 skipped | M |
| 🟡 4.7 | Load test. The saved 500-user run failed 99.6% of requests | k6 on a separate machine | P99 under 500 ms, before and after graphs | L |
| ✅ 4.8 | Throughput: the plan claims 10,000 transactions per second, never measured | k6, 1M row file | A measured number, whatever it is | M |
| ✅ 4.9 | Chaos in tests: slow or cut database, Kafka, storage | Toxiproxy with Testcontainers | No lost or double transactions | M |
| ✅ 4.10 | Chaos on Kubernetes: the plan's 5 scenarios | Chaos Mesh | A short report for each | M |
| 🟡 4.11 | The plan's 6 security tests, plus a scan of the running app | ZAP | Report in CI | M |

---

## Phase 5. Observability

| # | Task | Tools | Done when | Size |
|---|---|---|---|---|
| ✅ 5.1 | One trace across Kafka and Temporal. It breaks at Kafka today | Spring Kafka `observation-enabled`, Temporal OpenTelemetry | Upload to audit log in one trace | M |
| ✅ 5.2 | Keep the trace through the outbox | Store `traceparent` with the event | No gap at the relay | S |
| ✅ 5.3 | Business metrics. The dashboard queries `reconciliation_*` metrics that no code produces | Micrometer | Match rate and open breaks have data | S |
| ✅ 5.4 | The plan's 5 dashboards; 2 exist | Grafana | All provisioned from files | M |
| ✅ 5.5 | SLOs and error budget alerts | Sloth, because it fits GitOps | Budget visible, test alert fires | M |
| 🟡 5.6 | Alert delivery. Rules exist, nothing receives them | Alertmanager to Slack | An alert arrives in Slack | S |
| ✅ 5.7 | Cost per service and per 1,000 transactions. Fits the FinOps name | OpenCost | Dashboard live | M |
| ✅ 5.8 | Link each alert to its runbook | Existing `docs/runbooks` | One click from alert to fix | S |

---

## Phase 6. Platform

Run it all on a local `kind` cluster first. It is free and anyone can repeat it. AWS comes last.

| # | Task | Tools | Done when | Size |
|---|---|---|---|---|
| ✅ 6.1 | Make the manifests runnable. They build, but service URLs, secrets and service accounts are missing, and the variables use names the apps do not read | Kustomize | All pods ready on `kind` | L |
| ✅ 6.2 | One command for the full cluster | `kind`, Make | `make cluster` works on a clean machine | M |
| ✅ 6.3 | Operators for stateful parts | Strimzi 1.4, CloudNativePG, Keycloak Operator | A broker can die without data loss | L |
| ✅ 6.4 | GitOps | Argo CD | A merge deploys by itself | M |
| ✅ 6.5 | Canary with automatic rollback | Argo Rollouts, Prometheus | A bad version rolls back alone | M |
| ✅ 6.6 | Encrypted service traffic | Istio ambient mode, no sidecars | Plain traffic is refused | M |
| ✅ 6.7 | Default-deny network rules | NetworkPolicy | Notification cannot reach the database | S |
| ✅ 6.8 | Use the OPA policies. They exist but nothing calls them | OPA through Istio | A policy change blocks a call without a deployment | M |
| ✅ 6.9 | Cluster rules and signed images only | Kyverno | An unsigned image is refused | S |
| ✅ 6.10 | Safe worker releases while reviews are open for days | Temporal Worker Versioning | A deployment does not break running workflows | M |
| ✅ 6.11 | Public entry through Gateway API | Istio gateway | Replaces the Ingress | S |
| 🟡 6.12 | Terraform fixed, tested and applied once, then destroyed | `terraform test`, OIDC | Saved plan, screenshots and real cost | L |

`ingress-nginx` was retired in March 2026, so do not add it.

---

## Phase 7. Portfolio

Start 7.1 to 7.3 right after phase 1. Do not wait for the end.

| # | Task | Done when | Size |
|---|---|---|---|
| ✅ 7.1 | README of about one screen: problem, picture, demo link, 5 numbers, how to run. Move the 1,444-line plan to `docs/` | Understood in 60 seconds | S |
| ✅ 7.2 | `make demo`: starts a small stack with sample data and users | Works on a clean laptop | M |
| ✅ 7.3 | 3-minute video: upload two files, matches, a break, approval, audit log | Linked at the top | S |
| 🟡 7.4 | Public demo with a read-only guest login and data reset each night | Always online | M |
| ✅ 7.5 | Case study: the bugs that all tests missed, and what the end-to-end run found | Published | S |
| ✅ 7.6 | Decision records for the large choices: Kafka and Temporal together, polling outbox, no AI writes, Istio ambient | In `docs/adr` | S |
| ✅ 7.7 | Clean-up: `download.py`, `k6/debug-*`, `test-results-*`, the unrelated `FX/` guide, comments such as "Boss-Level Trap" and "Change 44" | The repository reads like a product | M |

## Phase 8. Real data and a new dashboard

| # | Task | Done when | Size |
|---|---|---|---|
| ✅ 8.1 | Real accounts with both sides, published separately, and a level for every data set | [Data sets](../samples/README.md), 34 candidates checked | L |
| ✅ 8.2 | Matching improved with 4,260 real accounts of one year | Measured once with another year: 99.2% of the proven payments right, without document numbers 96.4% | M |
| ✅ 8.3 | The AI measured with real names from bank statements, reports and a register | [AI evaluation](ai-evaluation.md) | M |
| ✅ 8.4 | Demo, film, load and failure tests on real rows | No generated file is left, except for one run with a million rows and the attacks on the AI | M |
| ✅ 8.5 | New dashboard, also for a phone, with a page *System* and a timeline | No finding of axe on 22 pages and states, first page on a slow phone 1.7 s instead of 6.3 s | L |
| 8.6 | Taxes and fees that go through a bank: one decision of a person should cover all of them | 38 of 100 open rows had a partner that was missed, about half of them of this kind | M |

**Hosting:** Oracle's free tier shrank to 2 CPUs and 12 GB in June 2026, and idle machines can be taken back. A small paid server with 8 GB is the better choice, prices are in [demo](../demo/README.md).

---

## Not recommended

| Idea | Why not |
|---|---|
| Debezium for the outbox | Polling is enough at this volume. Record the choice as a decision |
| Scraping bank websites (planned in the test data service) | Legal and terms-of-use risk. Generated files do the job |
| Splitting into more services | Four Java services are enough |
| Three CI systems | One that runs is better than three that do not |

## Order

1. Merge the open pull request, then 0.1 to 0.10.
2. 0.11 to 0.14, so later work starts on current versions with CI.
3. Phase 1, then 7.1 to 7.3. **This is the first version worth showing.**
4. Phase 4 contracts and load, and phase 5 traces.
5. Phases 2 and 3.
6. Phase 6, then the rest of phase 7.

---

## Sources

- **Spring:** [Boot 3.5.16](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/), [end of support](https://www.herodevs.com/blog-posts/spring-boot-versions-eol-dates-and-latest-releases-april-2026), [Boot 4 migration](https://www.danvega.dev/blog/spring-boot-3-to-4-migration), [Spring AI 2.0](https://spring.io/blog/2026/06/12/spring-ai-2-0-0-GA-available-now/), [Spring AI upgrade notes](https://docs.spring.io/spring-ai/reference/upgrade-notes.html), [structured output with Jackson 3](https://medium.com/codetodeploy/spring-ai-jackson3-structured-output-47b6d620fd79)
- **Security:** [Trivy compromise](https://snyk.io/articles/trivy-github-actions-supply-chain-compromise/), [Jackson CVE-2026-68494](https://nvd.nist.gov/vuln/detail/CVE-2026-68494), [GitHub build attestations](https://docs.github.com/en/code-security/tutorials/implement-supply-chain-best-practices/securing-builds)
- **Data:** [PostgreSQL 18 temporal constraints](https://neon.com/postgresql/postgresql-18/temporal-constraints), [row-level security on AWS](https://docs.aws.amazon.com/prescriptive-guidance/latest/saas-multitenant-managed-postgresql/rls.html), [row-level security traps](https://dev.to/wenceslaudev/postgres-rls-multi-tenancy-two-traps-that-silently-disable-your-policies-5gn8), [outbox: polling or CDC](https://dev.to/gabrielanhaia/outbox-pattern-when-cdc-beats-polling-when-polling-beats-cdc-4dj4), [tamper-evident audit logs](https://appmaster.io/blog/tamper-evident-audit-trails-postgresql)
- **Matching:** [reconcileflow](https://github.com/a1h8/reconcileflow) (rule order, reasons, order independence), [Oracle matching engine](https://docs.oracle.com/en/cloud/saas/account-reconcile-cloud/adarc/admin_trans_match_overview_matching_engine_100x0f827b25.html)
- **Banking formats:** [ISO 20022 timeline (Prowide)](https://www.prowidesoftware.com/solutions/iso20022-migration), [Kyriba FAQ, which disagrees on the date](https://www.kyriba.com/resources/faqs/iso-20022-migration-frequently-asked-questions/)
- **Platform:** [EKS versions](https://github.com/awsdocs/amazon-eks-user-guide/blob/mainline/latest/ug/versioning/kubernetes-versions.adoc), [EKS module requirements](https://github.com/terraform-aws-modules/terraform-aws-eks/blob/v21.0.0/versions.tf), [MinIO repository](https://github.com/minio/minio), [MinIO alternatives](https://blog.blazingcdn.com/en-us/minio-alternatives-in-2026-seaweedfs-garage-ceph-and-rustfs), [Istio ambient](https://istio.io/latest/blog/2026/istio-network-security-flat-networks-ambient-mode/), [ingress-nginx retirement](https://www.cncf.io/blog/2026/07/09/navigating-the-ingress-nginx-retirement/), [Temporal worker versioning](https://temporal.io/blog/ga-worker-versioning-public-preview-upgrade-on-continue-as-new), [workers that scale by the queue](https://keda.sh/docs/2.21/scalers/temporal/), [Temporal after a failure of the database](https://github.com/temporalio/temporal/issues/12246), [pods on a dead machine](https://kubernetes.io/docs/tasks/run-application/force-delete-stateful-set-pod/), [answer when the rights check is away](https://istio.io/latest/docs/reference/config/istio.mesh.v1alpha1/), [order of a start with Argo CD](https://argo-cd.readthedocs.io/en/stable/user-guide/sync-waves/), [auto-setup image](https://hub.docker.com/r/temporalio/auto-setup)
- **Testing and operations:** [Pact with Kafka](https://docs.pact.io/recipes/kafka), [Chaos Mesh and LitmusChaos](https://reintech.io/blog/litmuschaos-vs-chaos-mesh-kubernetes-chaos-tool-comparison-2026), [Sloth](https://github.com/slok/sloth), [Spring Kafka tracing](https://docs.spring.io/spring-kafka/reference/4.1/appendix/micrometer.html)
- **AI and hosting:** [small local models](https://insiderllm.com/guides/structured-output-local-llms/), [Oracle free tier Kubernetes](https://github.com/htthinh1999/oci-free-cloud-k8s)

Several of these are blogs or vendor pages. Check the official documentation when starting a task.
