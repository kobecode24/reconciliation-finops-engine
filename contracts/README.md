# Contracts between the services

What a service needs from the messages of another one. If somebody renames a field, a test fails here
and not the audit log in production.

| File | Written by | Checked by |
|---|---|---|
| `<consumer>-<provider>.json` | the test of the service that reads the messages ([Pact](https://docs.pact.io)) | the tests of the service that sends them, with real messages |
| `openapi/*.json` | the tests of the services | the TypeScript compiler of the dashboard, see `dashboard/src/api/contract.ts` |

After a change on purpose, run `mvn verify` and commit the files. CI fails if they are not up to date.
