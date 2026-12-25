# Getting started

Only want to look at it? `make demo` needs nothing but Docker and `make`, see [demo](../demo/README.md). This page is about running it from the source code.

## Run it

You need Docker, Java 21, Maven, Node 22 and `make`. The first start takes a few minutes, because
MinIO is built from source (it publishes no images any more). Scanned statements also need
[Tesseract](https://tesseract-ocr.github.io/tessdoc/Installation.html) with its language files; the
container image of the worker has it.

```bash
make up build services
```

```bash
make dashboard
```

The dashboard as it is delivered, in a container and with its security policy, instead of `make dashboard`:

```bash
docker compose --profile dashboard up -d --build dashboard
```

Open <http://localhost:5173> and sign in. The password is the user name plus `123`, for example
`maker` / `maker123`.

| User | Organization | May |
|---|---|---|
| `maker` | Acme | create accounts, upload, start reconciliations, propose matches, correct |
| `analyst` | Acme | the same, but no new accounts: the button **New** is there, but ends in an error message |
| `checker` | Acme | approve, reject, settle open items, sign off |
| `auditor` | Acme | read everything, including history and audit log |
| `operator` | none | see the state of the platform on the page *System*, for all organizations together, but no payment |
| `admin` | Acme | all of it, and change the matching rules |
| `globex-maker`, `globex-checker` | Globex | the same in another organization, which sees nothing of Acme |

The quickest tour: sign in as `maker`, choose **Demo data**, then look at **Reconciliations**. Sign in
as `checker` in a private window to decide on the proposals and sign off.

![Two proposals wait for the decision of a second person](images/review.png)

| Address | What |
|---|---|
| <http://localhost:8080/swagger-ui.html> | API of all services |
| <http://localhost:8025> | mail that was sent (Mailpit) |
| <http://localhost:8088> | workflows (Temporal) |
| <http://localhost:8180> | users and organizations (Keycloak, `admin` / `admin`) |
| <http://localhost:9001> | files (MinIO) |

`scripts/services.sh stop` and `make down` stop everything. Logs of the services are in `logs/`.

**AI suggestions** need a language model, which runs on your machine: no data leaves it.

```bash
docker compose up -d ollama ollama-init
```

This downloads 4.3 GB. An answer takes about 7 seconds on 4 CPU cores; with an NVIDIA card add
`-f docker-compose.yml -f docker-compose.gpu.yml`. Without the model everything else works, and the items it would have
looked at stay open. How good the suggestions are: [AI evaluation](ai-evaluation.md).

**Monitoring:** `make monitoring`, then open <http://localhost:3000> (`admin` / `admin`). There are dashboards for
the business, the goals (SLO), the services, the JVM, Kafka, Temporal, PostgreSQL and the cost. From a slow request you get
to its trace and from there to its log lines. For alerts in Slack put the address of an incoming webhook into
`monitoring/alertmanager/slack-url`. Each alert links to [what to do](runbooks/alerts.md).

**Kubernetes:** `make cluster` starts everything in a cluster on your machine, see [k8s](../k8s/README.md).

**Memory:** the containers need about 2 GB and the four services up to 1 GB each. The language model needs 3 GB more. `make cluster` needs 16 GB for Docker alone, and 3 GB more with the model.
On Windows, WSL 2 only gets half of the memory. If that is not enough, raise it in `%UserProfile%\.wslconfig` and run `wsl --shutdown`:

```ini
[wsl2]
memory=12GB
```

## File formats

| Format | Extensions | How a missing row is noticed |
|---|---|---|
| SWIFT MT940 | `.sta` `.mt940` `.940` | balances |
| ISO 20022 camt.053, camt.052, camt.054 (all versions) | `.xml` `.camt053` … | camt.053: balances. All: the number of entries, if the file has it |
| BAI2 | `.bai` `.bai2` | balances, and the number of lines |
| CFONB 120 | `.cfonb` `.afb` | balances |
| CNAB 240 | `.ret` `.rem` | statements: balances. All: the number of lines |
| NACHA | `.ach` `.nacha` | totals of each batch and of the file |
| ABA | `.aba` `.cemtext` | totals of the file |
| CSV, Excel | `.csv` `.xlsx` | balances, if you enter them |
| PDF, also scanned | `.pdf` | balances, and a person confirms the rows |

A file that ends too early or whose totals do not fit is refused. A camt booking for several payments becomes one row for each payment, if the file has all their amounts.

CSV and Excel need a header line with `date` and `amount` (or `debit` and `credit`). `reference`, `currency`, `counterparty` and `description` are used if they are there. The
usual names in German, Dutch, French, Spanish, Italian, Portuguese and Polish work too, and up to 20 lines may stand above the header. A column `source_type` with
`BANK` or `ERP` makes one file hold both sides.

If the amounts have no sign, a column such as `Af Bij`, `Debit/Credit` or `Soll/Haben` says where the money went.

Points and commas in amounts are understood both ways, `1,000.50` and `1.000,50`, but only one way in the same file. An amount like `1.500` or `1,500` can be 1500 or 1.5. Another amount in the same file,
such as `1.234,56`, settles it. Without one within the next 10,000 rows the file is refused: export it with two decimals. Numbers that Excel stores as numbers are always clear.

A date like 03/04/2026 means March 4th in one country and April 3rd in another. Another date in the same column, such as 25/04/2026, settles it. Without one the file is refused.

Files to try, many of them from banks and anonymized, and a large case built from real payments: [samples](../samples/README.md).

**PDF** statements need a table with a date, a text and an amount in each row, and the opening and closing balance. The
page and what was read from it are shown side by side; whatever is hard to read or does not add up is marked. Nothing is
imported before somebody confirms it.

**SFTP pickup** is off by default; see `sftp:` in the worker's `application.yml` for the settings. The
key of the server must be in the `known_hosts` file.

## Test

```bash
make test
```

This runs the tests of all services and checks that at least 80% of the lines are covered. Testcontainers starts what they
need. More:

| Command | What |
|---|---|
| `make e2e` | clicks through the running system |
| `make mutation` | changes the matching code in 320 ways and checks that a test notices |
| `make ai-eval MODEL=...` | asks a real model about 200 labelled cases, see [AI evaluation](ai-evaluation.md) |
| `k6/` | [load test](load-test.md) |
| `make security-scan` | [attacks the running system](security-tests.md) |
| `chaos/run.py` | [breaks parts of a Kubernetes cluster](chaos-report.md) |

## Coming from an older version

- Run `docker compose up postgres-roles` once. The services now use a database user of their own.
- Data from before belongs to the organization `acme` (`LEGACY_TENANT` changes that).
- Keycloak imports a realm only if there is none. Delete the realm `finops` in its admin console and
  restart it, to get the organizations.
- ZooKeeper is gone, and Kafka starts with an empty volume. Let the old version finish its work first.
