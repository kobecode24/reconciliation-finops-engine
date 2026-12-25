# 16. More workers when tasks wait, not when processors are busy

**Status:** Accepted 2026-12-24. Replaces the earlier rule, which looked at the use of the processors.

## Context

A worker that asks the language model can wait for many minutes for an answer. It uses almost no processor time then, but it has no hand free either. A rule that looks at the processors
says "nothing to do" while files pile up.

## Decision

KEDA asks Temporal every 10 seconds how many tasks are waiting, and starts more workers: one for every two waiting tasks, between 2 and 8. Every version of the worker is counted on its own
([record 13](0013-pinned-workflow-versions.md)). A version that only finishes what it began keeps 1 to 4 workers.

## Consequences

- Measured in the local cluster: of 40 files with 800,000 rows, 25 were done when the last upload ended, and the other 15 took 147 seconds more. There were up to 8 workers on 3 machines.
- One more operator. It only looks at our namespace and may read no passwords.
- If KEDA or Temporal is away, the number of workers should stay as it is: without a number, Kubernetes
  [skips the scaling](https://kubernetes.io/docs/concepts/workloads/autoscaling/horizontal-pod-autoscale/). That is from the documentation, we have not tried it.

## What speaks against it

- An empty queue does not mean that nobody works any more. If a worker is taken away in the middle of a task, another one starts that task again. So KEDA waits 5 minutes and then takes away one worker per minute.
- Kubernetes can look at the processors without anything extra. For work that never waits that is the better rule.
- More workers do not help if the database or the language model is the limit. The upper limit of 8 also protects the connections of the database.

## What would change our mind

If the questions to the model moved to a service of their own. Then the rest of the work would keep the processors busy, and the simple rule would do.

Sources: [KEDA: Temporal](https://keda.sh/docs/2.21/scalers/temporal/), [KEDA: what happens without a number](https://keda.sh/docs/2.21/reference/scaledobject-spec/),
[Temporal: scaling workers with KEDA](https://temporal.io/blog/announcing-keda-based-auto-scaling-for-temporal-workers),
[Temporal: worker controller](https://docs.temporal.io/production-deployment/worker-deployments/kubernetes-controller)
