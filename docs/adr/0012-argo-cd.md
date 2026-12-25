# 12. Argo CD applies what is in Git, nobody applies by hand

**Status:** Accepted 2026-12-24

## Context

With `kubectl apply` from a laptop or from the CI, nobody can say afterwards what runs in the cluster and who changed it. And the CI needs the keys to the cluster.

## Decision

The cluster fetches its state from Git. Argo CD compares the two all the time, applies changes and reverts what was changed by hand. A release is a commit, and so is
going back.

## Consequences

- Git shows who changed what, when and why. For a system about audits that fits well.
- The CI needs no access to the cluster.
- A cluster can be built again from the repository. The local one was complete after 12 to 17 minutes, in five starts from nothing on two machines, without any
  correction by hand. Building the images (about 4 minutes) and most downloads are not in that number.
- Measured there: a merge is live after 26 seconds, and a change by hand is put back after 6 seconds.
- The first start needs an order: first data, rules and settings, then programs together with the address of the gateway, then workers and the other public addresses. Without it the start stood still, because the workers waited for
  tables that a program behind them in the line creates. Later it stood still again, because the gateway and its public route waited for each other. Nothing reports such a circle,
  only a start from nothing finds it.
- It says "Healthy" about kinds of objects that it does not know. It needs a check for each of them, or a broken release looks fine.
- Secrets do not belong into Git, so they need a way of their own. Argo CD's documentation advises to let the cluster fetch them.
- It deletes what is no longer in Git, also settings that an old version of the worker still needs ([record 13](0013-pinned-workflow-versions.md)). These are marked so that they stay, and nobody cleans
  them up.
- Fields that another controller changes, such as the number of pods, have to be excluded. Otherwise the two fight.

## What speaks against it

- A fix at three in the morning also needs a commit. Changes by hand disappear, which surprises whoever does not know it.
- A wrong commit is applied just as reliably. A canary has to catch it, not Argo CD. Measured: a bad version of the gateway got 20% of the visitors and
  was taken back after 45 seconds. 155 of 1,808 calls failed until then, in a second run 105 of 1,823, none after.
- Going back in Git does not take back a database migration. Migrations must work with the version before.
- For one cluster and one team it is one more system. Flux does the same and is smaller, but has no web page of its own to show.

## What would change our mind

If the cluster went away. Without Kubernetes there is no reason for Argo CD.

Sources: [OpenGitOps principles](https://opengitops.dev/),
[Argo CD: automated sync](https://argo-cd.readthedocs.io/en/stable/user-guide/auto_sync/),
[Argo CD: secrets](https://argo-cd.readthedocs.io/en/stable/operator-manual/secret-management/),
[CNCF: a skipped migration](https://www.cncf.io/blog/2026/11/20/when-a-sync-window-closes-how-argo-cd-self-heal-skipped-the-migration-hook/)
