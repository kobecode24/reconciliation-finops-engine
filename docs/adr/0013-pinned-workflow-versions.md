# 13. A workflow changes its version only when it pauses

**Status:** Accepted 2026-12-24

## Context

A reconciliation waits for a person, often for days. Temporal rebuilds its state by running the code again from the beginning. If a new release has changed that code in the
meantime, the replay no longer fits the history and the workflow gets stuck.

## Decision

Workflows are pinned: between two pauses, all steps run on the version of the worker on which they began. After every pause, that is a decision or at most 6 hours, the workflow
asks Temporal whether there is a newer version. If so, it starts again on that one, with the same id and an empty history (*continue-as-new*), and goes on where it was.

The Temporal Worker Controller runs the old and the new version side by side, sends new work to the new one, and removes the old one when nothing runs on it any more.

## Consequences

- Workflow code can change without `if (version)` branches in it.
- A new version gets all new work at once. The controller could also start with a small share. Going back means sending new work to the old version again.
- Only the workflows are split into versions. The part of the worker that answers people (`reconciliation-api`) is released like the other services.
- An old version is needed for about 6 hours more, in rare cases 12. During that time two versions run and need memory.
- Tested against a real Temporal server (`WorkerVersionsTest`): an open review survives a release with other steps, a decision in the moment of the move is not lost, and
  nobody is reminded twice. As a counter-check, the same change without versions breaks the review.
- Also tried in the cluster: a version with an incompatible workflow was released while a review was open. It had the new work 139 seconds after the merge, and both the old and a new run completed.
- All versions share one database. A migration must leave everything in place that an older version still uses.
- Not only the workflow: the steps (activities) of an old workflow also run on the old version.

## What speaks against it

- A fix reaches a waiting workflow only after its next pause. One that is in the middle of a step finishes it on the old version.
- Moving to a new version in this way (*upgrade on continue-as-new*) is still a public preview at Temporal.
- What a workflow takes along (`RunProgress`) is a contract between versions: fields may be added, but not renamed or removed.
- Runs that were already sending reminders before the first release with versions sleep until their next date, and keep their old version alive until then.
- For workflows that take weeks, Temporal itself also suggests the other way: let them move to new versions and mark changes in the code (*patching*). That needs no controller, but discipline for every change.

## What would change our mind

More than two or three old versions running at the same time as a normal state.

Sources: [Temporal: upgrade on continue-as-new](https://docs.temporal.io/production-deployment/worker-deployments/worker-versioning/upgrade-on-continue-as-new),
[Temporal: worker versioning](https://docs.temporal.io/production-deployment/worker-deployments/worker-versioning),
[Temporal: worker controller](https://docs.temporal.io/production-deployment/worker-deployments/kubernetes-controller),
[Temporal: rolling out and pinning](https://docs.temporal.io/production-deployment/worker-deployments/worker-versioning/roll-out-and-pin),
[source code of the controller](https://github.com/temporalio/temporal-worker-controller)
