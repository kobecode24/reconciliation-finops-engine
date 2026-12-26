# Security tests

## The plan's six tests

| Test | Expected | Where it is tested | Result |
|---|---|---|---|
| Expired token | 401 | `FinopsJwtTest`, also another issuer, another key, no signature, a mixed-up algorithm | passed |
| Missing role | 403 | `ReconciliationIntegrationTest.roles` for every role | passed |
| Data of another organization | nothing is visible | `ReconciliationIntegrationTest`, `AuditServiceIntegrationTest`, `NotificationServiceIntegrationTest`. The database enforces it (row-level security) | passed, as 404 and not 403: a 403 would tell that the data exists |
| SQL in a field | no effect | `ReconciliationIntegrationTest.sqlInjection` and the scan below | passed |
| File over 50 MB | 413 | `GatewayIntegrationTest`. The size is part of the signed upload address, so a larger file than announced is refused, too | passed |
| Access without the service mesh | refused | `k8s/prove.py mesh`, from a pod outside of the mesh, with the network rules switched off so that only the mesh is left | passed: 12 of 12 services refuse. Counter-check: with encryption the database answers |

## In the cluster

Measured on 2026-12-24 and 25 with [`k8s/prove.py`](../k8s/prove.py) in the local cluster.

| Test | Result |
|---|---|
| Who reaches whom? 84 connections between services were tried | 16 are open, exactly those in [the table](../k8s/platform/access.py). 68 are refused, among them notification to the database |
| A call without a login | 401, already at the entry |
| The check of the rights or the login service does not answer | nobody gets in: 503 |
| Getting around the check at the entry: another host, upper case, encoded and double slashes, `..` in the path | none worked |
| A right is taken away in Git | the call is refused 26 s after the merge, and no pod restarted |

Reading the code for mistakes found another one: somebody **without a login** could fill the memory of the rights check with tokens that name invented keys, because each name was fetched and
kept. 22,539 such tokens took 279 MB, and the limit is 256. Now 24,000 of them take 52 MB and cause 6 calls to the login service.

At first a call with a double slash was not checked at the entry, only in the service. The gateway now puts such paths in order before it asks, and `k8s/prove.py rights` tries six such ways every time.

Images: one with our signature starts. The same one, changed and without a signature, one from an unknown place and one without a fixed version are refused. At first that was
only checked when a pod was created: a running pod could get a not signed image, and a not signed container for debugging. Now both are refused, and `k8s/prove.py images` tries them.

The programs of others (Prometheus, Grafana, Redis, Temporal and so on) follow the same rules as our services: no root, no special rights, and they can only write to the folders that they
need. The only exception reads the logs of the machine. Trivy finds nothing serious in the manifests any more, and `make check` keeps it that way.

## Scan of the running system

`make security-scan` attacks the API and the dashboard with [OWASP ZAP](https://www.zaproxy.org/): SQL injection, scripts,
paths, commands and about 110 other checks, logged in as an administrator. It takes 12 minutes and is part of the CI.

Result on 2026-12-26: **117 checks of the API and 65 of the dashboard passed. None of 18,900 requests ended in an internal
error.** Eight checks are switched off or limited, each with its reason in [zap/rules.tsv](../zap/rules.tsv). ZAP and its rules
have fixed versions ([zap/Dockerfile](../zap/Dockerfile)), so that the result only changes when something here changes.

The first scan passed as well, but it proved nothing: 96% of its requests were refused with 400, because ZAP filled ids with
made-up text. Now it gets the API contract with real ids and valid values, and it fails if most requests are refused anyway.
With that it found, and a test now covers:

| Found | Fix |
|---|---|
| CSV export of a large file filled the memory, and a few at the same time stopped the worker for everybody | Exports go out row by row. Three at a time, more get "try again in a minute" |
| Many large reconciliations or rule previews at the same time could do the same | Together they may use half of the memory, the others wait. A run that can never fit is refused |
| A zero byte in a text was an internal error | 400 |
| An empty status filter was an internal error | No filter |
| Two accounts with the same name at the same moment: one got an internal error (found by the load test) | 409 |
| Errors in the worker reached the browser as 403 instead of their own code | They keep their code |
| The dashboard allowed scripts from everywhere and loaded fonts from Google | A strict content security policy, and the fonts are part of the dashboard |
| Two headers were missing, found in the first run on GitHub: there ZAP had loaded more rules than on our own computer | Other sites cannot embed an answer of the API, and the dashboard loads nothing from elsewhere that does not allow it |

## Known limits

- **The services hold the password of the owner of the tables**, because they run the migrations when they start: `reconciliation-api`, the worker and the audit service. Whoever takes over one of
  these pods can get around the separation of organizations and the rule that nobody changes the audit log. A changed audit log would still differ from the digest that is stored once a day in a locked
  bucket. Migrations in a job of their own would solve it.

It was found by reading the files, and nobody has tried it in a cluster.
