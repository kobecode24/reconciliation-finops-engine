# 14. Two layers of network rules

**Status:** Accepted 2026-12-24

## Context

By default every pod in a cluster may call every other one. If somebody takes over the notification service, the database is one connection away.

## Decision

Two independent layers, and both forbid what is not explicitly allowed:

1. **NetworkPolicy**, enforced by Calico in the network of each machine: which pod may connect to which pod.
2. **Identities of the mesh** ([record 10](0010-istio-ambient.md)): which service may call which one, proven by a certificate.

## Consequences

- A mistake in one layer does not open the door. A pod outside of the mesh meets the first layer, a pod with a stolen address the second.
- Calico is needed, because a NetworkPolicy without a network plugin that enforces it does nothing, and gives no warning.
- Inside the mesh all traffic arrives at port 15008. So the first layer can say who talks to whom, but no longer to which port. Only the second layer can.
- Both layers are written from one table (`k8s/platform/access.py`), so a new connection is one line. When something cannot connect, there are still two places to look.
- Measured: of 84 connections that were tried, the 16 in the table work and 68 are refused (`k8s/prove.py network`).

## What speaks against it

One layer would be easier to keep correct, and two that say the same are partly a copy. As they come from one table, a mistake in it is a mistake in both. Rules that nobody tests are often wrong, so tests have to try connections that must fail.

## What would change our mind

If keeping both in step caused more failures than it prevents. Then the identities stay, because they are the more exact ones, and the first layer shrinks to a few
rules around the databases.

Sources: [Kubernetes: network policies](https://kubernetes.io/docs/concepts/services-networking/network-policies/),
[Istio: ambient and NetworkPolicy](https://istio.io/latest/docs/ambient/usage/networkpolicy/),
[Calico: Istio ambient](https://docs.tigera.io/calico/latest/operations/istio/about-istio-ambient)
