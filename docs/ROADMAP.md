# Roadmap

What is done, what is open, and what was decided against. How each part is proven stands behind the links.

| Phase | Result | State |
|---|---|---|
| 0. Safe base | Supported versions, no known gap that has a fix, one pipeline | Done. The [pipeline](pipeline.md) runs on GitHub since 2026-12-26, with all 16 jobs green |
| 1. Real reconciliation | A bank file is matched with a ledger file, and every open row has a reason | Done |
| 2. Complete product | Tenants, rules that can be changed, reports, alerts, 9 bank formats, SFTP | Done |
| 3. Trustworthy AI | Suggestions with [measured accuracy](ai-evaluation.md), and a person decides | Done |
| 4. Proof | [Load](load-test.md), [failures](chaos-report.md), [attacks](security-tests.md), [contracts](../contracts/README.md) | Done, with two goals missed, see below |
| 5. Observability | One trace from the upload to the audit log, goals, cost, [a runbook for each alert](runbooks/alerts.md) | Done. **Open:** a message in a real Slack channel |
| 6. Platform | [Kubernetes](../k8s/README.md) with GitOps, encrypted traffic, canary and rollback, signed images | Done in a local cluster of four machines. **Open:** [one apply in a real AWS account](../terraform/README.md), about 2 USD for three hours |
| 7. Portfolio | [Demo](../demo/README.md), film, [case study](case-study.md), [decision records](adr/README.md) | Done. **Open:** a server and a domain for the public demo |
| 8. Real data, new dashboard | [Real accounts with both sides](../samples/README.md), a page that shows what happens in the background | Done. **Open:** the statement of a bank in its own format, and a company that tries it |

## Next

1. **Taxes and fees that go through a bank.** The bank names itself, the books name the authority, so nothing matches. Of 100 open rows that we read, 38 had a partner that was missed, about half of them of this kind.
   One decision of a person should cover all of them.
2. **The two missed goals:** 500 users with a P99 of 0.57 s instead of 0.5 s, and between 9,859 and 11,118 transactions per second instead of always 10,000.
3. **One very large account.** The accounts of a whole year in a single run do not finish within 7 minutes, because the names are compared with each other. Each account by itself is fast.
4. **PostgreSQL 18.** `WITHOUT OVERLAPS` would let the database itself enforce the history of a transaction.
5. **Another local file storage.** MinIO gets no security fixes any more. In AWS it is S3 already.

## Decided against

| Idea | Why not |
|---|---|
| Debezium for the outbox | Polling is enough at this volume, see [record 8](adr/0008-polling-outbox.md) |
| Avro and a schema registry | JSON events, and [contracts](../contracts/README.md) that break the build |
| Chaos Mesh | [`chaos/run.py`](chaos-report.md) also checks the data afterwards, and needs no privileged pods |
| Taking statements from the websites of banks | Their terms forbid it |
| More services | Four in Java are enough |
| A second model that checks the first one | Asking several times found hardly more errors and much less partners, see [AI evaluation](ai-evaluation.md) |

## Sources

- **Spring:** [Boot 3.5.16](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/), [end of support](https://www.herodevs.com/blog-posts/spring-boot-versions-eol-dates-and-latest-releases-april-2026), [Boot 4 migration](https://www.danvega.dev/blog/spring-boot-3-to-4-migration), [Spring AI 2.0](https://spring.io/blog/2026/06/12/spring-ai-2-0-0-GA-available-now/), [Spring AI upgrade notes](https://docs.spring.io/spring-ai/reference/upgrade-notes.html), [structured output with Jackson 3](https://medium.com/codetodeploy/spring-ai-jackson3-structured-output-47b6d620fd79)
- **Security:** [Trivy compromise](https://snyk.io/articles/trivy-github-actions-supply-chain-compromise/), [Jackson CVE-2026-68494](https://nvd.nist.gov/vuln/detail/CVE-2026-68494), [GitHub build attestations](https://docs.github.com/en/code-security/tutorials/implement-supply-chain-best-practices/securing-builds)
- **Data:** [PostgreSQL 18 temporal constraints](https://neon.com/postgresql/postgresql-18/temporal-constraints), [row-level security on AWS](https://docs.aws.amazon.com/prescriptive-guidance/latest/saas-multitenant-managed-postgresql/rls.html), [row-level security traps](https://dev.to/wenceslaudev/postgres-rls-multi-tenancy-two-traps-that-silently-disable-your-policies-5gn8), [outbox: polling or CDC](https://dev.to/gabrielanhaia/outbox-pattern-when-cdc-beats-polling-when-polling-beats-cdc-4dj4), [tamper-evident audit logs](https://appmaster.io/blog/tamper-evident-audit-trails-postgresql)
- **Matching:** [reconcileflow](https://github.com/a1h8/reconcileflow) (rule order, reasons, order independence), [Oracle matching engine](https://docs.oracle.com/en/cloud/saas/account-reconcile-cloud/adarc/admin_trans_match_overview_matching_engine_100x0f827b25.html)
- **Banking formats:** [ISO 20022 timeline (Prowide)](https://www.prowidesoftware.com/solutions/iso20022-migration), [Kyriba FAQ, which disagrees on the date](https://www.kyriba.com/resources/faqs/iso-20022-migration-frequently-asked-questions/)
- **Platform:** [EKS versions](https://github.com/awsdocs/amazon-eks-user-guide/blob/mainline/latest/ug/versioning/kubernetes-versions.adoc), [EKS module requirements](https://github.com/terraform-aws-modules/terraform-aws-eks/blob/v21.0.0/versions.tf), [MinIO repository](https://github.com/minio/minio), [MinIO alternatives](https://blog.blazingcdn.com/en-us/minio-alternatives-in-2026-seaweedfs-garage-ceph-and-rustfs), [Istio ambient](https://istio.io/latest/blog/2026/istio-network-security-flat-networks-ambient-mode/), [ingress-nginx retirement](https://www.cncf.io/blog/2026/07/09/navigating-the-ingress-nginx-retirement/), [Temporal worker versioning](https://temporal.io/blog/ga-worker-versioning-public-preview-upgrade-on-continue-as-new), [workers that scale by the queue](https://keda.sh/docs/2.21/scalers/temporal/), [Temporal after a failure of the database](https://github.com/temporalio/temporal/issues/12246), [pods on a dead machine](https://kubernetes.io/docs/tasks/run-application/force-delete-stateful-set-pod/), [answer when the rights check is away](https://istio.io/latest/docs/reference/config/istio.mesh.v1alpha1/), [order of a start with Argo CD](https://argo-cd.readthedocs.io/en/stable/user-guide/sync-waves/), [auto-setup image](https://hub.docker.com/r/temporalio/auto-setup)
- **Testing and operations:** [Pact with Kafka](https://docs.pact.io/recipes/kafka), [Chaos Mesh and LitmusChaos](https://reintech.io/blog/litmuschaos-vs-chaos-mesh-kubernetes-chaos-tool-comparison-2026), [Sloth](https://github.com/slok/sloth), [Spring Kafka tracing](https://docs.spring.io/spring-kafka/reference/4.1/appendix/micrometer.html)
- **AI and hosting:** [small local models](https://insiderllm.com/guides/structured-output-local-llms/), [Oracle free tier Kubernetes](https://github.com/htthinh1999/oci-free-cloud-k8s)

Several of these are blogs or pages of a vendor.
