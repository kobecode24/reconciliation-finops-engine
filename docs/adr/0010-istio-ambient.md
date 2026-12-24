# 10. Encrypted service traffic with Istio ambient, without sidecars

**Status:** Accepted 2026-12-24

## Context

Inside a cluster, services usually talk to each other without encryption, and each believes who the other one is. Bank data should not travel like that.

## Decision

Istio in ambient mode. One small proxy per machine (*ztunnel*) encrypts all traffic between pods and proves with certificates who is calling. Where
a rule needs the path or the method of a request, the traffic also passes a *waypoint*, an ordinary proxy that several services share.

The alternative is a proxy inside every pod (*sidecar*).

## Consequences

- No change to the services, and no second container per pod. Joining the mesh needs no restart.
- Less memory than one proxy per pod. That matters on one machine, where the whole platform has to run.
- Rules can name a service ("only the gateway may call the worker") and not only an address.
- Rules about paths only work where there is a waypoint.
- To an ordinary network rule all traffic of the mesh looks the same, see [record 14](0014-two-layers-of-network-rules.md).
- Measured in the local cluster: a pod outside of the mesh is refused by 12 of 12 services, also with the network rules switched off.

## What speaks against it

- All pods of a machine share one proxy. If it fails, all of them are cut off. During its update, connections that live longer than its grace period break, such as those to the database and WebSockets.
- Sidecars have been in use since 2017, ambient only since 2022. It has been called ready for production, for a single cluster, since Istio 1.22 (2024). Several clusters, several networks and virtual machines are listed as missing.
- Without a mesh, certificates in each service would do for four services. That is less to learn, but every service has to renew and check them itself.

## What would change our mind

A second cluster or services outside of Kubernetes. Then sidecars, or a newer version of ambient.

Sources: [Istio: sidecar or ambient?](https://istio.io/latest/docs/overview/dataplane-modes/),
[Istio: ambient overview](https://istio.io/latest/docs/ambient/overview/),
[Red Hat: updating in ambient mode](https://docs.redhat.com/en/documentation/red_hat_openshift_service_mesh/3.3/html/updating/ossm-updating-openshift-service-mesh-in-ambient-mode)
