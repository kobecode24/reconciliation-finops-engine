# 11. Databases by operators in the cluster, also on AWS

**Status:** Accepted 2026-12-24. Replaces the earlier plan with RDS and MSK.

## Context

The first plan was PostgreSQL on RDS and Kafka on MSK, and simple containers of both on a developer's machine. So what was tested was not what would have run.

## Decision

Operators run them inside the cluster: CloudNativePG for PostgreSQL, Strimzi for Kafka, the Keycloak operator for Keycloak. The same definitions are used on a laptop and on
AWS. Files stay in S3 there, because MinIO speaks the same language.

## Consequences

- A failure can be tried at home. Measured: when the machine with the main database is switched off, another copy takes over after about 70 seconds, and nothing is lost
  ([chaos report](../chaos-report.md)).
- It has to be tried. At first nobody took over for 7 minutes, because the only copy of the operator was on the machine that died. With RDS somebody else would have found that.
- One way to describe everything, in Git, and no lock-in to AWS.
- Three operators more, which need updates themselves.
- We are responsible for what AWS would do: backups and proof that they can be restored, updates, disk space, monitoring. Restoring is tried: 800,004 of 800,004
  transactions and a table deleted by mistake were back after 125 seconds.
- The Keycloak operator does not manage a database. Keycloak uses the PostgreSQL that is there anyway.
- PostgreSQL has three copies in three data centers. A change counts once it is on two of them, so losing one machine loses no data. The price is that every
  change waits for a second machine, and that nothing can be written when only one copy is left.
- CloudNativePG recommends machines of their own for databases. Here they share them with the services.

## What speaks against it

A lot. For a small company with one database, RDS is the better choice: it switches to its replica within one or two minutes, makes backups and
installs updates, and somebody at AWS gets up at night. The operators are cheaper on the bill, but not if you count the hours. A mistake in the cluster can now also hit the data, which used to live
outside of it. This project decides otherwise because it has to prove its behaviour, and it can only prove what it can run.

## What would change our mind

Real customers' data and nobody who knows PostgreSQL on Kubernetes well. The services only know an address and a password, so moving to RDS changes the configuration and not the code.

Sources: [CloudNativePG: architecture](https://cloudnative-pg.io/docs/1.27/architecture/),
[Keycloak: operator and database](https://www.keycloak.org/operator/basic-deployment),
[AWS: RDS failover](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZ.Failover.html),
[AWS: Kafka on EKS with Strimzi](https://aws.amazon.com/blogs/containers/deploying-and-scaling-apache-kafka-on-amazon-eks),
[CNCF: pros and cons of databases on Kubernetes](https://www.cncf.io/blog/2024/11/27/kubernetes-for-databases-weighing-the-pros-and-cons/),
[PostgreSQL on Kubernetes, and when not](https://dev.to/philip_mcclarence_2ef9475/running-postgresql-on-kubernetes-operators-storage-and-production-guide-54ii)
