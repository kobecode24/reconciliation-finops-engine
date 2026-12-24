# Decision records

Why it is built this way. Each record is short: the situation, the decision, what follows from it, what speaks against it, and what
would change our mind.

| # | Decision | Status |
|---|---|---|
| [1](0001-reactive-gateway.md) | The gateway is reactive (Spring WebFlux) | Accepted, the first reason is gone |
| [2](0002-claim-check.md) | Files go to the object storage, Kafka only carries their key | Accepted |
| [3](0003-temporal.md) | Temporal runs everything that takes long | Accepted, corrected |
| [4](0004-matching-strategies.md) | One class per matching method, the first match wins | Replaced by 6 |
| [5](0005-presigned-urls.md) | The browser uploads straight to the storage | Accepted, now the only way |
| [6](0006-matching-passes.md) | Matching in five passes, without a database | Accepted |
| [7](0007-kafka-and-temporal.md) | Kafka and Temporal together | Accepted |
| [8](0008-polling-outbox.md) | The outbox is polled, without change data capture | Accepted |
| [9](0009-ai-never-writes.md) | The language model never writes | Accepted |
| [10](0010-istio-ambient.md) | Encrypted service traffic with Istio ambient, without sidecars | Accepted |
| [11](0011-operators-instead-of-managed-services.md) | Databases by operators in the cluster, also on AWS | Accepted |
| [12](0012-argo-cd.md) | Argo CD applies what is in Git, nobody applies by hand | Accepted |
| [13](0013-pinned-workflow-versions.md) | A workflow changes its version only when it pauses | Accepted |
| [14](0014-two-layers-of-network-rules.md) | Two layers of network rules | Accepted |
| [15](0015-rights-checked-twice.md) | Rights are checked twice, at the entry and in the services | Accepted |
| [16](0016-scale-by-the-queue.md) | More workers when tasks wait, not when processors are busy | Accepted |

Records 10 to 16 are decisions for the Kubernetes platform. What of it is built and proven is in the [roadmap](../ROADMAP.md), phase 6,
and how to repeat it in [k8s/README.md](../../k8s/README.md).

A new decision gets the next number. An old record is not rewritten when we change our mind: it is marked as replaced and links to the new one.
