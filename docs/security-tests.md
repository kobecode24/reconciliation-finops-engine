# Security tests

## The plan's six tests

| Test | Expected | Where it is tested | Result |
|---|---|---|---|
| Expired token | 401 | `FinopsJwtTest`, also another issuer, another key, no signature, a mixed-up algorithm | passed |
| Missing role | 403 | `ReconciliationIntegrationTest.roles` for every role | passed |
| Data of another organization | nothing is visible | `ReconciliationIntegrationTest`, `AuditServiceIntegrationTest`, `NotificationServiceIntegrationTest`. The database enforces it (row-level security) | passed, as 404 and not 403: a 403 would tell that the data exists |
| SQL in a field | no effect | `ReconciliationIntegrationTest.sqlInjection` and the scan below | passed |
| File over 50 MB | 413 | `GatewayIntegrationTest`. The size is part of the signed upload address, so a larger file than announced is refused, too | passed |
| Access without the service mesh | refused | **Open.** There is no mesh yet, see 6.6 in the [roadmap](ROADMAP.md) | not tested |

## Scan of the running system

`make security-scan` attacks the API and the dashboard with [OWASP ZAP](https://www.zaproxy.org/): SQL injection, scripts,
paths, commands and about 110 other checks, logged in as an administrator. It takes 12 minutes and is part of the CI.

Result on 2026-12-23: **111 checks of the API and 61 of the dashboard passed. None of 18,700 requests ended in an internal
error.** Four checks are switched off or limited, each with its reason in [zap/rules.tsv](../zap/rules.tsv).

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
