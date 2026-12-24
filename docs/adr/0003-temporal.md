# 3. Temporal runs everything that takes long

**Status:** Accepted 2026-03-04, corrected 2026-12-24

## Context

An import takes seconds or minutes, a reconciliation waits days for a person, and reminders come after weeks. In between, workers are restarted.

## Decision

Two workflows in Temporal: `ImportWorkflow` for a file and `RunWorkflow` for a reconciliation. Temporal keeps their state, repeats failed steps and wakes them up.

## Consequences

- When a worker dies, another one goes on after 30 seconds without a heartbeat. Measured: with all workers killed, 7 files were complete after 47 seconds on a quiet computer and after 197 on a full one
  ([chaos report](../chaos-report.md)).
- Waiting for days is one line of code and costs no thread.
- Workflow code is replayed, so it must not use the clock, random numbers or the database directly. A test checks that (`ArchitectureTest`).
- Changing workflow code while old ones are running needs care: [record 13](0013-pinned-workflow-versions.md).
- One more server with its own database.

**Corrected:** the first version of this record promised that an import resumes at the last chunk, and that large files continue in a new workflow
(`ContinueAsNew`). Neither is true today; continuing as new is only used to [change the version](0013-pinned-workflow-versions.md). An import stores all rows or none, and starts again from the beginning. That is simpler, and 500,000 rows per file take 40 seconds.

## What speaks against it

A status column and a scheduled job do the same for simple cases, and everybody understands them.

## What would change our mind

If nothing had to wait for people any more, and every step were done in seconds.

Sources: [Temporal: workflows](https://docs.temporal.io/workflows), [detecting activity failures](https://docs.temporal.io/encyclopedia/detecting-activity-failures)
