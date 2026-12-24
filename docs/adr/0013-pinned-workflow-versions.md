# 13. A workflow stays on the version it started with

**Status:** Accepted 2026-12-24

## Context

A reconciliation waits for a person, often for days. Temporal rebuilds its state by running the code again from the beginning. If a new release has changed that code in the
meantime, the replay no longer fits the history and the workflow gets stuck.

## Decision

Workflows are pinned: each one ends on the version of the worker on which it started. The Temporal Worker Controller runs the old and the new version side by side, sends new
work to the new one, and removes the old one when its last workflow is done.

## Consequences

- Workflow code can change without `if (version)` branches in it.
- A new version gets all new work at once. The controller could also start with a small share. Going back means sending new work to the old version again.
- Only the workflows are split into versions. The part of the worker that answers people (`reconciliation-api`) is released like the other services.
- During that time two or more versions run and need memory.
- All versions share one database. A migration must leave everything in place that an older version still uses.
- Not only the workflow: the steps (activities) of an old workflow also run on the old version.

## What speaks against it

- A fix does not reach workflows that are already running. They have to be moved by hand.
- After a run is complete, its workflow goes on with reminders for open items, up to 60 of them, at most one per day. So an old version can be needed for months. If that
  turns out to be a burden, the reminders should become a workflow of their own.
- For workflows that take weeks, Temporal itself also suggests the other way: let them move to new versions and mark changes in the code (*patching*). That needs no controller, but discipline for every change.

## What would change our mind

More than two or three old versions running at the same time as a normal state.

Sources: [Temporal: worker versioning](https://docs.temporal.io/production-deployment/worker-deployments/worker-versioning),
[Temporal: worker controller](https://docs.temporal.io/production-deployment/worker-deployments/kubernetes-controller),
[Temporal: rolling out and pinning](https://docs.temporal.io/production-deployment/worker-deployments/worker-versioning/roll-out-and-pin),
[source code of the controller](https://github.com/temporalio/temporal-worker-controller)
