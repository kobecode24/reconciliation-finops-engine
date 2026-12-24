<div align="center">

# 🏛️ Distributed FinOps Reconciliation Engine

### **Project Master Plan — Validation Document**

**A Compliance-Grade, Event-Driven Reference Architecture for Enterprise Finance**

[![Spring Boot](https://img.shields.io/badge/Spring_Boot-4.2-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Kafka](https://img.shields.io/badge/Apache_Kafka-4.4-231F20?logo=apachekafka)](https://kafka.apache.org/)
[![Temporal](https://img.shields.io/badge/Temporal.io-1.29-000000?logo=temporal)](https://temporal.io/)
[![Kubernetes](https://img.shields.io/badge/Kubernetes-1.31-326CE5?logo=kubernetes&logoColor=white)](https://kubernetes.io/)
[![Terraform](https://img.shields.io/badge/Terraform-1.10-7B42BC?logo=terraform&logoColor=white)](https://www.terraform.io/)
[![Keycloak](https://img.shields.io/badge/Keycloak-26-4D4D4D?logo=keycloak)](https://www.keycloak.org/)

[![Java coverage](https://img.shields.io/badge/Java_coverage-94%25-2EA44F)](#-measured)
[![Dashboard coverage](https://img.shields.io/badge/Dashboard_coverage-94%25-2EA44F)](#-measured)
[![Mutation score](https://img.shields.io/badge/Mutation_score_of_the_matching-89%25-2EA44F)](#-measured)

---

> **This document serves as the single source of truth** for the 7-phase implementation plan.
> Every phase must be validated and approved before writing implementation code.

</div>

---

## ▶️ Run it

```bash
make up build services
```

```bash
make dashboard
```

Then open <http://localhost:5173> and sign in as `maker` / `maker123`. Users, addresses, file formats and
how it works: [Getting started](docs/getting-started.md). What is done and what comes next: [Roadmap](docs/ROADMAP.md).

## 📊 Measured

Everything on one machine with 4 cores and 16 GB, load generator included. The goals are from the plan below.

| What | Goal | Result | |
|---|---|---|---|
| 500 users at the same time | P99 under 500 ms, under 1% errors | P99 1.4 s, **no errors** | [Load test](docs/load-test.md) |
| Reconcile 1,000,000 transactions | 10,000 per second | 4,969 per second, 3 min 21 s, with 768 MB of heap | [Load test](docs/load-test.md) |
| Worker, Kafka broker, database, network or storage fails during imports | nothing lost, nothing doubled | 5 of 5 passed | [Chaos report](docs/chaos-report.md) |
| Suggestions of the language model, 200 cases | - | 97% right, finds 84% of the partners the rules cannot find | [AI evaluation](docs/ai-evaluation.md) |
| Security scan of the running system | - | 172 checks passed, no internal error in 18,700 requests | [Security tests](docs/security-tests.md) |
| Tests | 80% of the lines | 94% Java, 94% dashboard | `make test` |
| Changes to the matching code that a test notices | - | 89% of 292 | `make mutation` |

> The rest of this document is the original plan. Where it differs from the code, the code is right.

---

## 📑 Table of Contents

| Phase | Name | Focus | Duration |
|-------|------|-------|----------|
| **1** | [Requirements Analysis & Threat Modeling](#phase-1--requirements-analysis--threat-modeling) | Planning & Constraints | 1-2 weeks |
| **2** | [System Architecture & Design](#phase-2--system-architecture--design) | Blueprints & ADRs | 2-3 weeks |
| **3** | [Infrastructure Foundation](#phase-3--infrastructure-foundation-pre-implementation) | Terraform & Platform | 1-2 weeks |
| **4** | [Microservices Development](#phase-4--microservices-development-implementation) | Application Code | 4-6 weeks |
| **5** | [Distributed Quality Assurance](#phase-5--distributed-quality-assurance-testing) | Testing & Chaos | 2-3 weeks |
| **6** | [CI/CD & Deployment](#phase-6--cicd--deployment) | Pipelines & Rollout | 1-2 weeks |
| **7** | [Observability & Day-2 Operations](#phase-7--observability--day-2-operations) | Monitoring & FinOps | Ongoing |

```
┌─────────────────────────────────────────────────────────────────────────┐
│                         PROJECT LIFECYCLE                               │
├─────────────────────────────────────────────────────────────────────────┤
│                                                                         │
│  Phase 1       Phase 2       Phase 3       Phase 4                     │
│  ┌─────┐       ┌─────┐       ┌─────┐       ┌─────┐                    │
│  │PLAN │──────►│ARCH │──────►│INFRA│──────►│ DEV │                    │
│  │     │       │     │       │     │       │     │                    │
│  └─────┘       └─────┘       └─────┘       └──┬──┘                    │
│                                                │                       │
│                Phase 7       Phase 6       Phase 5                     │
│                ┌─────┐       ┌─────┐       ┌─────┐                    │
│                │ OPS │◄──────│CI/CD│◄──────│ QA  │◄───────────────────│
│                │     │       │     │       │     │                    │
│                └─────┘       └─────┘       └─────┘                    │
│                                                                         │
└─────────────────────────────────────────────────────────────────────────┘
```

---

## Phase 1 — Requirements Analysis & Threat Modeling

> **Objective:** Define the exact constraints, boundaries, and security perimeter of the system before any design or code is written.

### 1.1 Functional Requirements

| Requirement ID | Category | Description | Priority |
|----------------|----------|-------------|----------|
| **FR-001** | Ingestion | Accept batch files (CSV, XLSX, fixed-width) up to 50MB via REST API | P0 |
| **FR-002** | Ingestion | Externalize payloads to object storage (Claim-Check) and publish lightweight Kafka references | P0 |
| **FR-003** | Matching | Support exact-match, fuzzy-match, and configurable rule-based reconciliation algorithms | P0 |
| **FR-004** | Matching | Process 10,000 transactions per second sustained throughput | P0 |
| **FR-005** | Discrepancy | Detect, classify, and route unmatched transactions to resolution workflows | P0 |
| **FR-006** | Audit | Maintain immutable audit trail for every state transition (SOX compliance) | P0 |
| **FR-007** | Dashboard | Real-time reconciliation status via React frontend with WebSocket updates | P1 |
| **FR-008** | Reporting | Generate discrepancy reports with drill-down to individual transactions | P1 |
| **FR-009** | Multi-tenancy | Keycloak Organization-based tenant isolation with data partitioning | P1 |
| **FR-010** | Recovery | Resume interrupted batch processing from exact crash point (Temporal heartbeat) | P0 |

### 1.2 Non-Functional Requirements (NFRs)

| NFR | Target | Measurement | Rationale |
|-----|--------|-------------|-----------|
| **Throughput** | ≥ 10,000 TPS | `kafka_consumer_records_consumed_total` | Peak batch processing demand |
| **Latency P99** | < 500ms | `http_server_requests_seconds{quantile="0.99"}` | API Gateway response time |
| **Availability** | 99.9% (43 min/month downtime) | Prometheus uptime probe | Financial SLA requirement |
| **Data Durability** | Zero data loss | Kafka `acks=all` + `min.insync.replicas=2` | Financial regulatory mandate |
| **Recovery Time (RTO)** | < 15 minutes | Temporal workflow replay | Business continuity |
| **Recovery Point (RPO)** | 0 transactions lost | Transactional Outbox + WAL | Compliance requirement |
| **File Size Limit** | 50MB per batch | API Gateway `maxFileSize` | Memory pressure boundary |
| **Concurrent Users** | 500 simultaneous | k6 load test validation | Expected peak load |
| **Data Retention** | 7 years audit trail | PostgreSQL partitioning + S3 archival | SOX compliance |

### 1.3 STRIDE Threat Model

```mermaid
graph TB
    subgraph "Trust Boundary 1: External"
        CLIENT["🖥️ React SPA"]
        ATTACKER["🔴 External Attacker"]
    end

    subgraph "Trust Boundary 2: DMZ"
        GW["🛡️ Istio Ingress Gateway"]
        KC["🔐 Keycloak IAM"]
    end

    subgraph "Trust Boundary 3: Internal Mesh (mTLS)"
        API["📡 API Gateway"]
        KAFKA["📨 Kafka Broker"]
        TEMPORAL["⚙️ Temporal Server"]
        WORKER["👷 Reconciliation Worker"]
        DB["🗄️ PostgreSQL"]
        MINIO["📦 MinIO / S3"]
    end

    ATTACKER -->|"❌ Blocked by Istio"| GW
    CLIENT -->|"1. OIDC Login"| KC
    CLIENT -->|"2. Bearer JWT"| GW
    GW -->|"3. ext_authz → OPA"| API
    API -->|"4. Claim-Check upload"| MINIO
    API -->|"5. Event publish"| KAFKA
    KAFKA -->|"6. Consume"| WORKER
    WORKER -->|"7. Orchestrate"| TEMPORAL
    WORKER -->|"8. Read/Write"| DB
    WORKER -->|"9. Download file"| MINIO
```

#### Threat Analysis Per Component

| Component | Spoofing | Tampering | Repudiation | Info Disclosure | DoS | Elevation |
|-----------|----------|-----------|-------------|-----------------|-----|-----------|
| **API Gateway** | JWT validation + JWKS rotation | Request signing | Audit log every request | TLS 1.3 only | Rate limiting (100 req/s/client) | OPA deny-by-default |
| **Kafka Broker** | SASL/SCRAM authentication | Message checksums (CRC32) | Consumer offset tracking | Encryption at rest + in transit | Quota per client ID | ACL per topic |
| **PostgreSQL** | mTLS client certificates | Row-level checksums | WAL archiving | Column-level encryption (PII) | Connection pooling (HikariCP) | RBAC + row-level security |
| **MinIO/S3** | IRSA pod identity | Object versioning + locking | Access logging to CloudTrail | Server-side encryption (SSE-S3) | Request throttling | Bucket policies + IAM |
| **Temporal** | mTLS worker identity | Workflow history immutable | Event sourcing built-in | Namespace isolation | Worker rate limiting | Namespace-level RBAC |
| **Keycloak** | Brute force protection | Token signing (RS256) | Login event auditing | Token introspection only | Session limits per user | Role hierarchy enforcement |

### 1.4 Data Classification

| Classification | Examples | Storage | Encryption | Access Control |
|---------------|----------|---------|------------|----------------|
| **🔴 Restricted** | Bank account numbers, SSN | PostgreSQL (encrypted columns) | AES-256 at rest + TLS in transit | Role: `finops-admin` only |
| **🟠 Confidential** | Transaction amounts, vendor names | PostgreSQL + Kafka | TLS in transit | Role: `finops-analyst` |
| **🟡 Internal** | Reconciliation status, batch metadata | PostgreSQL + Redis | TLS in transit | Role: `finops-viewer` |
| **🟢 Public** | API documentation, health endpoints | Static files | None required | Anonymous |

### 1.5 Compliance Matrix

| Control | SOX Requirement | Implementation |
|---------|----------------|----------------|
| **Segregation of Duties** | No single user can both upload and approve | Keycloak roles: `uploader` vs `approver` (mutually exclusive) |
| **Audit Trail** | Every data modification must be logged | PostgreSQL triggers + immutable audit table with `created_by`, `action`, `before_state`, `after_state` |
| **Data Integrity** | Financial records cannot be silently modified | Transactional Outbox ensures DB + Kafka atomicity. Kafka `acks=all` |
| **Access Control** | Role-based access to financial data | Keycloak RBAC + OPA Rego policies + Istio `AuthorizationPolicy` |
| **Change Management** | All deployments must be traceable | Git commit SHA in Docker image tags, Jenkins audit logs |
| **Retention** | 7-year retention of financial records | PostgreSQL table partitioning (yearly) + S3 Glacier archival |

### 1.6 Phase 1 Deliverables

- [ ] Signed-off NFR document with exact SLA numbers
- [ ] STRIDE threat model diagram per component
- [ ] Data classification matrix with encryption specifications
- [ ] Compliance mapping (SOX controls → technical implementations)
- [ ] Capacity planning spreadsheet (TPS targets → infrastructure sizing)
- [ ] Keycloak role hierarchy definition (roles, scopes, permissions)

---

## Phase 2 — System Architecture & Design

> **Objective:** Translate requirements into a distributed architecture blueprint. No application code is written — only design artifacts, decision records, and schemas.

### 2.1 High-Level Design (HLD)

```mermaid
graph TB
    subgraph "External Layer"
        CLIENT["🖥️ React Dashboard<br/><i>Reconciliation Status</i>"]
        KC["🔐 Keycloak IAM<br/><i>OAuth2 / OIDC Provider</i>"]
    end

    subgraph "Edge Layer"
        ISTIO["🛡️ Istio Ingress Gateway<br/><i>TLS Termination + ext_authz</i>"]
        OPA["📏 OPA Sidecar<br/><i>Rego Policy Engine</i>"]
    end

    subgraph "Application Layer"
        GW["📡 Spring Boot API Gateway<br/><i>File Upload + Claim-Check</i>"]
        WORKER["👷 Reconciliation Worker<br/><i>Matching Engine + Temporal Activity</i>"]
        NOTIF["🔔 Notification Service<br/><i>WebSocket + Email Alerts</i>"]
    end

    subgraph "Platform Layer"
        KAFKA["📨 Apache Kafka (Strimzi)<br/><i>Event Backbone</i><br/>acks=all, ISR=2"]
        TEMPORAL["⚙️ Temporal.io Server<br/><i>Workflow Orchestration</i>"]
    end

    subgraph "Data Layer"
        PG["🗄️ PostgreSQL 16<br/><i>Financial Ledger + Outbox</i>"]
        MINIO["📦 MinIO / S3<br/><i>Batch File Storage</i>"]
        REDIS["⚡ Redis 7<br/><i>Hot Cache + Session</i>"]
    end

    CLIENT -->|"OIDC Login"| KC
    CLIENT -->|"Bearer JWT"| ISTIO
    ISTIO -->|"ext_authz"| OPA
    ISTIO -->|"Authorized"| GW
    GW -->|"1. Upload file"| MINIO
    GW -->|"2. Publish claim-check ref"| KAFKA
    GW -->|"3. Start workflow"| TEMPORAL
    TEMPORAL -->|"4. Schedule activity"| WORKER
    WORKER -->|"5. Download file"| MINIO
    WORKER -->|"6. Consume events"| KAFKA
    WORKER -->|"7. Read/Write ledger"| PG
    WORKER -->|"8. Cache results"| REDIS
    WORKER -->|"9. Notify"| NOTIF
    NOTIF -->|"WebSocket"| CLIENT
```

### 2.2 Architecture Decision Records (ADRs)

#### ADR-001: Claim-Check Pattern over Direct Kafka Payloads

| Field | Value |
|-------|-------|
| **Status** | Accepted |
| **Context** | Batch files can reach 50MB. Kafka's default `message.max.bytes` is 1MB. Increasing it causes broker memory pressure, GC pauses, and consumer rebalancing timeouts. |
| **Decision** | Upload files to MinIO/S3, publish a lightweight JSON reference (pre-signed URL + metadata) to Kafka. Workers download the file directly from object storage. |
| **Consequences** | ✅ Kafka messages stay < 1KB. ✅ No GC pressure on brokers. ✅ Files are independently retryable. ⚠️ Adds MinIO as a dependency. ⚠️ Requires pre-signed URL expiry management. |

```json
{
  "eventType": "BATCH_FILE_UPLOADED",
  "batchId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "claimCheck": {
    "bucket": "finops-ingestion",
    "objectKey": "batches/2026/02/22/f47ac10b.csv",
    "presignedUrl": "https://minio:9000/finops-ingestion/...",
    "expiresAt": "2026-02-22T10:00:00Z",
    "sizeBytes": 15728640,
    "checksum": "sha256:a1b2c3d4..."
  },
  "metadata": {
    "tenantId": "acme-corp",
    "uploadedBy": "user-123",
    "fileFormat": "CSV",
    "recordCount": 15432,
    "traceId": "abc123def456"
  }
}
```

#### ADR-002: Temporal.io over Camunda / Step Functions

| Field | Value |
|-------|-------|
| **Status** | Accepted |
| **Context** | Reconciliation workflows are long-running (minutes to hours), require crash recovery mid-stream, and must handle infinite-sized datasets via pagination. |
| **Decision** | Use Temporal.io for workflow orchestration. Its `heartbeat()` API allows workers to checkpoint progress. `ContinueAsNew()` prevents event history bloat for infinite datasets. |
| **Consequences** | ✅ Automatic crash recovery from exact heartbeat position. ✅ Native retry with exponential backoff. ✅ Visibility into workflow state via Temporal UI. ⚠️ Requires Temporal Server deployment (PostgreSQL-backed). ⚠️ Learning curve for event-sourced workflow model. |

#### ADR-003: PostgreSQL Transactional Outbox over Dual Writes

| Field | Value |
|-------|-------|
| **Status** | Accepted |
| **Context** | Writing to PostgreSQL AND publishing to Kafka in the same operation risks data inconsistency if either fails (dual-write problem). |
| **Decision** | Use the Transactional Outbox pattern: write the domain event to an `outbox_events` table in the same DB transaction as the business data. A relay service (Debezium or polling) publishes events to Kafka. |
| **Consequences** | ✅ Atomicity guaranteed by single DB transaction. ✅ Events are durable even if Kafka is temporarily down. ⚠️ Adds latency (polling interval or CDC lag). ⚠️ Outbox table must be pruned to prevent unbounded growth. |

#### ADR-004: Istio Service Mesh over Application-Level Security

| Field | Value |
|-------|-------|
| **Status** | Accepted |
| **Context** | Zero-trust requires all inter-service traffic to be encrypted and authenticated. Application-level TLS requires certificate management in every microservice. |
| **Decision** | Deploy Istio service mesh with strict mTLS mode. Use `ext_authz` filter to delegate authorization to OPA sidecar. |
| **Consequences** | ✅ Automatic mTLS between all pods (no application code changes). ✅ Centralized policy enforcement via OPA. ✅ Traffic observability (Kiali). ⚠️ Adds ~10ms latency per hop (Envoy proxy). ⚠️ Increases memory footprint (~50MB per sidecar). |

#### ADR-005: Kafka (Strimzi) over RabbitMQ / AWS SQS

| Field | Value |
|-------|-------|
| **Status** | Accepted |
| **Context** | The system requires ordered event processing, replay capability, and 10,000+ TPS throughput with zero data loss. |
| **Decision** | Use Apache Kafka managed by Strimzi Operator on Kubernetes. Configure `acks=all`, `min.insync.replicas=2`, and `enable.idempotence=true`. |
| **Consequences** | ✅ Log-based semantics enable event replay and audit. ✅ Partitioning enables horizontal scaling. ✅ Strimzi manages broker lifecycle on K8s. ⚠️ Higher operational complexity than managed SQS. ⚠️ Requires ZooKeeper or KRaft mode. |

### 2.3 Low-Level Design (LLD)

#### 2.3.1 PostgreSQL Schema

```sql
-- ═══════════════════════════════════════════════════════
-- FINANCIAL LEDGER
-- ═══════════════════════════════════════════════════════

CREATE TABLE reconciliation_batches (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id         VARCHAR(50) NOT NULL,
    status            VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    -- PENDING → PROCESSING → MATCHED → DISCREPANCY → RESOLVED
    file_reference    JSONB NOT NULL,          -- Claim-check pointer
    total_records     INTEGER NOT NULL,
    matched_count     INTEGER DEFAULT 0,
    discrepancy_count INTEGER DEFAULT 0,
    created_by        VARCHAR(100) NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at      TIMESTAMPTZ,
    CONSTRAINT chk_status CHECK (status IN
        ('PENDING','PROCESSING','MATCHED','DISCREPANCY','RESOLVED','FAILED'))
) PARTITION BY RANGE (created_at);

-- Yearly partitions for 7-year retention
CREATE TABLE reconciliation_batches_2026
    PARTITION OF reconciliation_batches
    FOR VALUES FROM ('2026-01-01') TO ('2027-01-01');

CREATE TABLE transactions (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    batch_id          UUID NOT NULL REFERENCES reconciliation_batches(id),
    tenant_id         VARCHAR(50) NOT NULL,
    transaction_ref   VARCHAR(100) NOT NULL,
    amount            NUMERIC(18,2) NOT NULL,
    currency          VARCHAR(3) NOT NULL DEFAULT 'USD',
    counterparty      VARCHAR(200),
    transaction_date  DATE NOT NULL,
    source_system     VARCHAR(50) NOT NULL,     -- 'ERP', 'BANK', 'PAYMENT_GATEWAY'
    match_status      VARCHAR(20) DEFAULT 'UNMATCHED',
    matched_with_id   UUID,
    match_confidence  NUMERIC(5,2),             -- 0.00 to 100.00
    raw_data          JSONB,                     -- Original record for audit
    created_at        TIMESTAMPTZ DEFAULT NOW(),
    CONSTRAINT chk_match_status CHECK (match_status IN
        ('UNMATCHED','MATCHED','PARTIAL','DISCREPANCY'))
);

-- ═══════════════════════════════════════════════════════
-- TRANSACTIONAL OUTBOX (Zero data loss guarantee)
-- ═══════════════════════════════════════════════════════

CREATE TABLE outbox_events (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type  VARCHAR(50) NOT NULL,        -- 'BATCH', 'TRANSACTION'
    aggregate_id    UUID NOT NULL,
    event_type      VARCHAR(100) NOT NULL,        -- 'BatchCreated', 'TransactionMatched'
    payload         JSONB NOT NULL,
    created_at      TIMESTAMPTZ DEFAULT NOW(),
    published_at    TIMESTAMPTZ,
    published       BOOLEAN DEFAULT FALSE
);

-- Polling relay uses this index + FOR UPDATE SKIP LOCKED
CREATE INDEX idx_outbox_unpublished
    ON outbox_events (created_at)
    WHERE published = FALSE;

-- ═══════════════════════════════════════════════════════
-- IMMUTABLE AUDIT TRAIL (SOX Compliance)
-- ═══════════════════════════════════════════════════════

CREATE TABLE audit_log (
    id              BIGSERIAL PRIMARY KEY,
    entity_type     VARCHAR(50) NOT NULL,
    entity_id       UUID NOT NULL,
    action          VARCHAR(20) NOT NULL,        -- 'CREATE','UPDATE','DELETE','MATCH'
    actor           VARCHAR(100) NOT NULL,
    before_state    JSONB,
    after_state     JSONB,
    ip_address      INET,
    trace_id        VARCHAR(32),
    created_at      TIMESTAMPTZ DEFAULT NOW()
);

-- This table is INSERT-ONLY — no UPDATE or DELETE allowed
REVOKE UPDATE, DELETE ON audit_log FROM finops_app_user;
```

#### 2.3.2 Kafka Topic Architecture

| Topic Name | Partitions | Replication | Retention | Cleanup | Purpose |
|-----------|-----------|-------------|-----------|---------|---------|
| `finops.ingestion.batch-uploaded` | 12 | 3 | 7 days | delete | New batch file notifications |
| `finops.reconciliation.commands` | 12 | 3 | 3 days | delete | Worker commands (start, pause, resume) |
| `finops.reconciliation.results` | 12 | 3 | 30 days | delete | Match/discrepancy results |
| `finops.audit.events` | 6 | 3 | 365 days | delete | Compliance audit events |
| `finops.notifications` | 3 | 3 | 1 day | delete | User notification events |
| `finops.dlq.*` | 3 | 3 | 30 days | compact | Dead letter queues (per source topic) |

**Producer Configuration (Zero Data Loss):**

```yaml
spring:
  kafka:
    producer:
      acks: all                        # Wait for ALL replicas
      retries: 2147483647              # Infinite retries
      enable-idempotence: true         # Exactly-once semantics
      max-in-flight-requests-per-connection: 5  # EOS limit
      properties:
        delivery.timeout.ms: 120000    # 2 min max delivery time
        linger.ms: 5                   # Micro-batch for throughput
        batch.size: 32768              # 32KB batches
```

**Consumer Configuration (Guaranteed Processing):**

```yaml
spring:
  kafka:
    consumer:
      auto-offset-reset: earliest
      enable-auto-commit: false        # Manual commit after processing
      isolation-level: read_committed  # Only read committed messages
      max-poll-records: 500            # Batch size per poll
      properties:
        session.timeout.ms: 45000
        heartbeat.interval.ms: 15000
        max.poll.interval.ms: 300000   # 5 min max processing time
```

#### 2.3.3 Service Decomposition

| Service | Port | Responsibility | Dependencies | Domain Events |
|---------|------|---------------|-------------|---------------|
| **api-gateway** | 8080 | File upload, Claim-Check, routing | MinIO, Kafka | `BatchUploaded` |
| **reconciliation-worker** | 8081 | Matching engine, Temporal activities | Kafka, PostgreSQL, MinIO, Temporal | `TransactionMatched`, `DiscrepancyDetected` |
| **notification-service** | 8082 | WebSocket push, email alerts | Kafka, Redis | — |
| **audit-service** | 8083 | Immutable event logging | Kafka, PostgreSQL | — |
| **temporal-server** | 7233 | Workflow orchestration | PostgreSQL | — |

### 2.4 Phase 2 Deliverables

- [ ] HLD diagram approved by all stakeholders
- [ ] All 5 ADRs reviewed and accepted
- [ ] PostgreSQL schema reviewed (tables, indexes, constraints, partitioning)
- [ ] Kafka topic configuration validated (partitions, replication, retention)
- [ ] Service decomposition and API contracts documented
- [ ] Claim-Check event schema finalized (JSON structure)

---

## Phase 3 — Infrastructure Foundation (Pre-Implementation)

> **Objective:** Provision all platform dependencies before writing application code. The infrastructure must be running, tested, and accessible before Phase 4 begins.

### 3.1 Terraform Module Dependency Graph

```mermaid
graph TD
    VPC["🌐 VPC Module<br/><i>Subnets, Security Groups, NAT</i>"]
    EKS["☸️ EKS Module<br/><i>Cluster, Node Groups, IRSA</i>"]
    RDS["🗄️ RDS Module<br/><i>PostgreSQL 16, Parameter Groups</i>"]
    REDIS["⚡ Redis Module<br/><i>ElastiCache, Subnet Groups</i>"]
    MSK["📨 MSK Module<br/><i>Kafka Brokers, Configuration</i>"]
    S3["📦 S3 Module<br/><i>MinIO-compatible Buckets</i>"]
    KC["🔐 Keycloak Module<br/><i>Realm, Clients, Roles</i>"]

    VPC --> EKS
    VPC --> RDS
    VPC --> REDIS
    VPC --> MSK
    EKS --> KC
    EKS --> S3
```

```
terraform/
├── modules/
│   ├── vpc/                  # VPC, 3 public + 3 private subnets
│   │   ├── main.tf           # VPC, Internet GW, NAT GW
│   │   ├── subnets.tf        # AZ-distributed subnets
│   │   ├── security_groups.tf
│   │   ├── variables.tf
│   │   └── outputs.tf        # vpc_id, subnet_ids, sg_ids
│   ├── eks/
│   │   ├── main.tf           # EKS cluster + managed node groups
│   │   ├── irsa.tf           # IAM Roles for Service Accounts
│   │   ├── addons.tf         # VPC CNI, CoreDNS, EBS CSI
│   │   └── outputs.tf        # cluster_endpoint, oidc_provider_arn
│   ├── rds/
│   │   ├── main.tf           # db.t3.small, PostgreSQL 16
│   │   ├── parameter_group.tf # Tuned for OLTP workloads
│   │   └── outputs.tf        # endpoint, port, credentials_secret_arn
│   ├── redis/
│   │   ├── main.tf           # cache.t3.micro, Redis 7
│   │   └── outputs.tf
│   ├── kafka/
│   │   └── strimzi.tf        # Strimzi Operator + KafkaCluster CRD
│   └── s3/
│       ├── main.tf           # Buckets with versioning + lifecycle
│       └── policies.tf       # Bucket policies for IRSA access
├── environments/
│   ├── dev/
│   │   ├── main.tf           # Module instantiation
│   │   ├── variables.tf
│   │   ├── terraform.tfvars  # dev-specific values
│   │   └── backend.tf        # S3 state + native locking
│   └── prod/
└── tests/
    └── unit.tftest.hcl       # Terraform native mocks
```

### 3.2 Strimzi Kafka Configuration

```yaml
# Strimzi KafkaCluster CRD — Zero Data Loss Configuration
apiVersion: kafka.strimzi.io/v1beta2
kind: Kafka
metadata:
  name: finops-kafka
  namespace: finops
spec:
  kafka:
    version: 3.7.0
    replicas: 3
    listeners:
      - name: plain
        port: 9092
        type: internal
        tls: false
      - name: tls
        port: 9093
        type: internal
        tls: true
    config:
      # ═══ ZERO DATA LOSS SETTINGS ═══
      default.replication.factor: 3
      min.insync.replicas: 2
      unclean.leader.election.enable: false
      # ═══ PERFORMANCE TUNING ═══
      num.partitions: 12
      log.retention.hours: 168          # 7 days default
      log.segment.bytes: 1073741824     # 1GB segments
      compression.type: lz4
    storage:
      type: persistent-claim
      size: 50Gi
      class: gp3
  zookeeper:
    replicas: 3
    storage:
      type: persistent-claim
      size: 10Gi
      class: gp3
```

### 3.3 Keycloak Realm Configuration

| Setting | Value | Purpose |
|---------|-------|---------|
| **Realm** | `finops` | Isolated tenant namespace |
| **Client** | `finops-api` (confidential) | Backend service authentication |
| **Client** | `finops-dashboard` (public) | React SPA with PKCE |
| **Token Lifespan** | Access: 5 min, Refresh: 30 min | Short-lived for security |
| **Password Policy** | `length(8) specialChars(1) upperCase(1) digits(1)` | Compliance requirement |

**Role Hierarchy:**

```
finops-admin
├── finops-analyst        (can view + match + resolve)
│   ├── finops-viewer     (read-only access)
│   └── finops-uploader   (can upload batch files)
└── finops-auditor        (read-only + audit log access)
```

**OPA Rego Policy Example:**

```rego
# policy/authz.rego — Deny by default, allow by exception
package finops.authz

default allow = false

# Only analysts can trigger reconciliation
allow {
    input.method == "POST"
    input.path == ["api", "v1", "reconciliation", "start"]
    "finops-analyst" in input.roles
}

# Only admins can delete batches
allow {
    input.method == "DELETE"
    startswith(input.path[0], "api")
    "finops-admin" in input.roles
}

# Viewers can only GET
allow {
    input.method == "GET"
    "finops-viewer" in input.roles
}
```

### 3.4 MinIO Bucket Architecture

| Bucket | Versioning | Lifecycle | Access |
|--------|------------|-----------|--------|
| `finops-ingestion` | Enabled | 30d transition to Glacier, 365d expire | `api-gateway` (write), `reconciliation-worker` (read) |
| `finops-reports` | Enabled | 90d expire | `reconciliation-worker` (write), `dashboard` (read) |
| `finops-archive` | Enabled | 7-year retention (compliance) | `audit-service` (write), `finops-auditor` (read) |

### 3.5 Kubernetes Namespace Strategy

| Namespace | Services | Network Policy |
|-----------|----------|---------------|
| `finops` | API Gateway, Workers, Notification | Deny-all + explicit allow rules |
| `finops-platform` | Temporal Server, Kafka (Strimzi) | Allow from `finops` namespace only |
| `finops-data` | PostgreSQL, Redis, MinIO | Allow from `finops` namespace only |
| `finops-security` | Keycloak, OPA | Allow from Istio ingress only |
| `finops-monitoring` | Prometheus, Grafana, Jaeger, OTel Collector | Allow from all (read-only metrics) |

### 3.6 Phase 3 Deliverables

- [ ] `terraform apply` succeeds for dev environment with all modules
- [ ] Strimzi Kafka cluster running with 3 brokers, topics created
- [ ] Keycloak realm configured with clients, roles, and policies
- [ ] MinIO buckets created with versioning and lifecycle policies
- [ ] Kubernetes namespaces created with NetworkPolicies applied
- [ ] Istio mesh installed with strict mTLS enabled
- [ ] Temporal Server deployed and accessible via UI (port 8088)
- [ ] All infrastructure validated with `terraform test` (native mocks)

---

## Phase 4 — Microservices Development (Implementation)

> **Objective:** With the architecture approved and infrastructure running, build the application code. Every service must follow the patterns defined in Phase 2.

### 4.1 Service Development Order

```
┌──────────────────────────────────────────────────────────────────┐
│  Step 1: api-gateway (ingestion + claim-check)                   │
│  └─ Can be tested independently with MinIO + Kafka               │
├──────────────────────────────────────────────────────────────────┤
│  Step 2: reconciliation-worker (matching engine)                 │
│  └─ Depends on: api-gateway events, Temporal, PostgreSQL         │
├──────────────────────────────────────────────────────────────────┤
│  Step 3: audit-service (immutable logging)                       │
│  └─ Depends on: Kafka audit topic                                │
├──────────────────────────────────────────────────────────────────┤
│  Step 4: notification-service (WebSocket + alerts)               │
│  └─ Depends on: Kafka notification topic, Redis                  │
├──────────────────────────────────────────────────────────────────┤
│  Step 5: React dashboard (frontend)                              │
│  └─ Depends on: all backend APIs running                         │
└──────────────────────────────────────────────────────────────────┘
```

### 4.2 Temporal Workflow Implementation

```java
// ═══════════════════════════════════════════════════════
// WORKFLOW INTERFACE — Defines the reconciliation contract
// ═══════════════════════════════════════════════════════
@WorkflowInterface
public interface ReconciliationWorkflow {

    @WorkflowMethod
    ReconciliationResult reconcileBatch(BatchRequest request);

    @SignalMethod
    void pause();

    @SignalMethod
    void resume();

    @QueryMethod
    ReconciliationProgress getProgress();
}

// ═══════════════════════════════════════════════════════
// WORKFLOW IMPLEMENTATION — Crash-resilient orchestration
// ═══════════════════════════════════════════════════════
public class ReconciliationWorkflowImpl implements ReconciliationWorkflow {

    private final ReconciliationActivities activities =
        Workflow.newActivityStub(ReconciliationActivities.class,
            ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofMinutes(30))
                .setHeartbeatTimeout(Duration.ofSeconds(30))
                .setRetryOptions(RetryOptions.newBuilder()
                    .setMaximumAttempts(5)
                    .setBackoffCoefficient(2.0)
                    .build())
                .build());

    private boolean paused = false;
    private int processedCount = 0;

    @Override
    public ReconciliationResult reconcileBatch(BatchRequest request) {
        // 1. Download file from MinIO via Claim-Check
        FileContent file = activities.downloadBatchFile(request.getClaimCheck());

        // 2. Process in chunks with heartbeat checkpointing
        List<TransactionChunk> chunks = activities.parseFile(file);

        for (int i = 0; i < chunks.size(); i++) {
            // Pause/resume support via signals
            Workflow.await(() -> !paused);

            // Heartbeat: if pod crashes, Temporal restarts from here
            activities.processChunk(chunks.get(i), i);
            processedCount = (i + 1) * chunks.get(i).size();

            // ContinueAsNew for infinite datasets (prevents history bloat)
            if (Workflow.getInfo().getHistoryLength() > 10_000) {
                Workflow.continueAsNew(request.withOffset(i + 1));
            }
        }

        // 3. Generate results and publish to Kafka
        return activities.generateResults(request.getBatchId());
    }
}
```

### 4.3 Transactional Outbox Implementation

```java
// ═══════════════════════════════════════════════════════
// SINGLE ATOMIC TRANSACTION: Business data + Event
// ═══════════════════════════════════════════════════════
@Service
@RequiredArgsConstructor
public class ReconciliationService {

    private final TransactionRepository txRepo;
    private final OutboxRepository outboxRepo;

    @Transactional  // SINGLE DB TRANSACTION
    public void matchTransaction(UUID txId, UUID matchedWithId, BigDecimal confidence) {
        // 1. Update business data
        Transaction tx = txRepo.findById(txId).orElseThrow();
        tx.setMatchStatus("MATCHED");
        tx.setMatchedWithId(matchedWithId);
        tx.setMatchConfidence(confidence);
        txRepo.save(tx);

        // 2. Write event to outbox (SAME transaction)
        OutboxEvent event = OutboxEvent.builder()
            .aggregateType("TRANSACTION")
            .aggregateId(txId)
            .eventType("TransactionMatched")
            .payload(Map.of(
                "transactionId", txId,
                "matchedWith", matchedWithId,
                "confidence", confidence,
                "timestamp", Instant.now()
            ))
            .build();
        outboxRepo.save(event);
        // If the DB transaction commits, BOTH the update AND the event are persisted.
        // If it rolls back, NEITHER is persisted. Zero inconsistency.
    }
}

// ═══════════════════════════════════════════════════════
// OUTBOX RELAY — Polls and publishes to Kafka
// ═══════════════════════════════════════════════════════
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    private final OutboxRepository outboxRepo;
    private final KafkaTemplate<String, String> kafka;

    @Scheduled(fixedRate = 100)  // 100ms polling
    @Transactional
    public void publishPendingEvents() {
        // FOR UPDATE SKIP LOCKED prevents duplicate publishing
        List<OutboxEvent> events = outboxRepo
            .findUnpublishedForUpdateSkipLocked(100);

        for (OutboxEvent event : events) {
            kafka.send(
                "finops.reconciliation.results",
                event.getAggregateId().toString(),
                objectMapper.writeValueAsString(event.getPayload())
            );
            event.setPublished(true);
            event.setPublishedAt(Instant.now());
        }
    }
}
```

### 4.4 Claim-Check Ingestion Flow

```java
@RestController
@RequestMapping("/api/v1/batches")
public class BatchIngestionController {

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<BatchResponse> uploadBatch(
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal JwtAuthenticationToken jwt) {

        // 1. Validate file (size, format, content)
        validateFile(file);

        // 2. Upload to MinIO (Claim-Check: externalize the payload)
        String objectKey = String.format("batches/%s/%s/%s",
            LocalDate.now(), UUID.randomUUID(), file.getOriginalFilename());

        minioClient.putObject(PutObjectArgs.builder()
            .bucket("finops-ingestion")
            .object(objectKey)
            .stream(file.getInputStream(), file.getSize(), -1)
            .contentType(file.getContentType())
            .build());

        // 3. Generate pre-signed URL (valid 1 hour)
        String presignedUrl = minioClient.getPresignedObjectUrl(
            GetPresignedObjectUrlArgs.builder()
                .bucket("finops-ingestion")
                .object(objectKey)
                .expiry(1, TimeUnit.HOURS)
                .method(Method.GET)
                .build());

        // 4. Publish lightweight reference to Kafka (NOT the file)
        ClaimCheckEvent event = ClaimCheckEvent.builder()
            .batchId(UUID.randomUUID())
            .bucket("finops-ingestion")
            .objectKey(objectKey)
            .presignedUrl(presignedUrl)
            .sizeBytes(file.getSize())
            .tenantId(jwt.getToken().getClaimAsString("tenant_id"))
            .build();

        kafkaTemplate.send("finops.ingestion.batch-uploaded",
            event.getBatchId().toString(),
            objectMapper.writeValueAsString(event));

        return ResponseEntity.accepted().body(
            new BatchResponse(event.getBatchId(), "PROCESSING"));
    }
}
```

### 4.5 Error Handling Strategy

| Error Type | Example | Strategy | DLQ? |
|-----------|---------|----------|------|
| **Transient** | DB connection timeout, Kafka broker unavailable | Retry with exponential backoff (max 5 attempts) | After max retries |
| **Poison Pill** | Corrupted CSV file, invalid JSON | Skip + send to DLQ immediately | ✅ Yes |
| **Business Logic** | Duplicate transaction, amount mismatch | Route to discrepancy resolution workflow | No (tracked in DB) |
| **Fatal** | Schema migration failure, out of disk | Alert + halt processing | No (manual intervention) |

**Dead Letter Queue Enrichment:**

```json
{
  "originalTopic": "finops.ingestion.batch-uploaded",
  "originalPartition": 3,
  "originalOffset": 1542890,
  "failureReason": "CSV_PARSE_ERROR",
  "failureMessage": "Unexpected column count at row 1543: expected 12, got 11",
  "retryCount": 5,
  "firstFailureAt": "2026-02-22T08:30:00Z",
  "lastFailureAt": "2026-02-22T08:35:00Z",
  "traceId": "abc123def456",
  "originalPayload": { ... }
}
```

### 4.6 Phase 4 Deliverables

- [ ] API Gateway with Claim-Check upload + Kafka publishing
- [ ] Reconciliation Worker with Temporal workflow + heartbeat + ContinueAsNew
- [ ] Transactional Outbox with FOR UPDATE SKIP LOCKED relay
- [ ] Audit Service consuming events and writing immutable audit log
- [ ] Notification Service with WebSocket push to React dashboard
- [ ] Global exception handling with standardized error codes
- [ ] DLQ enrichment for all Kafka consumers
- [ ] Idempotency keys for all financial write operations

---

## Phase 5 — Distributed Quality Assurance (Testing)

> **Objective:** Prove the system works under normal conditions, failure conditions, and attack conditions. Standard unit tests are necessary but insufficient for distributed systems.

### 5.1 Test Pyramid for Distributed Systems

```
                    ┌───────────┐
                    │   E2E     │  5%   — Full system (k6, Cypress)
                    │   Tests   │
                ┌───┴───────────┴───┐
                │   Contract Tests  │  10%  — API compatibility (Pact)
                │                   │
            ┌───┴───────────────────┴───┐
            │   Integration Tests       │  25%  — Testcontainers
            │   (Real DB, Kafka, MinIO) │
        ┌───┴───────────────────────────┴───┐
        │       Unit Tests                  │  60%  — JUnit 5 + Mockito
        │       (Business logic only)       │
        └───────────────────────────────────┘
```

### 5.2 Testcontainers Integration Tests

```java
@SpringBootTest
@Testcontainers
class ReconciliationWorkerIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>("postgres:16-alpine")
            .withInitScript("schema/init.sql");

    @Container
    static KafkaContainer kafka =
        new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.6.0"));

    @Container
    static GenericContainer<?> minio =
        new GenericContainer<>("minio/minio:latest")
            .withExposedPorts(9000)
            .withEnv("MINIO_ROOT_USER", "minioadmin")
            .withEnv("MINIO_ROOT_PASSWORD", "minioadmin")
            .withCommand("server /data");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("minio.endpoint",
            () -> "http://localhost:" + minio.getFirstMappedPort());
    }

    @Test
    void shouldMatchTransactionsFromBatchFile() {
        // 1. Upload test CSV to MinIO
        // 2. Publish claim-check event to Kafka
        // 3. Assert worker consumes event, downloads file, matches transactions
        // 4. Verify PostgreSQL contains matched records
        // 5. Verify outbox event was created
    }

    @Test
    void shouldSendToDeadLetterQueueOnCorruptedFile() {
        // 1. Upload corrupted CSV to MinIO
        // 2. Publish claim-check event
        // 3. Assert DLQ topic receives enriched error message
    }
}
```

### 5.3 Chaos Engineering Scenarios

| Scenario | Tool | Expected Behavior | Validation |
|----------|------|-------------------|------------|
| **Kill Temporal Worker mid-batch** | `kubectl delete pod worker-xxx` | Workflow resumes from last heartbeat position | No duplicate transactions in DB |
| **Kafka broker failure (1 of 3)** | Strimzi rolling restart | Producers retry, consumers rebalance, zero data loss | All messages delivered, consumer lag returns to 0 |
| **PostgreSQL failover** | RDS Multi-AZ switchover | HikariCP reconnects within `connectionTimeout`, outbox relay resumes | No orphaned outbox events |
| **Network partition (Istio fault injection)** | `VirtualService` with delay/abort | Circuit breaker opens, fails fast, recovers in HALF_OPEN | Resilience4j metrics show state transitions |
| **MinIO disk full** | Reduce PV size | Upload returns 507, batch marked FAILED, user notified | Alert fires, no data corruption |

### 5.4 Security Validation Tests

| Test Case | Method | Expected Result |
|-----------|--------|-----------------|
| Expired JWT token | Send request with expired `exp` claim | `401 Unauthorized` |
| Missing role | Analyst calls admin-only endpoint | `403 Forbidden` (OPA denies) |
| Cross-tenant access | Tenant A queries Tenant B's batches | `403 Forbidden` (row-level security) |
| mTLS bypass | Pod without Istio sidecar calls service | Connection refused (strict mode) |
| SQL injection | `transaction_ref = "'; DROP TABLE--"` | Parameterized query, no effect |
| Oversized file | Upload 100MB file (limit: 50MB) | `413 Payload Too Large` |

### 5.5 Load Testing (k6)

```javascript
// k6-scripts/reconciliation-load.js
import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
  stages: [
    { duration: '2m', target: 100 },    // Ramp to 100 users
    { duration: '5m', target: 500 },    // Peak load
    { duration: '2m', target: 0 },      // Ramp down
  ],
  thresholds: {
    http_req_duration: ['p(99)<500'],    // P99 < 500ms
    http_req_failed: ['rate<0.01'],      // Error rate < 1%
  },
};

export default function () {
  const res = http.get('https://api.finops.dev/api/v1/batches', {
    headers: { Authorization: `Bearer ${__ENV.TOKEN}` },
  });
  check(res, { 'status 200': (r) => r.status === 200 });
  sleep(1);
}
```

### 5.6 Phase 5 Deliverables

- [ ] ≥ 80% code coverage with JUnit 5 unit tests
- [ ] Testcontainers integration tests for all Kafka consumer flows
- [ ] All 5 chaos engineering scenarios executed and documented
- [ ] Security validation test suite passing (6 test cases)
- [ ] k6 load test proving P99 < 500ms at 500 concurrent users
- [ ] Pact contract tests between API Gateway and workers

---

## Phase 6 — CI/CD & Deployment

> **Objective:** Automate the build, test, security scan, and deployment pipeline. The system must be deployable with zero downtime using a single `git push`.

### 6.1 Multi-Stage Docker Build (CDS Optimized)

```dockerfile
# ═══════════════════════════════════════════════════════
# Stage 1: BUILD — Compile with Maven
# ═══════════════════════════════════════════════════════
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /app
COPY mvnw pom.xml .mvn/ ./
RUN ./mvnw dependency:go-offline -B
COPY src/ ./src/
RUN ./mvnw clean package -DskipTests -B

# ═══════════════════════════════════════════════════════
# Stage 2: OPTIMIZE — Generate CDS Archive (30% faster startup)
# ═══════════════════════════════════════════════════════
FROM eclipse-temurin:21-jre-alpine AS optimizer
WORKDIR /app
COPY --from=builder /app/target/*.jar app.jar
RUN java -XX:ArchiveClassesAtExit=application.jsa \
    -Dspring.context.exit=onRefresh -jar app.jar || true

# ═══════════════════════════════════════════════════════
# Stage 3: RUNTIME — Minimal, hardened production image (~200MB)
# ═══════════════════════════════════════════════════════
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S finops && adduser -S -G finops finops
COPY --from=optimizer /app/app.jar .
COPY --from=optimizer /app/application.jsa .
USER finops
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=10s --start-period=60s \
  CMD wget -qO- http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:SharedArchiveFile=application.jsa", \
  "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
```

### 6.2 Jenkins Pipeline Stages

```
┌──────────┐  ┌──────────┐  ┌──────────┐  ┌──────────┐  ┌──────────┐
│ Validate │──│   Test   │──│  Build   │──│ Security │──│   Push   │
│ Lint     │  │ Unit+Int │  │  Docker  │  │ Trivy    │  │ ECR/GHCR │
│ Hadolint │  │ Testcont.│  │ CDS 3stg │  │ Semgrep  │  │ SHA→tag  │
└──────────┘  └──────────┘  └──────────┘  └──────────┘  └──────────┘
                                                              │
┌──────────┐  ┌──────────┐  ┌──────────┐  ┌──────────┐       │
│ Monitor  │──│  Deploy  │──│  Smoke   │──│  Deploy  │───────┘
│ Verify   │  │   Prod   │  │  Tests   │  │ Staging  │
│ SLOs     │  │  Manual  │  │  Health  │  │  Auto    │
└──────────┘  └──────────┘  └──────────┘  └──────────┘
```

```groovy
// Jenkinsfile (Declarative)
pipeline {
    agent any
    environment {
        IMAGE = "finops/reconciliation-worker"
        TAG   = "${env.GIT_COMMIT.take(7)}"
    }
    stages {
        stage('Validate') {
            steps {
                sh 'mvn validate'
                sh 'hadolint Dockerfile'
            }
        }
        stage('Test') {
            steps {
                sh 'mvn test'              // Unit + Testcontainers
            }
            post {
                always { junit '**/target/surefire-reports/*.xml' }
            }
        }
        stage('Build') {
            steps {
                sh "docker build --tag ${IMAGE}:${TAG} ."
            }
        }
        stage('Security') {
            parallel {
                stage('Trivy') {
                    steps {
                        sh "trivy image --exit-code 1 --severity CRITICAL ${IMAGE}:${TAG}"
                    }
                }
                stage('Semgrep') {
                    steps {
                        sh 'semgrep --config=auto --severity=ERROR .'
                    }
                }
            }
        }
        stage('Push') {
            steps {
                sh "docker tag ${IMAGE}:${TAG} ${IMAGE}:latest"
                sh "docker push ${IMAGE}:${TAG}"
                sh "docker push ${IMAGE}:latest"
            }
        }
        stage('Deploy Staging') {
            steps {
                sh "kubectl set image deployment/reconciliation-worker reconciliation-worker=${IMAGE}:${TAG} -n finops-staging"
                sh "kubectl rollout status deployment/reconciliation-worker -n finops-staging --timeout=300s"
            }
        }
        stage('Deploy Production') {
            input { message "Approve production deployment?" }
            steps {
                sh "kubectl set image deployment/reconciliation-worker reconciliation-worker=${IMAGE}:${TAG} -n finops"
                sh "kubectl rollout status deployment/reconciliation-worker -n finops --timeout=300s"
            }
        }
    }
}
```

### 6.3 Deployment Strategies

| Strategy | Downtime | Rollback Speed | Risk | Use Case |
|----------|----------|---------------|------|----------|
| **Rolling Update** | Zero | ~30s | Medium | Default for stateless services ✅ |
| **Blue-Green** | Zero | Instant (swap) | Low | Database migrations |
| **Canary** | Zero | Instant (scale down) | Lowest | High-risk financial changes |
| **Recreate** | Yes | Manual | High | StatefulSets (Kafka, PostgreSQL) |

**Rolling Update Configuration:**

```yaml
strategy:
  type: RollingUpdate
  rollingUpdate:
    maxSurge: 1              # At most 1 extra pod during update
    maxUnavailable: 0        # Never reduce below desired count
```

### 6.4 Rollback Procedure

```powershell
# 1. Check deployment history
kubectl rollout history deployment/reconciliation-worker -n finops

# 2. Rollback to previous version
kubectl rollout undo deployment/reconciliation-worker -n finops

# 3. Rollback to specific revision
kubectl rollout undo deployment/reconciliation-worker -n finops --to-revision=3

# 4. Verify rollback
kubectl rollout status deployment/reconciliation-worker -n finops
kubectl get pods -n finops -l app=reconciliation-worker
```

### 6.5 Environment Promotion Flow

```
┌─────────────┐     ┌─────────────┐     ┌─────────────┐
│     DEV     │────►│   STAGING   │────►│ PRODUCTION  │
│ Auto-deploy │     │ Auto-deploy │     │ Manual gate │
│ :abc123     │     │ :abc123     │     │ :abc123     │
├─────────────┤     ├─────────────┤     ├─────────────┤
│ Kind/Docker │     │ EKS (shared)│     │ EKS (dedicated)│
│ 1 replica   │     │ 2 replicas  │     │ 3 replicas  │
│ No TLS      │     │ Staging TLS │     │ ACM TLS     │
│ Docker PG   │     │ RDS shared  │     │ RDS dedicated│
└─────────────┘     └─────────────┘     └─────────────┘
```

### 6.6 Phase 6 Deliverables

- [ ] Multi-stage CDS Dockerfile for all Java services
- [ ] Jenkins pipeline with 9 stages (validate → monitor)
- [ ] Trivy + Semgrep security scanning integrated
- [ ] Rolling update strategy with `maxUnavailable: 0`
- [ ] Rollback procedure documented and tested
- [ ] Environment promotion: dev → staging (auto) → prod (manual gate)
- [ ] Docker image tagging: commit SHA + `:latest` after all checks pass

---

## Phase 7 — Observability & Day-2 Operations

> **Objective:** Once the system is live, establish comprehensive monitoring, alerting, and cost optimization to maintain the health of the distributed mesh.

### 7.1 OpenTelemetry Auto-Instrumentation

```yaml
# Spring Boot application.yml
management:
  tracing:
    sampling:
      probability: 1.0             # 100% in dev, tail-sampled in prod
  otlp:
    tracing:
      endpoint: http://otel-collector:4318/v1/traces
    metrics:
      endpoint: http://otel-collector:4318/v1/metrics

  endpoints:
    web:
      exposure:
        include: health,prometheus,info
  metrics:
    tags:
      application: ${spring.application.name}
      environment: ${ENVIRONMENT:dev}
```

### 7.2 W3C Trace Context in Kafka Headers

```java
// Inject trace context into Kafka message headers
@Component
public class TracingKafkaProducerInterceptor implements ProducerInterceptor<String, String> {

    @Override
    public ProducerRecord<String, String> onSend(ProducerRecord<String, String> record) {
        Span currentSpan = Span.current();
        SpanContext ctx = currentSpan.getSpanContext();

        // W3C Trace Context headers
        record.headers().add("traceparent",
            String.format("00-%s-%s-01", ctx.getTraceId(), ctx.getSpanId())
                .getBytes(StandardCharsets.UTF_8));

        return record;
    }
}
```

```
Trace Journey:
React SPA → Istio Gateway → API Gateway → Kafka → Worker → Temporal → PostgreSQL
    │              │              │           │         │          │           │
    └──── traceparent: 00-{traceId}-{spanId}-01 propagated through ALL hops ──┘
```

> **Result:** A single trace ID follows a financial payload through **7 distributed components**. Visible in Jaeger as a single waterfall diagram.

### 7.3 SLI / SLO / SLA Definitions

| SLI (What You Measure) | SLO (Internal Target) | SLA (External Contract) |
|------------------------|-----------------------|------------------------|
| `(successful_requests / total_requests) × 100%` | **Availability: 99.9%** (43 min downtime/month) | 99.5% (promised to client) |
| `histogram_quantile(0.99, http_server_requests_seconds_bucket)` | **Latency P99: < 500ms** | P99 < 1s |
| `(5xx_responses / total_responses) × 100%` | **Error Rate: < 0.1%** | < 1% |
| `kafka_consumer_lag_sum` | **Consumer Lag: < 1000** | Not externalized |
| `temporal_workflow_failed_total / temporal_workflow_completed_total` | **Workflow Success: > 99.5%** | > 99% |

**Error Budget:**

```yaml
# SLO = 99.9% availability per month
total_minutes_per_month: 43200       # 30 days
error_budget_minutes: 43             # (100% - 99.9%) × 43200
# If 30 minutes burned → 13 minutes remaining
# If budget exhausted → FREEZE all deployments until next month
```

### 7.4 Grafana Dashboard Specifications

| Dashboard | ID | Metrics |
|-----------|----|---------
| **Spring Boot 3.x Statistics** | 19004 | HTTP requests, response times, error rates |
| **JVM Micrometer** | 405 | Heap usage, GC pauses, thread count |
| **Kafka Consumer Lag** | Custom | Consumer group lag per partition |
| **Temporal Workflows** | Custom | Active/failed/completed workflows, latency |
| **PostgreSQL** | 9628 | Active connections, query duration, cache hit ratio |

### 7.5 Alerting & Escalation Matrix

| Alert | Severity | Threshold | Notification | Escalation |
|-------|----------|-----------|--------------|------------|
| `HighErrorRate` | 🔴 Critical | > 5% errors for 5 min | PagerDuty + Slack `#finops-alerts` | On-call engineer (5 min) → Team lead (15 min) |
| `HighLatencyP99` | 🟠 Warning | P99 > 2s for 5 min | Slack `#finops-alerts` | Review next business day |
| `KafkaConsumerLagHigh` | 🔴 Critical | Lag > 10,000 for 10 min | PagerDuty + Slack | On-call engineer (5 min) |
| `HighMemoryUsage` | 🟠 Warning | Heap > 90% for 5 min | Slack `#finops-alerts` | Scale up or investigate leak |
| `TemporalWorkflowFailing` | 🔴 Critical | > 3 workflow failures/hour | PagerDuty + Slack | On-call engineer (5 min) |
| `CertificateExpiring` | 🟡 Info | < 30 days to expiry | Email + Slack | Rotate cert within 7 days |

### 7.6 Incident Response Playbook

```
┌─────────────────────────────────────────────────────────────┐
│  INCIDENT RESPONSE LIFECYCLE                                 │
├─────────────────────────────────────────────────────────────┤
│                                                               │
│  1. DETECT     →  Alert fires in Prometheus / PagerDuty      │
│  2. TRIAGE     →  Assess severity (P1-P4)                    │
│  3. DIAGNOSE   →  Jaeger traces + Grafana dashboards         │
│  4. MITIGATE   →  Rollback / scale up / circuit breaker      │
│  5. RESOLVE    →  Fix root cause, deploy patch               │
│  6. POSTMORTEM →  Blameless RCA, update runbooks             │
│                                                               │
└─────────────────────────────────────────────────────────────┘
```

| Priority | Impact | Response Time | Example |
|----------|--------|--------------|---------|
| **P1 — Critical** | All reconciliation stopped | < 15 min | Kafka cluster down, DB unreachable |
| **P2 — High** | Degraded performance | < 1 hour | High latency, partial failures |
| **P3 — Medium** | Minor feature impacted | < 4 hours | Dashboard not updating |
| **P4 — Low** | Cosmetic / non-urgent | Next business day | Log level misconfiguration |

### 7.7 FinOps Cost Optimization

| Strategy | Monthly Savings | Implementation |
|----------|----------------|----------------|
| **Disposable Lab** — `terraform destroy` every evening | ~90% | Cron job: destroy at 8PM, apply at 8AM |
| **Spot Instances** — t3.medium + t3a.medium mixed | 70% on compute | EKS managed node group with spot config |
| **Shared RDS** — One instance, multiple databases | ~$60/mo | Parameter group tuned for shared workloads |
| **Redis DB Indexes** — Single Redis, per-service namespace | ~$14/mo | `spring.redis.database=1` per service |
| **S3 Lifecycle** — Glacier transition after 30 days | ~40% storage | Bucket lifecycle policy |
| **Right-sizing** — Monitor actual usage before scaling | Variable | Grafana resource dashboards → adjust requests/limits |

#### Cost Tracking Dashboard

```
┌─────────────────────────────────────────────────────┐
│           MONTHLY COST DASHBOARD                     │
├────────────────────┬────────────────────────────────┤
│  Component         │  Dev (Disposable) │ Prod (24/7)│
├────────────────────┼───────────────────┼────────────┤
│  EKS Control Plane │  $73              │ $73        │
│  EC2 Spot Nodes    │  $5/mo (8h/day)   │ $27        │
│  RDS PostgreSQL    │  $5/mo (8h/day)   │ $58        │
│  ElastiCache Redis │  $2/mo (8h/day)   │ $14        │
│  MSK Kafka         │  $14/mo (8h/day)  │ $170       │
│  ALB               │  $18              │ $18        │
│  S3 Storage        │  $1               │ $5         │
├────────────────────┼───────────────────┼────────────┤
│  TOTAL             │  ~$120/mo         │ ~$365/mo   │
└────────────────────┴───────────────────┴────────────┘
```

### 7.8 Phase 7 Deliverables

- [ ] OpenTelemetry auto-instrumentation configured for all services
- [ ] W3C Trace Context propagated through Kafka message headers
- [ ] SLI/SLO definitions with Prometheus recording rules
- [ ] 5 Grafana dashboards provisioned (Spring Boot, JVM, Kafka, Temporal, PostgreSQL)
- [ ] Alerting rules with escalation matrix documented
- [ ] Incident response playbook reviewed by team
- [ ] FinOps cost tracking dashboard live
- [ ] Disposable lab cron jobs configured for dev environment

---

## 📅 Project Timeline (Gantt)

```mermaid
gantt
    title FinOps Reconciliation Engine — Implementation Plan
    dateFormat  YYYY-MM-DD
    axisFormat  %b %d

    section Phase 1: Requirements
    Functional Requirements         :req1, 2026-03-01, 5d
    NFRs & STRIDE Threat Model      :req2, after req1, 5d
    Compliance Matrix               :req3, after req2, 3d

    section Phase 2: Architecture
    High-Level Design               :arch1, after req3, 5d
    ADRs (5 decisions)              :arch2, after arch1, 5d
    Low-Level Design (schemas, APIs):arch3, after arch2, 7d

    section Phase 3: Infrastructure
    Terraform Modules (VPC, EKS)    :infra1, after arch3, 5d
    Strimzi + Kafka Topics          :infra2, after infra1, 3d
    Keycloak + Istio + OPA          :infra3, after infra2, 3d

    section Phase 4: Development
    API Gateway + Claim-Check       :dev1, after infra3, 7d
    Reconciliation Worker + Temporal:dev2, after dev1, 10d
    Audit + Notification Services   :dev3, after dev2, 7d
    React Dashboard                 :dev4, after dev3, 7d

    section Phase 5: QA
    Unit + Integration Tests        :qa1, after dev4, 5d
    Chaos Engineering               :qa2, after qa1, 5d
    Security + Load Testing         :qa3, after qa2, 5d

    section Phase 6: CI/CD
    Jenkins Pipeline                :cicd1, after qa3, 5d
    Deployment Strategy + Rollback  :cicd2, after cicd1, 3d

    section Phase 7: Observability
    OpenTelemetry + Dashboards      :obs1, after cicd2, 5d
    Alerting + Incident Playbook    :obs2, after obs1, 3d
    FinOps Cost Optimization        :obs3, after obs2, 3d
```

---

## 🏁 Master Checklist

> **All phases must be validated sequentially. Phase N+1 cannot begin until Phase N deliverables are approved.**

| Phase | Deliverables | Status |
|-------|-------------|--------|
| **1** Requirements | NFRs, STRIDE, Compliance Matrix | ⬜ Not Started |
| **2** Architecture | HLD, 5 ADRs, DB Schema, Kafka Topics | ⬜ Not Started |
| **3** Infrastructure | Terraform, Strimzi, Keycloak, Istio | ⬜ Not Started |
| **4** Development | 5 Services, Temporal, Outbox, Claim-Check | ⬜ Not Started |
| **5** QA | Tests, Chaos, Security, Load | ⬜ Not Started |
| **6** CI/CD | Jenkins, Docker, Deployment, Rollback | ⬜ Not Started |
| **7** Observability | OTel, SLOs, Alerts, FinOps | ⬜ Not Started |

---

<div align="center">

*Built with the conviction that an enterprise architecture is defined not by the selection of its tools, but by the mastery of its failure modes.*

---

**Distributed FinOps Reconciliation Engine** · Project Master Plan · 2026

</div>

