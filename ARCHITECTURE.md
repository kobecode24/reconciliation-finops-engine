<div align="center">

# 🏗️ Architecture Document

### **Distributed FinOps Reconciliation Engine**

*Complete system architecture, project structure, and component topology*

</div>

---

## 📑 Table of Contents

- [System Context (C4 Level 1)](#1-system-context-c4-level-1)
- [Container Architecture (C4 Level 2)](#2-container-architecture-c4-level-2)
- [Complete Project Tree](#3-complete-project-tree)
- [Microservice Internal Structure](#4-microservice-internal-structure)
- [Infrastructure as Code Tree](#5-infrastructure-as-code-tree)
- [Kubernetes Manifests Tree](#6-kubernetes-manifests-tree)
- [Data Flow Architecture](#7-data-flow-architecture)
- [Database Schema (ER Diagram)](#8-database-schema-er-diagram)
- [Event-Driven Architecture](#9-event-driven-architecture)
- [Temporal Workflow Architecture](#10-temporal-workflow-architecture)
- [Network & Security Topology](#11-network--security-topology)
- [Deployment Architecture](#12-deployment-architecture)
- [Technology Stack Matrix](#13-technology-stack-matrix)
- [Docker CDS 3-Stage Build](#14-docker-cds-3-stage-build)
- [Kubernetes Health Probes](#15-kubernetes-health-probes)
- [Kustomize Overlay Architecture](#16-kustomize-overlay-architecture)
- [Deployment Strategy: Traffic Jam Prevention](#17-deployment-strategy-traffic-jam-prevention)
- [OTel Tail-Based Sampling](#18-otel-tail-based-sampling)
- [Prometheus Alerting Rules](#19-prometheus-alerting-rules)
- [Structured Logging (LogstashEncoder)](#20-structured-logging-logstashencoder)
- [Secret Management Architecture](#21-secret-management-architecture)
- [Circuit Breaker Configuration](#22-circuit-breaker-configuration)
- [Resource Right-Sizing Guidelines](#23-resource-right-sizing-guidelines)
- [Port Reference](#24-port-reference)
- [Troubleshooting Guide](#25-troubleshooting-guide)
- [Resilience KPIs](#26-resilience-key-performance-indicators-kpis)
- [Temporal Event History Limits](#27-temporal-event-history-limits)
- [Testing Architecture](#28-testing-architecture)
- [Synthetic Data & Adversarial Testing](#29-synthetic-data--adversarial-testing-strategy)
- [Load & Chaos Testing](#30-load--chaos-testing-architecture)
- [Reactive Ingestion Pipeline](#31-reactive-ingestion-pipeline-architecture)
- [Matching Engine Strategy Pattern](#32-matching-engine-strategy-pattern)
- [Identifier Generation Architecture](#33-identifier-generation-architecture)

---

## 1. System Context (C4 Level 1)

> Who uses the system and what external systems does it interact with?

```mermaid
graph TB
    subgraph "External Actors"
        ANALYST["👤 Financial Analyst<br/><i>Uploads batches, reviews discrepancies</i>"]
        ADMIN["👤 FinOps Admin<br/><i>Manages tenants, configures rules</i>"]
        AUDITOR["👤 Compliance Auditor<br/><i>Reviews audit trails (read-only)</i>"]
    end

    subgraph "FinOps Reconciliation Engine"
        SYSTEM["🏛️ Distributed FinOps<br/>Reconciliation Engine<br/><i>Event-driven, cloud-native platform</i>"]
    end

    subgraph "External Systems"
        ERP["🏢 ERP Systems<br/><i>SAP, Oracle Financials</i>"]
        BANK["🏦 Banking APIs<br/><i>Transaction feeds</i>"]
        SMTP["📧 Email / Slack<br/><i>Alert notifications</i>"]
        S3["☁️ AWS Cloud<br/><i>EKS, RDS, S3, Secrets Manager</i>"]
    end

    ANALYST -->|"Upload CSV/XLSX batches"| SYSTEM
    ADMIN -->|"Configure matching rules"| SYSTEM
    AUDITOR -->|"Query audit logs"| SYSTEM
    ERP -->|"Export transaction files"| SYSTEM
    BANK -->|"Provide bank statements"| SYSTEM
    SYSTEM -->|"Send alerts"| SMTP
    SYSTEM -->|"Deploy on"| S3
```

---

## 2. Container Architecture (C4 Level 2)

> What are the major containers (services) and how do they communicate?

```mermaid
graph TB
    subgraph "Frontend"
        REACT["🖥️ React Dashboard<br/><i>Port 3000</i><br/>Vite + TypeScript"]
    end

    subgraph "Edge Layer"
        ISTIO["🛡️ Istio Ingress Gateway<br/><i>Port 443</i><br/>TLS + ext_authz"]
        OPA["📏 OPA Sidecar<br/><i>Port 8181</i><br/>Rego Policies"]
        KC["🔐 Keycloak<br/><i>Port 8443</i><br/>OAuth2 / OIDC"]
    end

    subgraph "Application Layer"
        GW["📡 API Gateway<br/><i>Spring WebFlux (Netty) :8080</i><br/>Reactive File Upload + Claim-Check"]
        WORKER["👷 Reconciliation Worker<br/><i>Spring Boot :8081</i><br/>Matching Engine"]
        AUDIT["📋 Audit Service<br/><i>Spring Boot :8083</i><br/>Immutable Logging"]
        NOTIF["🔔 Notification Service<br/><i>Spring Boot :8082</i><br/>WebSocket + Email"]
    end

    subgraph "Platform Layer"
        KAFKA["📨 Apache Kafka<br/><i>Strimzi :9092</i><br/>3 Brokers, RF=3"]
        TEMPORAL["⚙️ Temporal Server<br/><i>Port :7233</i><br/>Workflow Orchestration"]
    end

    subgraph "Data Layer"
        PG["🗄️ PostgreSQL 17<br/><i>Port :5433</i><br/>Financial Ledger + Outbox"]
        MINIO["📦 MinIO / S3<br/><i>Port :9000</i><br/>Batch File Storage"]
        REDIS["⚡ Redis 7<br/><i>Port :6379</i><br/>Hot Cache + Sessions"]
    end

    REACT -->|"OIDC Login"| KC
    REACT -->|"HTTPS + JWT"| ISTIO
    ISTIO -->|"ext_authz"| OPA
    ISTIO -->|"Authorized"| GW
    GW -->|"Upload file"| MINIO
    GW -->|"Publish event"| KAFKA
    GW -->|"Start workflow"| TEMPORAL
    TEMPORAL -->|"Schedule activity"| WORKER
    WORKER -->|"Consume events"| KAFKA
    WORKER -->|"Download file"| MINIO
    WORKER -->|"Read/Write"| PG
    WORKER -->|"Cache"| REDIS
    WORKER -->|"Publish result"| KAFKA
    AUDIT -->|"Consume audit events"| KAFKA
    AUDIT -->|"Write audit log"| PG
    NOTIF -->|"Consume notifications"| KAFKA
    NOTIF -->|"Session cache"| REDIS
    NOTIF -->|"WebSocket push"| REACT
```

---

## 3. Complete Project Tree

> Full directory structure of the multi-module Maven project.
> Items marked with ✅ are implemented. Items marked with 📋 are planned for future phases.

```
finops-reconciliation-engine/
│
├── ✅ 📄 README.md                          # Project Master Plan (7 phases)
├── ✅ 📄 ARCHITECTURE.md                    # This document
├── ✅ 📄 .gitignore                         # Git exclusions
├── ✅ 📄 pom.xml                            # Parent POM (multi-module reactor)
├── ✅ 📄 docker-compose.yml                 # Local development stack
├── ✅ 📄 Makefile                           # Common commands (build, test, deploy)
├── ✅ 📄 .env                               # Environment variables (local dev)
│
├── 📋 📂 docs/                              # Project documentation (PLANNED)
│   ├── 📂 adr/                              # Architecture Decision Records
│   │   ├── 📄 001-claim-check-pattern.md
│   │   ├── 📄 002-temporal-over-camunda.md
│   │   ├── 📄 003-transactional-outbox.md
│   │   ├── 📄 004-istio-service-mesh.md
│   │   └── 📄 005-kafka-over-rabbitmq.md
│   ├── 📂 runbooks/                         # Operational runbooks
│   │   ├── 📄 incident-response.md
│   │   ├── 📄 kafka-recovery.md
│   │   └── 📄 database-failover.md
│   └── 📂 diagrams/                         # Architecture diagrams
│       ├── 📄 system-context.svg
│       ├── 📄 data-flow.svg
│       └── 📄 network-topology.svg
│
├── ✅ 📂 api-gateway/                       # ══ MICROSERVICE 1 ══
│   ├── ✅ 📄 pom.xml
│   ├── ✅ 📄 Dockerfile
│   └── 📂 src/
│       ├── 📂 main/
│       │   ├── 📂 java/com/finops/gateway/
│       │   │   ├── ✅ 📄 ApiGatewayApplication.java
│       │   │   ├── 📂 config/
│       │   │   │   ├── ✅ 📄 SecurityConfig.java       # OAuth2 resource server
│       │   │   │   ├── ✅ 📄 S3Config.java              # S3AsyncClient + bucket init (@EventListener)
│       │   │   │   ├── ✅ 📄 KafkaTopicConfig.java      # Kafka topic definitions
│       │   │   │   ├── ✅ 📄 KafkaProducerConfig.java   # Kafka producer (JsonSerializer)
│       │   │   │   ├── ✅ 📄 KeycloakJwtRoleConverter.java # JWT realm_access → GrantedAuthority
│       │   │   │   └── ✅ 📄 WebConfig.java             # CORS, file upload limits
│       │   │   ├── 📂 controller/
│       │   │   │   ├── ✅ 📄 BatchIngestionController.java  # File upload + Claim-Check
│       │   │   │   ├── 📋 📄 BatchQueryController.java      # Batch status queries (PLANNED)
│       │   │   │   └── 📋 📄 HealthController.java          # Custom health checks (PLANNED)
│       │   │   ├── 📂 service/
│       │   │   │   ├── ✅ 📄 ClaimCheckService.java     # MinIO upload + pre-signed URLs
│       │   │   │   ├── ✅ 📄 FileValidationService.java # CSV/XLSX validation
│       │   │   │   └── ✅ 📄 EventPublisherService.java # Kafka event publishing
│       │   │   ├── 📂 dto/
│       │   │   │   ├── ✅ 📄 BatchUploadResponse.java   # Upload response DTO
│       │   │   │   ├── ✅ 📄 ClaimCheckEvent.java       # Kafka event payload
│       │   │   │   └── ✅ 📄 ErrorResponse.java         # Standardized error DTO
│       │   │   └── 📂 exception/
│       │   │       ├── ✅ 📄 GlobalExceptionHandler.java
│       │   │       ├── ✅ 📄 FileValidationException.java
│       │   │       └── ✅ 📄 StorageException.java      # MinIO storage errors
│       │   └── 📂 resources/
│       │       ├── ✅ 📄 application.yml
│       │       ├── ✅ 📄 application-dev.yml
│       │       ├── ✅ 📄 application-prod.yml
│       │       └── ✅ 📄 logback-spring.xml             # Structured JSON logging
│       └── 📂 test/java/com/finops/gateway/
│           ├── 📂 controller/
│           │   └── ✅ 📄 BatchIngestionControllerTest.java
│           ├── 📂 service/
│           │   ├── ✅ 📄 ClaimCheckServiceTest.java      # S3 upload, error wrapping, key format (4 tests)
│           │   └── ✅ 📄 FileValidationServiceTest.java
│           └── 📂 integration/
│               ├── ✅ 📄 BatchIngestionIntegrationTest.java  # WebFluxTest + @MockitoBean
│               └── ✅ 📄 ClaimCheckIntegrationTest.java      # Testcontainers (Kafka + MinIO)
│
├── ✅ 📂 reconciliation-worker/             # ══ MICROSERVICE 2 ══
│   ├── ✅ 📄 pom.xml
│   ├── ✅ 📄 Dockerfile
│   └── 📂 src/
│       ├── 📂 main/
│       │   ├── 📂 java/com/finops/worker/
│       │   │   ├── ✅ 📄 ReconciliationWorkerApplication.java
│       │   │   ├── 📂 config/
│       │   │   │   ├── ✅ 📄 TemporalConfig.java        # Workflow client + worker factory
│       │   │   │   ├── ✅ 📄 MinioConfig.java            # S3 client configuration
│       │   │   │   ├── 📋 📄 KafkaConsumerConfig.java    # Consumer settings (PLANNED)
│       │   │   │   ├── 📋 📄 DataSourceConfig.java       # HikariCP pool tuning (PLANNED)
│       │   │   │   └── ✅ 📄 ResilienceConfig.java       # Circuit breaker registry (Resilience4j 2.x)
│       │   │   ├── 📂 workflow/
│       │   │   │   ├── ✅ 📄 ReconciliationWorkflow.java      # @WorkflowInterface
│       │   │   │   ├── ✅ 📄 ReconciliationWorkflowImpl.java  # Heartbeat + ContinueAsNew
│       │   │   │   ├── ✅ 📄 ReconciliationActivities.java    # @ActivityInterface
│       │   │   │   └── ✅ 📄 ReconciliationActivitiesImpl.java
│       │   │   ├── 📂 consumer/
│       │   │   │   ├── ✅ 📄 BatchIngestionConsumer.java # Kafka listener
│       │   │   │   └── ✅ 📄 DeadLetterHandler.java     # DLQ enrichment + error metadata
│       │   │   ├── 📂 service/
│       │   │   │   ├── ✅ 📄 FileProcessingService.java  # CSV/XLSX parsing + reconciliation
│       │   │   │   ├── ✅ 📄 MatchingEngine.java         # Strategy-delegating matcher
│       │   │   │   ├── 📂 matching/                      # ══ Strategy Pattern ══
│       │   │   │   │   ├── ✅ 📄 MatchStrategy.java      # Strategy interface
│       │   │   │   │   ├── ✅ 📄 ExactMatchStrategy.java  # Priority 1: exact amount+date+source
│       │   │   │   │   ├── ✅ 📄 RuleBasedMatchStrategy.java # Priority 2: weighted scoring ≥65pts
│       │   │   │   │   └── ✅ 📄 FuzzyMatchStrategy.java  # Priority 3: ±0.5% amount, 3-day window
│       │   │   │   └── ✅ 📄 OutboxRelayService.java     # Polls outbox → Kafka
│       │   │   ├── 📂 domain/
│       │   │   │   ├── ✅ 📄 Transaction.java           # JPA entity
│       │   │   │   ├── ✅ 📄 ReconciliationBatch.java   # JPA entity
│       │   │   │   ├── ✅ 📄 OutboxEvent.java           # JPA entity
│       │   │   │   └── 📂 enums/
│       │   │   │       ├── ✅ 📄 BatchStatus.java        # PENDING, PROCESSING, COMPLETED, FAILED
│       │   │   │       └── ✅ 📄 MatchStatus.java        # MATCHED, UNMATCHED, DISCREPANCY
│       │   │   └── 📂 repository/
│       │   │       ├── ✅ 📄 TransactionRepository.java
│       │   │       ├── ✅ 📄 ReconciliationBatchRepository.java
│       │   │       └── ✅ 📄 OutboxEventRepository.java  # FOR UPDATE SKIP LOCKED
│       │   └── 📂 resources/
│       │       ├── ✅ 📄 application.yml
│       │       ├── ✅ 📄 application-dev.yml
│       │       ├── ✅ 📄 application-prod.yml
│       │       └── 📂 db/changelog/                     # Liquibase migrations
│       │           ├── ✅ 📄 db.changelog-master.xml     # Changelog index
│       │           ├── ✅ 📄 001-create-reconciliation-batches.sql
│       │           ├── ✅ 📄 002-create-transactions.sql
│       │           └── ✅ 📄 003-create-outbox-events.sql
│       └── 📂 test/java/com/finops/worker/
│           ├── 📂 service/
│           │   └── ✅ 📄 MatchingEngineTest.java
│           ├── 📂 service/matching/
│           │   └── ✅ 📄 MatchStrategyTest.java           # 17 tests (Exact, Fuzzy, RuleBased)
│           ├── 📂 testutil/
│           │   └── ✅ 📄 SyntheticDataGenerator.java      # CSV generator (configurable match rate)
│           ├── 📂 domain/repository/
│           │   └── ✅ 📄 TransactionRepositoryTest.java  # Testcontainers
│           ├── 📂 workflow/
│           │   └── ✅ 📄 ReconciliationWorkflowTest.java  # Temporal TestWorkflowExtension (3 tests)
│           └── 📂 integration/
│               └── 📋 📄 ReconciliationIntegrationTest.java  # (PLANNED)
│
├── ✅ 📂 audit-service/                     # ══ MICROSERVICE 3 ══
│   ├── ✅ 📄 pom.xml
│   ├── ✅ 📄 Dockerfile
│   └── 📂 src/
│       ├── 📂 main/java/com/finops/audit/
│       │   ├── ✅ 📄 AuditServiceApplication.java
│       │   ├── 📂 consumer/
│       │   │   └── ✅ 📄 AuditEventConsumer.java        # Kafka audit topic listener
│       │   ├── 📂 controller/
│       │   │   └── ✅ 📄 AuditQueryController.java      # Audit log query endpoints
│       │   ├── 📂 service/
│       │   │   └── ✅ 📄 AuditService.java              # Insert-only audit writes
│       │   ├── 📂 domain/
│       │   │   ├── ✅ 📄 AuditLog.java                  # JPA entity (immutable)
│       │   │   └── 📂 enums/
│       │   │       └── ✅ 📄 AuditAction.java            # CREATE, UPDATE, DELETE, MATCH
│       │   └── 📂 repository/
│       │       └── ✅ 📄 AuditLogRepository.java
│       └── 📂 test/java/com/finops/audit/
│           └── 📂 service/
│               └── ✅ 📄 AuditServiceTest.java
│
├── ✅ 📂 notification-service/              # ══ MICROSERVICE 4 ══
│   ├── ✅ 📄 pom.xml
│   ├── ✅ 📄 Dockerfile
│   └── 📂 src/
│       ├── 📂 main/java/com/finops/notification/
│       │   ├── ✅ 📄 NotificationServiceApplication.java
│       │   ├── 📂 consumer/
│       │   │   └── ✅ 📄 NotificationEventConsumer.java  # Kafka notification listener
│       │   ├── 📂 websocket/
│       │   │   └── ✅ 📄 WebSocketConfig.java
│       │   └── 📂 service/
│       │       ├── ✅ 📄 NotificationService.java        # Notification routing
│       │       ├── ✅ 📄 EmailService.java               # Email notifications
│       │       └── 📋 📄 SlackNotificationService.java   # Slack integration (PLANNED)
│       └── 📂 test/java/com/finops/notification/
│           └── 📂 service/
│               └── ✅ 📄 NotificationServiceTest.java
│
├── 📋 📂 dashboard/                         # ══ FRONTEND (PLANNED) ══
│   ├── 📄 package.json
│   ├── 📄 vite.config.ts
│   ├── 📄 tsconfig.json
│   ├── 📄 Dockerfile
│   ├── 📂 public/
│   └── 📂 src/
│       ├── 📄 App.tsx
│       ├── 📄 main.tsx
│       ├── 📂 components/
│       │   ├── 📄 BatchUploader.tsx       # File upload drag-and-drop
│       │   ├── 📄 ReconciliationTable.tsx  # Result data grid
│       │   ├── 📄 DiscrepancyPanel.tsx    # Discrepancy drill-down
│       │   └── 📄 StatusIndicator.tsx     # Real-time status badges
│       ├── 📂 hooks/
│       │   ├── 📄 useWebSocket.ts         # WebSocket connection
│       │   └── 📄 useKeycloak.ts          # OIDC authentication
│       ├── 📂 pages/
│       │   ├── 📄 Dashboard.tsx
│       │   ├── 📄 BatchDetails.tsx
│       │   └── 📄 AuditLog.tsx
│       └── 📂 services/
│           └── 📄 api.ts                  # Axios API client
│
├── 📋 📂 terraform/                         # ══ INFRASTRUCTURE AS CODE (PLANNED) ══
│   ├── 📂 modules/
│   │   ├── 📂 vpc/                          # VPC, subnets, security groups
│   │   ├── 📂 eks/                          # EKS cluster + IRSA
│   │   ├── 📂 rds/                          # PostgreSQL 17, Multi-AZ
│   │   ├── 📂 redis/                        # ElastiCache Redis 7
│   │   ├── 📂 kafka/                        # Strimzi Operator
│   │   └── 📂 s3/                           # Buckets with IRSA policies
│   ├── 📂 environments/
│   │   ├── 📂 dev/
│   │   └── 📂 prod/
│   └── 📂 tests/
│
├── 📋 📂 kubernetes/                        # ══ K8S MANIFESTS (PLANNED) ══
│   ├── 📂 base/                             # Kustomize base resources
│   ├── 📂 overlays/                         # dev / staging / prod overlays
│   └── 📂 istio/                            # Service mesh configuration
│
├── ✅ 📂 monitoring/                        # ══ OBSERVABILITY ══
│   ├── 📂 prometheus/
│   │   ├── ✅ 📄 prometheus.yml             # Scrape configs
│   │   └── ✅ 📄 alert-rules.yml            # PromQL alerting rules
│   ├── 📂 grafana/
│   │   ├── 📋 📂 dashboards/                # Dashboard JSONs (PLANNED)
│   │   └── 📂 provisioning/
│   │       ├── ✅ 📄 datasources.yml
│   │       └── ✅ 📄 dashboards.yml
│   ├── 📂 otel-collector/
│   │   └── ✅ 📄 otel-config.yaml           # Receivers, processors, exporters
│   ├── 📂 tempo/
│   │   └── ✅ 📄 tempo-config.yaml          # Trace storage configuration
│   └── 📂 temporal/
│       └── ✅ 📄 development-sql.yaml       # Temporal dynamic configuration
│
├── 📋 📂 security/                          # ══ SECURITY CONFIGS (PLANNED) ══
│   ├── 📂 keycloak/
│   │   └── 📄 realm-export.json             # finops realm + clients + roles
│   ├── 📂 opa/
│   │   ├── 📄 authz.rego                    # Authorization policies
│   │   └── 📄 authz_test.rego               # Policy unit tests
│   └── 📂 certs/
│       └── 📄 .gitkeep                      # TLS certs (not committed)
│
├── 📋 📂 ci/                                # ══ CI/CD PIPELINES (PLANNED) ══
│   ├── 📄 Jenkinsfile                       # Main pipeline (9 stages)
│   ├── 📂 templates/                        # Reusable Groovy stages
│   └── 📂 scripts/                          # Build & promotion scripts
│
├── ✅ 📂 k6/                                # ══ LOAD TESTING ══
│   └── ✅ 📄 load-test.js                   # k6 Pre-Signed URL benchmark (ramp 0→500 VUs)
│
└── 📋 📂 tests/                             # ══ CROSS-SERVICE TESTS (PLANNED) ══
    ├── 📂 chaos/                            # LitmusChaos experiments
    ├── 📂 load/                             # k6 load tests (TypeScript, k6 v0.57+)
    └── 📂 contracts/                        # Pact / Spring Cloud Contract
```

---

## 4. Data Flow Architecture

> How a single batch file travels through the entire system from upload to reconciliation.

```mermaid
sequenceDiagram
    participant U as 👤 Financial Analyst
    participant GW as 📡 API Gateway
    participant S3 as 📦 MinIO/S3
    participant K as 📨 Kafka
    participant T as ⚙️ Temporal
    participant W as 👷 Worker
    participant DB as 🗄️ PostgreSQL
    participant N as 🔔 Notification
    participant D as 🖥️ Dashboard

    U->>GW: POST /api/v1/batches (50MB CSV)
    GW->>S3: 1. Upload file (Claim-Check)
    S3-->>GW: ✅ Object key + pre-signed URL
    GW->>K: 2. Publish ClaimCheckEvent (< 1KB)
    GW->>T: 3. Start ReconciliationWorkflow
    GW-->>U: 202 Accepted (batchId)

    T->>W: 4. Schedule downloadFile activity
    W->>S3: 5. Download file via pre-signed URL
    S3-->>W: 📄 File content

    loop Process chunks with heartbeat
        W->>W: 6. Parse chunk (500 records)
        W->>W: 7. Run matching engine
        W->>DB: 8. Write results (Outbox pattern)
        Note over W,DB: Single TX: business data + outbox event
        W->>T: 9. Heartbeat (checkpoint progress)
    end

    W->>K: 10. Outbox Relay publishes results
    K->>N: 11. Notification consumer
    N->>D: 12. WebSocket push (real-time update)
    K->>DB: 13. Audit service writes immutable log
```

### Claim-Check Pattern Flow

```
┌─────────────────────────────────────────────────────────────────────┐
│                       CLAIM-CHECK PATTERN                            │
├─────────────────────────────────────────────────────────────────────┤
│                                                                      │
│  [Client]──50MB CSV──►[API Gateway]──Upload──►[MinIO/S3]            │
│                              │                    │                  │
│                              │              ObjectKey + URL          │
│                              │                    │                  │
│                              ▼                    │                  │
│                        [Kafka Topic]              │                  │
│                    ClaimCheckEvent < 1KB           │                  │
│                    ┌────────────────┐              │                  │
│                    │ batchId: UUID  │              │                  │
│                    │ bucket: "..."  │              │                  │
│                    │ objectKey: ... │◄─────────────┘                  │
│                    │ presigned: URL │                                 │
│                    │ size: 50MB     │                                 │
│                    └───────┬────────┘                                 │
│                            │                                         │
│                            ▼                                         │
│                    [Worker] ──Download──►[MinIO/S3]                  │
│                                                                      │
│  ✅ Kafka messages stay < 1KB (no GC pressure)                      │
│  ✅ Files are independently retryable                                │
│  ✅ Pre-signed URLs expire after 1 hour                             │
└─────────────────────────────────────────────────────────────────────┘
```

### Transactional Outbox Pattern Flow

```
┌─────────────────────────────────────────────────────────────────────┐
│                    TRANSACTIONAL OUTBOX PATTERN                       │
├─────────────────────────────────────────────────────────────────────┤
│                                                                      │
│  ┌─────────────── SINGLE DB TRANSACTION ───────────────┐            │
│  │                                                      │            │
│  │  1. UPDATE transactions SET match_status = 'MATCHED' │            │
│  │  2. INSERT INTO outbox_events (event_type, payload)  │            │
│  │                                                      │            │
│  │  ✅ COMMIT  → Both saved atomically                  │            │
│  │  ❌ ROLLBACK → Neither saved                         │            │
│  │                                                      │            │
│  └──────────────────────────────────────────────────────┘            │
│                                                                      │
│  ┌──────────────── OUTBOX RELAY (100ms poll) ──────────────┐        │
│  │                                                          │        │
│  │  SELECT * FROM outbox_events                             │        │
│  │  WHERE published = FALSE                                 │        │
│  │  ORDER BY created_at                                     │        │
│  │  FOR UPDATE SKIP LOCKED                                  │        │
│  │  LIMIT 100                                               │        │
│  │                                                          │        │
│  │  → Publish each event to Kafka                           │        │
│  │  → Mark as published = TRUE                              │        │
│  │                                                          │        │
│  └──────────────────────────────────────────────────────────┘        │
│                                                                      │
│  ✅ Zero dual-write inconsistency                                   │
│  ✅ Events survive Kafka downtime (buffered in DB)                   │
│  ✅ SKIP LOCKED prevents duplicate publishing in multi-replica       │
└─────────────────────────────────────────────────────────────────────┘
```

---

## 5. Database Schema (ER Diagram)

```mermaid
erDiagram
    RECONCILIATION_BATCHES {
        uuid id PK
        varchar tenant_id
        varchar status
        jsonb file_reference
        int total_records
        int matched_count
        int discrepancy_count
        varchar created_by
        timestamptz created_at
        timestamptz completed_at
    }

    TRANSACTIONS {
        uuid id PK
        uuid batch_id FK
        varchar tenant_id
        varchar transaction_ref
        numeric amount
        varchar currency
        varchar counterparty
        date transaction_date
        varchar source_system
        varchar match_status
        uuid matched_with_id FK
        numeric match_confidence
        jsonb raw_data
        timestamptz created_at
    }

    OUTBOX_EVENTS {
        uuid id PK
        varchar aggregate_type
        uuid aggregate_id
        varchar event_type
        jsonb payload
        timestamptz created_at
        timestamptz published_at
        boolean published
    }

    AUDIT_LOG {
        bigserial id PK
        varchar entity_type
        uuid entity_id
        varchar action
        varchar actor
        jsonb before_state
        jsonb after_state
        inet ip_address
        varchar trace_id
        timestamptz created_at
    }

    RECONCILIATION_BATCHES ||--o{ TRANSACTIONS : "contains"
    TRANSACTIONS ||--o| TRANSACTIONS : "matched_with"
    RECONCILIATION_BATCHES ||--o{ OUTBOX_EVENTS : "generates"
    TRANSACTIONS ||--o{ OUTBOX_EVENTS : "generates"
    RECONCILIATION_BATCHES ||--o{ AUDIT_LOG : "tracked_by"
    TRANSACTIONS ||--o{ AUDIT_LOG : "tracked_by"
```

---

## 6. Event-Driven Architecture

> Kafka topic map showing producers, consumers, and data flow.

```
┌─────────────────────────────────────────────────────────────────────────┐
│                        KAFKA TOPIC MAP                                   │
├─────────────────────────────────────────────────────────────────────────┤
│                                                                          │
│  PRODUCERS                    TOPICS                   CONSUMERS         │
│  ─────────                    ──────                   ─────────         │
│                                                                          │
│  ┌──────────┐    ┌──────────────────────────────┐    ┌──────────────┐   │
│  │API       │───►│ finops.batch                  │───►│Reconciliation│   │
│  │Gateway   │    │ .ingestion                    │    │Worker        │   │
│  └──────────┘    │ P=12, RF=3, Ret=7d           │    └──────────────┘   │
│                  └──────────────────────────────────┘                    │
│                                                                          │
│  ┌──────────┐    ┌──────────────────────────────┐    ┌──────────────┐   │
│  │Outbox    │───►│ finops.reconciliation         │───►│Notification  │   │
│  │Relay     │    │ .results                      │    │Service       │   │
│  └──────────┘    │ P=12, RF=3, Ret=30d          │    └──────────────┘   │
│                  └──────────────────────────────────┘                    │
│                                                                          │
│  ┌──────────┐    ┌──────────────────────────────┐    ┌──────────────┐   │
│  │All       │───►│ finops.audit                  │───►│Audit         │   │
│  │Services  │    │ .events                       │    │Service       │   │
│  └──────────┘    │ P=6, RF=3, Ret=365d          │    └──────────────┘   │
│                  └──────────────────────────────────┘                    │
│                                                                          │
│  ┌──────────┐    ┌──────────────────────────────┐                       │
│  │Consumers │───►│ finops.dlq.*                  │    (Manual review)   │
│  │(on fail) │    │ P=3, RF=3, Ret=30d, Compact  │                       │
│  └──────────┘    └──────────────────────────────────┘                    │
│                                                                          │
│  Configuration: acks=all, min.insync.replicas=2, idempotence=true       │
└─────────────────────────────────────────────────────────────────────────┘
```

---

## 7. Temporal Workflow Architecture

```mermaid
stateDiagram-v2
    [*] --> PENDING: BatchUploaded event

    PENDING --> DOWNLOADING: Start workflow
    DOWNLOADING --> PARSING: File downloaded from MinIO

    PARSING --> MATCHING: Chunks parsed

    state MATCHING {
        [*] --> ProcessChunk
        ProcessChunk --> Heartbeat: Checkpoint progress
        Heartbeat --> ProcessChunk: More chunks
        ProcessChunk --> [*]: All chunks done
        --
        ProcessChunk --> PAUSED: Pause signal
        PAUSED --> ProcessChunk: Resume signal
    }

    MATCHING --> GENERATING_RESULTS: All matched

    GENERATING_RESULTS --> COMPLETED: Results published
    GENERATING_RESULTS --> DISCREPANCY: Unmatched found

    DISCREPANCY --> RESOLUTION: Route to analyst
    RESOLUTION --> COMPLETED: All resolved

    DOWNLOADING --> FAILED: MinIO unavailable (after retries)
    PARSING --> FAILED: Corrupted file → DLQ
    MATCHING --> FAILED: Fatal error

    COMPLETED --> [*]
    FAILED --> [*]

    note right of MATCHING
        Heartbeat every 30s
        Pod crash → resume from checkpoint
        ContinueAsNew if history > 10K events
    end note
```

---

## 8. Network & Security Topology

```
┌─────────────────────────────────────────────────────────────────────────┐
│                     ZERO-TRUST NETWORK TOPOLOGY                          │
├─────────────────────────────────────────────────────────────────────────┤
│                                                                          │
│  INTERNET                                                                │
│  ────────                                                                │
│      │                                                                   │
│      ▼                                                                   │
│  ┌─────────────────────────────────────────────────┐                    │
│  │  AWS ALB (TLS 1.3 termination)                  │                    │
│  └───────────────────┬─────────────────────────────┘                    │
│                      │                                                   │
│  ┌───────────────────▼─────────────────────────────┐                    │
│  │  ISTIO INGRESS GATEWAY                          │                    │
│  │  ├── TLS re-encryption                          │                    │
│  │  ├── ext_authz → OPA (Rego policy check)        │                    │
│  │  └── JWT validation (Keycloak JWKS)             │                    │
│  └───────────────────┬─────────────────────────────┘                    │
│                      │ mTLS (automatic via Istio)                       │
│  ┌───────────────────▼─────────────────────────────┐                    │
│  │  NAMESPACE: finops (Application Layer)          │                    │
│  │  ┌──────────┐ ┌──────────┐ ┌──────────┐        │                    │
│  │  │API GW    │ │ Worker   │ │Notif Svc │        │                    │
│  │  │:8080     │ │:8081     │ │:8082     │        │                    │
│  │  └────┬─────┘ └────┬─────┘ └────┬─────┘        │                    │
│  │       │             │            │               │                    │
│  │  NetworkPolicy: deny-all + explicit allow        │                    │
│  └───────┼─────────────┼────────────┼───────────────┘                    │
│          │ mTLS        │ mTLS       │ mTLS                              │
│  ┌───────▼─────────────▼────────────▼───────────────┐                    │
│  │  NAMESPACE: finops-platform                       │                    │
│  │  ┌──────────────┐  ┌──────────────┐              │                    │
│  │  │ Kafka :9092  │  │ Temporal     │              │                    │
│  │  │ (Strimzi)    │  │ :7233        │              │                    │
│  │  └──────────────┘  └──────────────┘              │                    │
│  │  NetworkPolicy: allow from finops NS only         │                    │
│  └──────────────────────────────────────────────────┘                    │
│          │ mTLS                                                          │
│  ┌───────▼──────────────────────────────────────────┐                    │
│  │  NAMESPACE: finops-data                           │                    │
│  │  ┌──────────┐  ┌──────────┐  ┌──────────┐       │                    │
│  │  │ PG :5433 │  │Redis:6379│  │MinIO:9000│       │                    │
│  │  └──────────┘  └──────────┘  └──────────┘       │                    │
│  │  NetworkPolicy: allow from finops NS only         │                    │
│  └──────────────────────────────────────────────────┘                    │
│                                                                          │
│  ┌──────────────────────────────────────────────────┐                    │
│  │  NAMESPACE: finops-monitoring (read-only)         │                    │
│  │  ┌────────┐ ┌──────┐ ┌──────┐ ┌──────┐          │                    │
│  │  │Prom    │ │Grafan│ │Jaeger│ │OTel  │          │                    │
│  │  │:9090   │ │:3000 │ │:16686│ │:4317 │          │                    │
│  │  └────────┘ └──────┘ └──────┘ └──────┘          │                    │
│  └──────────────────────────────────────────────────┘                    │
└─────────────────────────────────────────────────────────────────────────┘
```

---

## 9. Deployment Architecture

```mermaid
graph TB
    subgraph "EKS Cluster"
        subgraph "finops namespace (3 replicas)"
            GW1["api-gateway-1"]
            GW2["api-gateway-2"]
            GW3["api-gateway-3"]
            W1["worker-1"]
            W2["worker-2"]
            W3["worker-3"]
            AUDIT1["audit-1"]
            NOTIF1["notif-1"]
        end

        subgraph "finops-platform namespace"
            K1["kafka-0"]
            K2["kafka-1"]
            K3["kafka-2"]
            ZK1["zookeeper-0"]
            ZK2["zookeeper-1"]
            ZK3["zookeeper-2"]
            TEMP["temporal-server"]
        end

        subgraph "finops-security namespace"
            KC1["keycloak"]
            OPA1["opa-server"]
        end

        subgraph "finops-monitoring namespace"
            PROM["prometheus"]
            GRAF["grafana"]
            JAEG["jaeger"]
            OTEL["otel-collector"]
        end
    end

    subgraph "AWS Managed Services"
        RDS["RDS PostgreSQL 16<br/>Multi-AZ"]
        EC["ElastiCache Redis 7"]
        ALB["Application Load Balancer"]
        S3B["S3 Buckets<br/>(MinIO-compatible)"]
        SM["Secrets Manager"]
    end

    ALB --> GW1
    ALB --> GW2
    ALB --> GW3
    GW1 --> K1
    W1 --> RDS
    W1 --> EC
    W1 --> S3B
    KC1 --> SM
```

---

## 10. Technology Stack Matrix

| Layer | Technology | Version | Purpose | Why Chosen |
|-------|-----------|---------|---------|------------|
| **Language** | Java | 21 LTS | Application code | LTS + virtual threads + CDS |
| **Framework** | Spring Boot | 3.5.11 | Microservice framework | Ecosystem maturity + auto-config |
| **Spring Cloud** | Spring Cloud | 2025.0.1 | Distributed patterns | Config, discovery, resilience |
| **Frontend** | React + Vite | 19 / 6 | Dashboard SPA | TypeScript + fast HMR |
| **API** | Spring WebFlux | 6.2.x | Reactive non-blocking APIs | Event-loop (Netty), backpressure |
| **Auth** | Keycloak | 26.5.4 | OAuth2 / OIDC provider | OSS, RBAC, multi-tenant |
| **Policy** | OPA | 0.70 | Authorization engine | Rego policies, Istio integration |
| **Messaging** | Apache Kafka | 3.7 | Event backbone | Log-based, replay, 10K+ TPS |
| **Kafka Ops** | Strimzi | 0.44 | Kafka on Kubernetes | CRD-based lifecycle management |
| **Orchestration** | Temporal.io | 1.32.1 (SDK) / 1.29.3 (Server) | Workflow engine | Heartbeat, crash recovery, signals |
| **Database** | PostgreSQL | 17 | Financial ledger | ACID, partitioning, JSONB |
| **Cache** | Redis | 7 | Hot cache + sessions | Sub-ms latency, pub/sub |
| **Object Store** | MinIO / S3 | latest | Batch file storage | S3-compatible, IRSA |
| **Service Mesh** | Istio | 1.24 | mTLS + traffic mgmt | Zero-trust, ext_authz |
| **Container** | Docker | 27 | Application packaging | Multi-stage CDS builds |
| **Orchestrator** | Kubernetes | 1.31 | Container orchestration | HPA, PDB, NetworkPolicy |
| **IaC** | Terraform | 1.10 | Infrastructure provisioning | Modular, state locking |
| **CI/CD** | Jenkins | 2.x | Build + deploy pipeline | Declarative pipelines |
| **Security Scan** | Trivy + Semgrep | latest | CVE + SAST scanning | Shift-left security |
| **Tracing** | OpenTelemetry | 1.x | Distributed tracing | W3C Trace Context |
| **Trace Backend** | Tempo | 2.10.0 | Trace storage + RED metrics | Grafana-native, span-metrics |
| **Trace UI** | Jaeger | 1.x | Trace visualization (alt) | Waterfall diagrams |
| **Metrics** | Prometheus | 3.10.0 | Metrics collection | PromQL, alerting |
| **Dashboards** | Grafana | 12.4.0 | Metrics visualization | Rich dashboards |
| **Logging** | Loki | 3.6.7 | Log aggregation | LogQL, Grafana native |
| **DB Migration** | Liquibase | Spring BOM | Schema versioning | Changelog-driven DDL |
| **Resilience** | Resilience4j | 2.3.0 | Circuit breaker, retry | Spring Boot integration |
| **Testing** | Testcontainers | 1.21.4 | Integration tests | Real infra, zero mocks |
| **Load Test** | k6 | latest | Performance testing | Script-driven, thresholds |
| **Chaos** | LitmusChaos | 3.x | Fault injection | K8s-native experiments |

---

## 14. Docker CDS 3-Stage Build

> 📋 **Planned Optimization** — Current Dockerfiles use standard 2-stage builds. The 3-stage CDS pattern below is the target architecture for production.
>
> Production-proven pattern: 50-60% faster startup, 10-20% less memory.

```dockerfile
# ── Stage 1: Build JAR ──────────────────────────────────────
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /app
COPY mvnw pom.xml .mvn/ ./
RUN ./mvnw dependency:go-offline -B
COPY src/ ./src/
RUN ./mvnw clean package -DskipTests -B

# ── Stage 2: CDS Training (Optimizer) ──────────────────────
FROM eclipse-temurin:21-jre-alpine AS optimizer
WORKDIR /app
COPY --from=builder /app/target/*.jar app.jar
RUN java -XX:ArchiveClassesAtExit=application.jsa \
    -Dspring.context.exit=onRefresh \
    -jar app.jar || true

# ── Stage 3: Runtime ───────────────────────────────────────
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S finops && adduser -S -G finops finops
COPY --from=optimizer /app/app.jar .
COPY --from=optimizer /app/application.jsa .
USER finops
ENV JAVA_OPTS="-XX:SharedArchiveFile=application.jsa \
  -XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 \
  -XX:InitialRAMPercentage=50.0"
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
```

| Metric | Without CDS | With CDS | Improvement |
|--------|-------------|----------|-------------|
| Startup time | ~8-12s | ~3-5s | 50-60% faster |
| Class loading | Dynamic | Pre-loaded | Reduced CPU |
| Memory | Full JIT | Shared classes | ~10-20% less |
| Image size | ~1GB (JDK) | ~200MB (JRE) | 80% smaller |

> **💡 Why 3 stages?** Stage 1 compiles (throws away JDK). Stage 2 runs the app briefly with `spring.context.exit=onRefresh` to generate a CDS archive of all loaded classes. Stage 3 uses that pre-generated `.jsa` archive at runtime — classes load from shared memory instead of JAR scanning.

---

## 15. Kubernetes Health Probes

> Three probe types ensure graceful lifecycle management for Java services.

```yaml
# ── Startup Probe: Wait for app initialization ─────────────
startupProbe:
  httpGet:
    path: /actuator/health/liveness
    port: 8080
  initialDelaySeconds: 10
  periodSeconds: 10
  timeoutSeconds: 5
  failureThreshold: 30          # 5 minutes max startup

# ── Liveness Probe: Restart if unhealthy ────────────────────
livenessProbe:
  httpGet:
    path: /actuator/health/liveness
    port: 8080
  initialDelaySeconds: 0
  periodSeconds: 10
  timeoutSeconds: 5
  failureThreshold: 3

# ── Readiness Probe: Remove from LB if not ready ────────────
readinessProbe:
  httpGet:
    path: /actuator/health/readiness
    port: 8080
  initialDelaySeconds: 0
  periodSeconds: 5
  timeoutSeconds: 5
  failureThreshold: 3
```

| Probe | Purpose | On Failure | Use For |
|-------|---------|------------|---------|
| **Startup** | Wait for slow apps | Disables liveness until success | Java/Keycloak (heavy init) |
| **Liveness** | Is the app running? | **Restart** the container | Deadlock detection |
| **Readiness** | Ready for traffic? | **Remove** from Service endpoints | Dependency checks |

> **💡 Rule of thumb:** Use Startup for Java services (10s delay + 30 retries = 5min ceiling). Set liveness `initialDelaySeconds: 0` because the startup probe gates it. Readiness checks at 5s intervals for fast traffic recovery.

---

## 16. Kustomize Overlay Architecture

> Environment-specific deployments from a single base configuration.

```
kubernetes/
├── base/                          # Shared resource definitions
│   ├── kustomization.yaml
│   ├── namespace.yaml
│   └── resource-quotas.yaml
│
├── services/                      # Microservice deployments
│   ├── api-gateway.yaml
│   ├── reconciliation-worker.yaml
│   ├── audit-service.yaml
│   └── notification-service.yaml
│
├── infrastructure/                # Local-only infrastructure
│   ├── postgres.yaml              # StatefulSet (local dev)
│   ├── redis.yaml
│   ├── kafka.yaml
│   └── keycloak.yaml
│
├── monitoring/                    # Observability stack
│   ├── prometheus.yaml
│   ├── grafana.yaml
│   ├── tempo.yaml
│   ├── loki.yaml
│   ├── otel-collector.yaml
│   └── promtail.yaml
│
└── overlays/
    ├── local/                     # Minikube / Docker Desktop
    │   ├── kustomization.yaml
    │   └── resource-patches.yaml  # Minimal resources
    └── eks/                       # AWS EKS production
        ├── kustomization.yaml
        ├── alb-ingress.yaml       # ALB with health checks
        ├── aws-endpoints.yaml     # RDS/ElastiCache endpoints
        ├── resource-patches.yaml  # Production resources
        └── hpa.yaml               # Autoscaling
```

| Aspect | Local (Minikube) | EKS (Production) |
|--------|-----------------|-------------------|
| **Replicas** | 1 | 2-3 |
| **Database** | StatefulSet (local) | AWS RDS Multi-AZ |
| **Cache** | Redis pod | AWS ElastiCache |
| **Ingress** | NodePort | AWS ALB |
| **Image Pull** | `Never` (local build) | `Always` (registry) |
| **Resources** | 256Mi / 250m | 768Mi / 500m |
| **HPA** | Disabled | CPU 70%, max 6 pods |
| **PDB** | None | minAvailable: 2 |

---

## 17. Deployment Strategy: Traffic Jam Prevention

> Java microservices compete for CPU during simultaneous startup. Staged deployment prevents cascading resource exhaustion.

```
┌─────────────────────────────────────────────────────────────┐
│  Step 0: Deploy Monitoring FIRST (capture startup metrics)  │
│  └─ kubectl apply -k kubernetes/monitoring/                 │
│  └─ kubectl wait --for=condition=ready pod -l app=prometheus│
├─────────────────────────────────────────────────────────────┤
│  Step 1: Scale ALL to 0 (clear previous traffic jam)        │
│  └─ kubectl scale deployment --all --replicas=0             │
├─────────────────────────────────────────────────────────────┤
│  Step 2: Platform Layer (Kafka, Temporal, Keycloak)         │
│  └─ Wait 5 minutes for Keycloak + Kafka broker election     │
├─────────────────────────────────────────────────────────────┤
│  Step 3: API Gateway                                        │
│  └─ Wait 2 minutes for route registration                   │
├─────────────────────────────────────────────────────────────┤
│  Step 4: Business Services (worker, audit, notification)    │
│  └─ Wait 2 minutes for service registration                 │
├─────────────────────────────────────────────────────────────┤
│  Step 5: React Dashboard (Frontend)                         │
│  └─ Final deployment                                        │
└─────────────────────────────────────────────────────────────┘
```

> **💡 Monitoring-First Strategy:** Deploy Prometheus, Grafana, and OTel Collector **before** any application pod starts. This captures all startup metrics, init container logs, and readiness probe events from first boot — zero blind spots.

---

## 18. OTel Tail-Based Sampling

> Keep 100% of errors, 100% of slow traces, only 10% of normal traces. Reduces trace storage costs by ~85%.

```yaml
# otel-collector-config.yaml
receivers:
  otlp:
    protocols:
      grpc: { endpoint: 0.0.0.0:4317 }
      http: { endpoint: 0.0.0.0:4318 }

processors:
  memory_limiter:
    limit_mib: 400
    check_interval: 5s

  tail_sampling:
    decision_wait: 10s
    num_traces: 100
    policies:
      # Always sample errors (100%)
      - name: error-policy
        type: status_code
        status_codes: [ERROR]
      # Sample slow requests > 1s (100%)
      - name: latency-policy
        type: latency
        threshold_ms: 1000
      # Probabilistic for normal traces (10%)
      - name: probabilistic-policy
        type: probabilistic
        sampling_percentage: 10

  resource:
    attributes:
      - key: cluster
        value: finops-engine
        action: upsert
      - key: environment
        value: production
        action: upsert

  batch:
    send_batch_size: 1000
    timeout: 10s

exporters:
  otlp:
    endpoint: tempo:4317         # Traces → Tempo
    tls: { insecure: true }
  prometheus:
    endpoint: 0.0.0.0:8889       # Metrics → Prometheus scrapes

service:
  pipelines:
    traces:
      receivers: [otlp]
      processors: [memory_limiter, resource, tail_sampling, batch]
      exporters: [otlp]
    metrics:
      receivers: [otlp]
      processors: [memory_limiter, resource, batch]
      exporters: [prometheus]
```

```
┌─────────────────────────────────────────────────────────────────────┐
│                      OPENTELEMETRY COLLECTOR                        │
├─────────────────────────────────────────────────────────────────────┤
│  Receivers:                                                         │
│    - OTLP gRPC (4317) ←── Spring Boot services                     │
│    - OTLP HTTP (4318) ←── Alternative protocol                     │
├─────────────────────────────────────────────────────────────────────┤
│  Processors:                                                        │
│    - memory_limiter (400MB limit)                                   │
│    - resource (add cluster/environment labels)                      │
│    - tail_sampling (smart trace selection)                          │
│    - batch (1000 items, 10s timeout)                               │
├─────────────────────────────────────────────────────────────────────┤
│  Exporters:                                                         │
│    - OTLP → Tempo (traces)                                         │
│    - Prometheus (metrics on :8889)                                 │
└─────────────────────────────────────────────────────────────────────┘
```

> **💡 Tail vs Head Sampling:** Head-sampling decides at trace start (can't know if it will error). Tail-sampling waits for the trace to complete, then decides. Cost: requires buffering traces in memory, but guarantees 100% error capture.

---

## 19. Prometheus Alerting Rules

> Production-proven thresholds for FinOps reconciliation workloads.

```yaml
# alerting-rules.yml
groups:
  - name: finops_alerts
    interval: 30s
    rules:
      # ── High Error Rate (>5%) ──────────────────────────────
      - alert: HighErrorRate
        expr: |
          sum(rate(http_server_requests_seconds_count{status=~"5.."}[5m]))
          / sum(rate(http_server_requests_seconds_count[5m])) > 0.05
        for: 5m
        labels:
          severity: critical
        annotations:
          summary: "Error rate above 5% for 5 minutes"

      # ── High Latency P99 (>2s) ─────────────────────────────
      - alert: HighLatencyP99
        expr: |
          histogram_quantile(0.99,
            sum(rate(http_server_requests_seconds_bucket[5m])) by (le, application)
          ) > 2
        for: 5m
        labels:
          severity: warning
        annotations:
          summary: "P99 latency above 2 seconds"

      # ── Service Down ───────────────────────────────────────
      - alert: ServiceDown
        expr: up{job="finops-services"} == 0
        for: 2m
        labels:
          severity: critical
        annotations:
          summary: "{{ $labels.instance }} has been down for 2 minutes"

      # ── High Heap Memory (>90%) ────────────────────────────
      - alert: HighMemoryUsage
        expr: |
          (jvm_memory_used_bytes{area="heap"}
           / jvm_memory_max_bytes{area="heap"}) > 0.90
        for: 5m
        labels:
          severity: warning
        annotations:
          summary: "JVM heap usage above 90% on {{ $labels.application }}"

      # ── Kafka Consumer Lag ─────────────────────────────────
      - alert: KafkaConsumerLag
        expr: kafka_consumer_fetch_manager_records_lag_max > 10000
        for: 10m
        labels:
          severity: warning
        annotations:
          summary: "Kafka consumer lag exceeds 10K on {{ $labels.topic }}"

      # ── Reconciliation Job Failure ─────────────────────────
      - alert: ReconciliationJobFailed
        expr: temporal_workflow_failed_total > 0
        for: 1m
        labels:
          severity: critical
        annotations:
          summary: "Temporal reconciliation workflow has failed"
```

| Alert | Threshold | Duration | Severity |
|-------|-----------|----------|----------|
| HighErrorRate | >5% (5xx/total) | 5 min | 🔴 Critical |
| HighLatencyP99 | >2s | 5 min | 🟡 Warning |
| ServiceDown | up == 0 | 2 min | 🔴 Critical |
| HighMemoryUsage | >90% heap | 5 min | 🟡 Warning |
| KafkaConsumerLag | >10K messages | 10 min | 🟡 Warning |
| ReconciliationJobFailed | any failure | 1 min | 🔴 Critical |

---

## 20. Structured Logging (LogstashEncoder)

> JSON-structured logs with trace correlation for Loki queries.

```xml
<!-- logback-spring.xml (all services) -->
<appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">
    <encoder class="net.logstash.logback.encoder.LogstashEncoder">
        <includeMdcKeyName>traceId</includeMdcKeyName>
        <includeMdcKeyName>spanId</includeMdcKeyName>
        <customFields>
            {"service_name":"${SERVICE_NAME}","environment":"${ENVIRONMENT}"}
        </customFields>
        <fieldNames>
            <timestamp>@timestamp</timestamp>
            <message>message</message>
            <level>level</level>
            <stackTrace>stack_trace</stackTrace>
        </fieldNames>
    </encoder>
</appender>

<!-- Async wrapper for performance -->
<appender name="ASYNC_CONSOLE" class="ch.qos.logback.classic.AsyncAppender">
    <appender-ref ref="CONSOLE"/>
    <queueSize>512</queueSize>
    <discardingThreshold>0</discardingThreshold>
</appender>
```

**Output format:**
```json
{
  "@timestamp": "2026-03-03T12:00:00.123+0000",
  "level": "INFO",
  "message": "Reconciliation batch processed: 5,000 transactions matched",
  "logger_name": "com.finops.worker.ReconciliationEngine",
  "service_name": "reconciliation-worker",
  "environment": "production",
  "traceId": "abc123def456",
  "spanId": "789xyz"
}
```

| Logger | Level | Purpose |
|--------|-------|---------|
| `com.finops` | DEBUG | Application code |
| `org.springframework` | WARN | Reduce framework noise |
| `org.hibernate.SQL` | WARN | Hide SQL unless debugging |
| `io.temporal` | INFO | Workflow execution logs |
| `com.zaxxer.hikari` | WARN | Connection pool |

---

## 21. Secret Management Architecture

> No static AWS credentials. Dynamic secret fetching via pod identity (IRSA).

```
┌──────────────────┐    ┌───────────────────┐    ┌──────────────────┐
│   ExternalSecret │───▶│ ClusterSecretStore │───▶│ AWS Secrets      │
│   (K8s CRD)      │    │ (IRSA JWT auth)   │    │ Manager          │
└──────────────────┘    └───────────────────┘    └──────────────────┘
         │                                               │
         ▼                                               ▼
┌──────────────────┐    ┌──────────────────────────────────────────┐
│  K8s Secret      │◀───│ ESO syncs secrets automatically           │
│  (auto-generated)│    │ (DB_PASSWORD, Kafka creds, API keys)     │
└──────────────────┘    └──────────────────────────────────────────┘
```

```yaml
# ClusterSecretStore — authenticates to AWS via IRSA
apiVersion: external-secrets.io/v1beta1
kind: ClusterSecretStore
metadata:
  name: aws-secrets-manager
spec:
  provider:
    aws:
      service: SecretsManager
      region: us-east-1
      auth:
        jwt:
          serviceAccountRef:
            name: external-secrets-sa
            namespace: external-secrets
```

**Secret Resolution Priority:**
```
┌─────────────────────────────────────────────────────────────┐
│  Priority 1: AWS Secrets Manager (via ESO + IRSA)           │
├─────────────────────────────────────────────────────────────┤
│  Priority 2: Kubernetes Secrets (for non-AWS environments)  │
├─────────────────────────────────────────────────────────────┤
│  Priority 3: Environment variables (.env for local dev)     │
└─────────────────────────────────────────────────────────────┘
```

---

## 22. Circuit Breaker Configuration

> Resilience4j state machine prevents cascading failures across microservices.

```yaml
# application.yml (API Gateway)
resilience4j:
  circuitbreaker:
    instances:
      reconciliation-worker-cb:
        sliding-window-size: 20          # Requests to evaluate
        failure-rate-threshold: 50       # Open if >50% fail
        wait-duration-in-open-state: 30s # Time before half-open test
        permitted-number-of-calls-in-half-open-state: 3
        minimum-number-of-calls: 5       # Min calls before evaluating
      audit-service-cb:
        sliding-window-size: 10
        failure-rate-threshold: 60       # More tolerant (audit is secondary)
        wait-duration-in-open-state: 60s
```

```
┌──────────┐      Failures > 50%      ┌──────────┐
│  CLOSED  │ ────────────────────────►│   OPEN   │
│(normal)  │                          │(fail fast)│
└────▲─────┘                          └────┬─────┘
     │                                     │
     │   Success                   After 30s
     │                                     ▼
     │                             ┌───────────┐
     └──────────────────────────── │ HALF_OPEN │
              Test request OK      │(testing)  │
                                   └───────────┘
```

| State | Behavior | Duration |
|-------|----------|-----------|
| **CLOSED** | Normal operation, requests pass through | Until failure threshold hit |
| **OPEN** | Fail immediately with 503 (no retry spam) | 30s (configurable) |
| **HALF_OPEN** | Allow 3 test requests; if OK → CLOSED | Until test completes |

---

## 23. Resource Right-Sizing Guidelines

> Memory/CPU allocations per service tier, informed by production observation.

| Service | Requests (Memory) | Requests (CPU) | Limits (Memory) | Limits (CPU) | Rationale |
|---------|-------------------|----------------|-----------------|--------------|------------|
| **API Gateway** | 512Mi | 300m | 1Gi | 600m | Route caching, JWT validation |
| **Reconciliation Worker** | 768Mi | 500m | 1.5Gi | 1000m | Batch processing, heavy computation |
| **Audit Service** | 384Mi | 200m | 768Mi | 400m | Write-heavy, lower CPU |
| **Notification Service** | 256Mi | 150m | 512Mi | 300m | Lightweight, event-driven |
| **Keycloak** | 768Mi | 500m | 1.5Gi | 1000m | SSO, token issuance (heavy startup) |
| **Kafka Broker** | 1Gi | 500m | 2Gi | 1000m | Log segments, replication |
| **PostgreSQL** | 512Mi | 250m | 1Gi | 500m | Connection pooling |
| **Redis** | 128Mi | 100m | 256Mi | 200m | In-memory cache |
| **OTel Collector** | 256Mi | 200m | 512Mi | 400m | Tail sampling buffer |

> **💡 Best Practice:** Set `memory.limit = memory.request` to avoid OOMKill surprises. CPU can burst beyond requests but memory cannot.

**JVM Options per service:**
```yaml
JAVA_TOOL_OPTIONS: >-
  -XX:SharedArchiveFile=/app/application.jsa
  -XX:MaxRAMPercentage=75.0
  -XX:InitialRAMPercentage=50.0
  -XX:+UseContainerSupport
  -XX:+UseG1GC
```

---

## 24. Port Reference

| Service | Port | Protocol | Notes |
|---------|------|----------|-------|
| API Gateway | 8080 | HTTP | Main entry point |
| Reconciliation Worker | 8081 | HTTP | Batch processing |
| Notification Service | 8082 | HTTP/WS | WebSocket for real-time |
| Audit Service | 8083 | HTTP | Immutable logging |
| React Dashboard | 3000 (dev) / 80 (nginx) | HTTP | Vite dev / production |
| Keycloak | 8443 | HTTPS | OAuth2/OIDC |
| OPA | 8181 | HTTP | Policy decisions |
| PostgreSQL | 5433 | TCP | Financial ledger |
| Redis | 6379 | TCP | Cache + sessions |
| Kafka Brokers | 9092 | TCP | Event backbone |
| Kafka Schema Registry | 8081 | HTTP | Avro schemas |
| Zookeeper | 2181 | TCP | Kafka coordination |
| Temporal Server | 7233 | gRPC | Workflow engine |
| Temporal Web UI | 8088 | HTTP | Workflow dashboard |
| MinIO / S3 | 9000 | HTTP | Object storage |
| MinIO Console | 9001 | HTTP | Admin UI |
| Prometheus | 9090 | HTTP | Metrics collection |
| Grafana | 3000 | HTTP | Dashboards |
| Loki | 3100 | HTTP | Log aggregation |
| Tempo | 3200 | HTTP | Trace storage |
| OTel Collector (gRPC) | 4317 | gRPC | Trace/metric ingestion |
| OTel Collector (HTTP) | 4318 | HTTP | Alternative protocol |
| OTel Collector (Prom) | 8889 | HTTP | Prometheus metrics export |
| Istio Ingress | 443 | HTTPS | TLS termination |

---

## 25. Troubleshooting Guide

### Pods Stuck in Pending

**Symptom:** Pods remain in `Pending` state after deployment

```bash
kubectl describe pod <pod-name> -n finops-app
# Look for: "Insufficient cpu" or "Insufficient memory" in Events

# Fix: Scale nodes or reduce resource requests
kubectl top nodes
kubectl get pods -n finops-app -o wide
```

### CrashLoopBackOff on Java Services

**Symptom:** Container keeps restarting

```bash
# Check OOMKilled vs application error
kubectl describe pod <pod-name> -n finops-app | grep -A5 "Last State"

# If OOMKilled: increase memory limits
# If Exit Code 1: check application logs
kubectl logs <pod-name> -n finops-app --previous
```

### Kafka Consumer Lag Growing

**Symptom:** Messages accumulating, processing delayed

```bash
# Check consumer group lag
kubectl exec -it kafka-0 -n finops-platform -- \
  kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --describe --group reconciliation-group

# Fix: Scale worker replicas or check for processing bottleneck
kubectl scale deployment reconciliation-worker --replicas=3 -n finops-app
```

### JWT Token Validation Failed (401)

**Symptom:** `401 Unauthorized` after successful Keycloak login

```bash
# Verify Keycloak issuer URI matches gateway config
kubectl get configmap global-config -n finops-app -o yaml | grep KEYCLOAK

# Check JWK endpoint accessibility
kubectl exec -it api-gateway-<pod> -n finops-app -- \
  curl http://keycloak:8443/realms/finops/protocol/openid-connect/certs
```

### Temporal Workflow Stuck

**Symptom:** Workflow shows as `Running` but not progressing

```bash
# Check Temporal Web UI
kubectl port-forward svc/temporal-web 8088:8088 -n finops-platform
# Open http://localhost:8088 → find workflow → check Activity history

# Check worker registration
kubectl logs -l app=reconciliation-worker -n finops-app | grep "Temporal"
```

| HTTP Error | Common Cause | Quick Fix |
|------------|-------------|------------|
| **404** | Wrong path or service selector | `kubectl get ingress` + `kubectl get svc` |
| **502** | Backend pod not ready | Check readiness probes + `kubectl get pods` |
| **503** | Circuit breaker OPEN | Wait 30s or check downstream service health |
| **504** | Request timeout | Check Kafka lag or Temporal workflow status |


## 26. Resilience Key Performance Indicators (KPIs)

> Measurable benchmarks that prove the architecture is production-ready.

| KPI | Threshold | Pattern Required | Test Method |
|-----|-----------|-----------------|-------------|
| **KPI 1: Ingestion Throughput** | 50MB upload → HTTP 202 in < 500ms | Claim-Check (stream to MinIO, never buffer in RAM) | k6 load test with 500 concurrent users |
| **KPI 2: Queue Concurrency** | 10,000 events/sec through `outbox_events`, zero deadlocks | `FOR UPDATE SKIP LOCKED` + Hot Outbox Partitioning | PostgreSQL `pg_stat_activity` under sustained load |
| **KPI 3: Zero Data Loss** | Kill container mid-processing → resume from exact line, zero duplicates | Temporal heartbeat checkpoint + idempotent `UPSERT` | Chaos test with `docker kill` at 50% progress |

### KPI 1: Ingestion Throughput Architecture

The 500ms KPI requires understanding the **HTTP protocol constraint**: a server cannot send a final HTTP response (202 Accepted) while the client is still transmitting the request body. Attempting this severs the TCP connection (`Connection Reset by Peer`), corrupting the upload.

Therefore, two ingestion modes are supported:

#### Mode A: Stream-Through (Complete → Respond)

```
Client ──50MB CSV──► WebFlux Gateway ──Flux<DataBuffer>──► MinIO
                          │
                          ├── Backpressure: Netty ↔ S3AsyncClient
                          ├── Memory: 500 users × 8KB chunk = 4MB (flat)
                          ├── Upload completes (~5-30s depending on network)
                          ├── Publish ClaimCheckEvent (<1KB) → Kafka
                          └── Return HTTP 202 Accepted (after full upload)
```

> Best for: Server-to-server ingestion, batch ETL, internal pipelines where latency tolerance is higher.

#### Mode B: Pre-Signed URL (Recommended for 500ms KPI)

```
1. Client ──tiny JSON metadata──► WebFlux Gateway       (< 1KB)
2. Gateway ──generates──► MinIO Pre-Signed URL           (< 50ms)
3. Gateway ──returns──► HTTP 202 + Pre-Signed URL        (< 50ms) ✅ KPI MET
4. Client ──50MB CSV──► MinIO directly (bypasses Gateway)
5. MinIO webhook / client confirmation ──► Gateway
6. Gateway ──publishes──► Kafka ClaimCheckEvent
```

> Best for: Browser uploads, 500 concurrent analysts, strict 500ms SLA. The Gateway never touches the heavy payload.

> **💡 Flat memory test:** Under k6 load, if the JVM heap graph rises linearly with concurrent users, the streaming implementation has a buffering bug.

### KPI 2: Queue Concurrency — SKIP LOCKED Deep Dive

| Locking Strategy | SQL Syntax | Concurrency Behavior | Scalability |
|-----------------|------------|---------------------|-------------|
| No Lock | `SELECT...` | Race conditions, duplicate reads | ❌ Catastrophic |
| Pessimistic Blocking | `SELECT... FOR UPDATE` | Transactions block and queue | ❌ Severe Bottleneck |
| Pessimistic No Wait | `SELECT... FOR UPDATE NOWAIT` | Throws immediate exceptions | ⚠️ Requires complex retries |
| **Skip Locked** | `SELECT... FOR UPDATE SKIP LOCKED` | **Bypasses locked tuples silently** | ✅ True parallel execution |

**Advanced PostgreSQL Optimizations for 10K TPS:**

| Optimization | Impact | Mechanism |
|--------------|--------|-----------|
| Hot/Cold Outbox Partitioning | Critical | `PARTITION BY LIST` — PENDING partition stays small in RAM, PROCESSED grows infinitely cold |
| Partial Indexes | Critical | `CREATE INDEX ON outbox (created_at) WHERE status = 'PENDING'` — skips millions of processed rows |
| Batch LIMIT | Critical | `LIMIT 100` per poll — amortizes lock acquisition over batch |

### KPI 3: Zero Data Loss — Temporal Heartbeat Recovery

```
Activity starts → processes line 0 → heartbeat(0)
                → processes line 100,000 → heartbeat(100000)
                → processes line 500,000 → heartbeat(500000)
                💀 CONTAINER KILLED
Temporal detects heartbeat timeout
                → schedules retry on surviving worker
New worker starts → getHeartbeatDetails() → 500000
                  → seeks to line 500,001 in MinIO (byte-range request)
                  → resumes processing → completes
```

---

## 27. Temporal Event History Limits

> Hard constraints that dictate chunking and ContinueAsNew strategies.

| Limit | Value | Consequence |
|-------|-------|-------------|
| **Max events per workflow** | 51,200 events | Workflow terminates with history size error |
| **Warning threshold** | 10,240 events / 10MB | Server emits system warning |
| **gRPC payload limit** | 4MB default | Cannot pass large CSV content as workflow input |
| **Recommended threshold** | ~10,000 events | Trigger `ContinueAsNew` before hitting limits |

**ContinueAsNew Pattern:**

When a workflow's event history approaches the 10,000-event threshold, `ContinueAsNew` atomically completes the current execution and starts a new instance with a fresh event history, passing the current byte offset forward. This elegantly circumvents the 50,000-event limit while maintaining the seamless illusion of a single, infinitely long-running batch job.

> **💡 Never pass the CSV payload as a workflow argument.** Always pass only the MinIO URI (Claim-Check). The Activity streams the file directly from object storage.

---

## 28. Testing Architecture

### Testing Pyramid

```
                    ┌─────────┐
                    │  Chaos  │  LitmusChaos: kill infra, verify recovery
                   ┌┴─────────┴┐
                   │   Load    │  k6: 500 VUs, Pre-Signed URL, P99 < 500ms
                  ┌┴───────────┴┐
                  │  Contract   │  Pact / Spring Cloud Contract (PLANNED)
                 ┌┴─────────────┴┐
                 │  Integration  │  Testcontainers (PostgreSQL, Kafka)
                ┌┴───────────────┴┐
                │   Unit Tests    │  JUnit 5 + Mockito + Temporal Testing
                └─────────────────┘
```

### Test Coverage Matrix

| Module | Tests | Key Test Classes | Infrastructure |
|--------|-------|-----------------|----------------|
| **API Gateway** | 15 | `BatchIngestionControllerTest`, `FileValidationServiceTest`, `ClaimCheckServiceTest` | Mockito, StepVerifier |
| **Reconciliation Worker** | 24 | `MatchingEngineTest`, `MatchStrategyTest` (17), `TransactionRepositoryTest`, `ReconciliationWorkflowTest` (3) | Testcontainers, Temporal Testing |
| **Audit Service** | 3 | `AuditServiceTest` | Mockito |
| **Notification Service** | 4 | `NotificationServiceTest` | Mockito |
| **Total** | **46** | | |

### Temporal Workflow Testing with `TestWorkflowExtension`

Temporal workflows are **deterministic state machines** replayed from immutable event history. Testing them requires isolating the orchestration logic from activity execution.

```java
// In-memory Temporal server — no live Temporal required
@RegisterExtension
public static final TestWorkflowExtension testWorkflow =
        TestWorkflowExtension.newBuilder()
                .setWorkflowTypes(ReconciliationWorkflowImpl.class)
                .setDoNotStart(true)
                .build();

@Test
void shouldExecuteAllStepsInOrder(
        TestWorkflowEnvironment env, Worker worker, ReconciliationWorkflow workflow) {
    ReconciliationActivities activities = mock(ReconciliationActivities.class);
    worker.registerActivitiesImplementations(activities);
    env.start();
    workflow.process(batchId);
    // Mockito inOrder proves DAG execution sequence
    var inOrder = inOrder(activities);
    inOrder.verify(activities).downloadAndParseFile(batchId);
    inOrder.verify(activities).runMatchingEngine(batchId);
    inOrder.verify(activities).updateBatchStatus(batchId, "COMPLETED", 42, 0, 0);
    inOrder.verify(activities).publishCompletionEvent(batchId);
}
```

| Testing Paradigm | Mechanism | Architectural Benefit |
|------------------|-----------|-----------------------|
| Deterministic Isolation | Mock `ReconciliationActivities` | Prevents non-deterministic code from corrupting workflow replay history |
| Lifecycle Management | JUnit 5 `TestWorkflowExtension` | Automates in-memory server provisioning and dependency injection |
| Sequence Verification | Mockito `inOrder.verify()` | Mathematically proves the DAG execution order, eliminating race conditions |
| Failure Compensation | Throw exceptions from mocked activities | Validates graceful degradation and prevents false positive event publications |

### Strategy Pattern Testing

Each `MatchStrategy` implementation is tested independently with `@Nested` test classes inside `MatchStrategyTest`:

| Strategy | Tests | Coverage |
|----------|-------|----------|
| `ExactMatchStrategy` | 6 | Same/diff amount, same source, counterparty +3%, ref +2%, cap at 100% |
| `FuzzyMatchStrategy` | 6 | ±0.5% tolerance, 3-day window, counterparty substring, confidence calc |
| `RuleBasedMatchStrategy` | 5 | Weighted scoring, threshold 65, full 100pts, same source rejection |

### High-Fidelity Integration Testing with Testcontainers

> H2 is an anti-pattern for PostgreSQL-specific features (JSONB, SKIP LOCKED, window functions).

| Approach | Fidelity | Lifecycle | Risk |
|----------|----------|-----------|------|
| In-Memory (H2) | Poor | JVM-managed | High — masks SQL dialect drift |
| Shared Staging DB | High | Manual / static | High — data mutation conflicts |
| **Testcontainers** | **Absolute parity** | **Automated via Ryuk** | **Low — isolated, reproducible** |

**Mechanism:** `@DynamicPropertySource` intercepts the container's random port and injects the JDBC URL into Spring's `ApplicationContext`, overriding static configs. The Ryuk container monitors the JVM lifecycle and auto-removes orphaned containers.

### Liquibase Distributed Lock Recovery

When multiple service instances boot simultaneously, Liquibase uses the `DATABASECHANGELOGLOCK` table to prevent concurrent migrations. If a process is terminated while holding the lock (OOM kill, pod eviction), the lock is stuck permanently.

**Recovery procedure:**
```sql
-- Emergency: Release stale Liquibase lock
UPDATE DATABASECHANGELOGLOCK SET LOCKED = 0, LOCKGRANTED = NULL, LOCKEDBY = NULL WHERE ID = 1;
```

> **⚠️ Add this to operational runbooks.** "Waiting for changelog lock" during deployment is almost always a stale lock.

---

## 29. Synthetic Data & Adversarial Testing Strategy

### PCI-DSS Compliance Constraint

> PCI-DSS 4.0 Requirement 6.4 prohibits real financial data in non-production environments. All test data must be synthetically generated.

### Data Generation Pipeline

| Generator | Ecosystem | Performance | Verdict |
|-----------|-----------|-------------|---------|
| Python Faker (naive) | Python | GIL-limited, OOM risk | ❌ |
| Python Faker (optimized) | Python | ProcessPoolExecutor + chunked writes | ⚠️ |
| **Java Datafaker 1.7+** | Java | `FakeStream` + `CsvTransformer` + NIO | ✅ 10-100x faster |
| **SyntheticDataGenerator** (in-project) | Java | `BufferedWriter` + `BigDecimal` + CLI | ✅ Constant memory |

### Generation Performance Optimization

> **⚠️ `String.format()` is a GC pressure bomb.** At 50M rows, it creates hundreds of millions of short-lived objects in Eden space, triggering constant minor GC pauses.

| Approach | Mechanism | GC Overhead at 50M Rows |
|----------|-----------|------------------------|
| `String.format()` | Regex parsing + argument boxing per call | ❌ Massive Eden churn |
| **`StringBuilder.append()`** | Single reusable buffer, `setLength(0)` per row | ✅ Near-zero allocation |

### Poison Pill Injection Matrix

| Poison Pill | Target Behavior | Expected Result |
|-------------|----------------|-----------------|
| Missing mandatory fields (e.g., Transaction Reference) | Parser strictness + DLQ routing | Bad row → Dead Letter Queue, remaining rows continue |
| Micro-penny rounding (`$0.0001` discrepancy) | `DECIMAL(19,4)` precision logic | Flagged as reconciliation exception, not silently absorbed |
| Duplicate transaction IDs | Idempotency (`UPSERT` / `enable.idempotence=true`) | Processed exactly once, no ledger inflation |
| Timestamp mismatches (timezone drift, millisecond offset) | Fuzzy matching / UTC normalization | Matched within 24-hour clearing window tolerance |

### Financial Topology: Beyond Simple 1:1 Matching

The current generator creates perfect 1:1 BANK↔ERP pairs. Real-world finance has complex cardinality that the matching engine must handle:

| Anomaly | Generation Mechanism | Target Reconciliation Capability |
|---------|---------------------|----------------------------------|
| **1:Many Aggregation** | Generate N ERP invoices, then 1 bank settlement with `amount = sum(invoices)` | Subset-sum aggregation and bulk matching algorithms |
| **Many:Many Netting** | Multiple invoices paid by multiple fragmented bank deposits netting to same total | Cross-reference netting with tolerance windows |
| **Settlement Delay** | Bank date = ERP date + `random(1..3)` business days, skip weekends/holidays | Window-based date queries across temporal gaps |
| **Text Degradation** | Drop vowels, truncate at 35 chars, append routing codes (e.g., `"ACME Corp"` → `"ACM CRP/RTG-0042"`) | Levenshtein distance, trigram similarity, NLP-based fuzzy matching |
| **Processing Fees** | Bank amount = ERP amount × (1 - interchange rate, e.g., 2.85%) | Variance tolerance with automatic expense journal booking |
| **Chargebacks** | Negative amount with identical reference ID, referencing previously cleared transaction | Historical reversal handling and period re-opening |
| **FX Spread** | Bank amount in settlement currency, ERP in transaction currency with applied spread | Multi-currency reconciliation with rate tolerance |

```
┌─────────────── REAL-WORLD DATA TOPOLOGY ───────────────┐
│                                                          │
│  ERP Side (Internal)           Bank Side (External)     │
│  ─────────────────            ──────────────────        │
│                                                          │
│  Invoice #1:  $100.00  ─┐                               │
│  Invoice #2:  $250.00   ├──►  Settlement: $341.50       │
│  Invoice #3:  $  0.50  ─┘     (sum - 2.5% fee)         │
│                                Date: ERP + 2 biz days   │
│                                Ref: "ACM CRP" (truncated)│
│                                                          │
│  ✅ Matching engine must:                                │
│     1. Aggregate $100 + $250 + $0.50 = $350.50          │
│     2. Apply fee tolerance: $350.50 × 0.975 = $341.74  │
│     3. Fuzzy-match within $0.24 variance                │
│     4. Expand date window by +3 business days           │
│     5. Fuzzy-match "ACME Corp" → "ACM CRP"             │
└──────────────────────────────────────────────────────────┘
```

---

## 30. Load & Chaos Testing Architecture

### Architecture: Pre-Signed URL Two-Step Test

The load test must accurately benchmark the **decoupled ingestion architecture**, not the legacy monolithic upload pattern. The test validates two independent metrics:

```
┌──────────────────────────────────────────────────────────────┐
│            k6 PRE-SIGNED URL LOAD TEST FLOW                   │
├──────────────────────────────────────────────────────────────┤
│                                                                │
│  STEP 1: CONTROL PLANE (API Gateway)                          │
│  ─────────────────────────────────────                        │
│  POST /api/v1/batches/pre-signed-url                          │
│  Body: { "filename": "...", "sizeBytes": N }    (< 1KB)      │
│  → Measure: gatewayRes.timings.duration                       │
│  → KPI: P99 < 500ms                                           │
│                                                                │
│  STEP 2: DATA PLANE (MinIO Direct)                            │
│  ─────────────────────────────────                            │
│  PUT <pre-signed-url>                                          │
│  Headers: Content-Type: text/csv                               │
│           x-amz-content-sha256: UNSIGNED-PAYLOAD  ← MANDATORY│
│  Body: 50MB binary CSV                                         │
│  → Measure: minioRes.timings.duration                         │
│                                                                │
│  ⚠️ Gateway is BYPASSED during Step 2                         │
└──────────────────────────────────────────────────────────────┘
```

### k6 Memory Management: The 25GB Crash Prevention

> **⚠️ Critical:** k6 spawns an **isolated JavaScript VM per Virtual User**. Even `open()` in the init context is executed once **per VM**, not once globally.

| Memory Strategy | Allocation per VU | Total for 500 VUs (50MB file) | Stability |
|----------------|-------------------|-------------------------------|-----------|
| `open()` inside `default` | 50MB + dynamic | > 25 GB | ❌ Guaranteed OOM crash |
| `open()` in global init | 50MB (per-VM copy) | ~ 25 GB | ❌ Guaranteed OOM crash |
| **`SharedArray` + binary `'b'` flag** | Pointer reference only | ~ 150 MB overhead | ✅ Highly stable |
| `k6/experimental/fs` | OS file buffer | Negligible | ✅ Optimal (experimental) |

```javascript
// ✅ CORRECT: Single copy in Go memory, shared via pointer references
import { SharedArray } from 'k6/data';
const sharedPayload = new SharedArray('csv', function() {
    return [open('./synthetic-50mb-ledger.csv', 'b')];  // 'b' = binary ArrayBuffer
});
```

> **💡 The `'b'` flag is critical.** Without it, k6 interprets the file as a UTF-8 string, causing massive GC thrashing from scanning 50MB contiguous string objects per VU.

### Telemetry Precision: `Response.timings` vs `Date.now()`

| Method | Precision | Under 500 VU Load | Includes |
|--------|-----------|-------------------|----------|
| `Date.now()` delta | ❌ Integer ms, event loop bound | Inflated by JS thread starvation (10-100ms drift) | DNS + TLS + JS overhead |
| **`response.timings.duration`** | ✅ Go socket-layer, sub-ms | Immune to JS event loop lag | `sending + waiting + receiving` only |

```javascript
// ❌ WRONG: Subject to JS event loop lag and GC pauses
const start = Date.now();
const res = http.post(...);
latency.add(Date.now() - start);  // Artificially inflated under load

// ✅ CORRECT: Measured at the Go net/http transport layer
latency.add(res.timings.duration);  // Pure network + server processing time
```

The `Response.timings` object decomposes the request lifecycle:

| Timing Property | Definition | Diagnostic Use |
|----------------|-----------|----------------|
| `blocked` | Waiting for TCP connection slot | Load generator exhaustion |
| `connecting` | TCP handshake duration | NAT gateway / LB queueing |
| `tls_handshaking` | TLS negotiation | SSL termination overhead |
| `sending` | Writing HTTP payload to socket | Client outbound bandwidth |
| **`waiting`** | **Time-to-First-Byte (TTFB)** | **Pure application processing time** |
| `receiving` | Reading response from socket | Inbound bandwidth |

### SigV4 Cryptographic Header: `UNSIGNED-PAYLOAD`

Pre-Signed URLs generated without payload hashing **require** the client to declare `x-amz-content-sha256: UNSIGNED-PAYLOAD`. Without this header, MinIO defaults to signature verification and returns `403 SignatureDoesNotMatch`.

| Signature Component | Gateway Action (Step 1) | Client Action (Step 2) | Mismatch Result |
|--------------------|------------------------|----------------------|-----------------|
| Payload Hash | Signs with `UNSIGNED-PAYLOAD` | Sends `x-amz-content-sha256: UNSIGNED-PAYLOAD` | `SignatureDoesNotMatch` (403) |
| Content-Type | Signs with `text/csv` | Sends `Content-Type: text/csv` | `SignatureDoesNotMatch` (403) |
| HTTP Method | Signs `PUT` | Executes `PUT` | `MethodNotAllowed` (405) |

### P99 Percentile Configuration

> **⚠️ k6 does NOT calculate P99 by default.** The default `summaryTrendStats` only includes `avg, min, med, max, p(90), p(95)`. Accessing `data.metrics.X.values['p(99)']` returns `undefined` → summary shows `0.00ms`.

```javascript
export const options = {
    // Explicitly command the Go engine to calculate p(99)
    summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
    thresholds: {
        'gateway_latency_ms': ['p(99)<500'],  // KPI 1: automated quality gate
        'upload_success': ['rate>0.99'],
    },
};
```

### Control Flow: `fail()` vs Silent Expressions

```javascript
// ❌ WRONG: `0;` is a valid JS expression that does NOTHING — execution continues
if (!success) { 0; }  // MinIO block runs with undefined URL → GoError crash

// ❌ PARTIAL: return exits default() but doesn't increment failure metrics
if (!success) { return; }

// ✅ CORRECT: fail() aborts iteration, logs message, increments failure counter
import { fail } from 'k6';
if (!success) { fail(`Gateway failed: Status=${res.status}`); }
```

### Infrastructure Tuning for High-Concurrency Tests

When running 500 VUs with 50MB payloads (25GB aggregate), the **load generator machine** itself becomes the bottleneck:

| Constraint | Symptom | Fix |
|-----------|---------|-----|
| **NIC Saturation** | 1Gbps NIC caps at ~125 MB/s — upload times inflate | Use 10Gbps+ instance or distributed k6 cluster |
| **Ephemeral Port Exhaustion** | `EADDRNOTAVAIL` errors | `sysctl -w net.ipv4.ip_local_port_range="1024 65535"` |
| **TIME_WAIT Socket Accumulation** | Connection failures under rapid iteration | `sysctl -w net.ipv4.tcp_tw_reuse=1` |
| **File Descriptor Limit** | Too many open files | `ulimit -n 250000` |
| **CPU Waste on Response Parsing** | Unnecessary response body allocation | `discardResponseBodies: true` in options |

### k6 v0.57+ Native TypeScript Support

As of k6 v0.57 (early 2025), k6 supports `.ts` files natively — no Webpack, Babel, or Node.js build pipeline required:

```bash
# Direct execution — k6 transpiles TypeScript internally
k6 run load-test.ts
```

> **💡 Benefits:** IDE autocompletion for `http`, `check`, `sleep` modules. Type safety bridges the gap for Java developers who prefer compiled-language strictness.

### CI/CD Automated Quality Gates

The `thresholds` block transforms the k6 script into an automated enforcement mechanism:

```
┌──────────────────────────────────────────────────────────┐
│  k6 run load-test.ts                                      │
│  ├── P99 Gateway Latency < 500ms?  → YES → exit code 0   │
│  ├── Upload Success Rate > 99%?    → YES → exit code 0   │
│  └── ANY threshold breached?       → exit code 99         │
│       → Jenkins/GitHub Actions interprets non-zero exit   │
│       → Build FAILS → Deployment BLOCKED                  │
└──────────────────────────────────────────────────────────┘
```

### Grafana k6 Success Criteria

**Scenario:** 500 concurrent Financial Analysts uploading 50MB CSV files for 10 minutes.

| Metric | Threshold | Failure Signal |
|--------|-----------|----------------|
| CPU Utilization | < 80% | Blocking I/O in upload path |
| JVM Heap Memory | **Flat** (no linear growth) | In-memory file buffering anti-pattern |
| HTTP 202 Response Time | p99 < 500ms | Synchronous processing in request thread |
| Error Rate | < 0.1% | Circuit breaker or Kafka unavailability |

### Chaos Engineering Protocol

> Verify the system maintains data integrity when infrastructure is catastrophic.

**Test:** Randomly `docker kill` Kafka and PostgreSQL containers for 5-second intervals while data flows through the Outbox relay and Temporal processes CSV files.

| When This Dies | Expected Behavior |
|----------------|-------------------|
| **PostgreSQL** | Gateway continues accepting files to MinIO. Outbox relay pauses. Circuit breakers return 503. |
| **Kafka** | Outbox events buffer safely in PostgreSQL. No data loss. Relay resumes when Kafka recovers. |
| **Worker Container** | Temporal detects heartbeat timeout. Reschedules Activity on surviving worker. Resumes from last checkpoint. |
| **Temporal Server** | Active workflows PAUSE (not FAIL). Auto-resume when Temporal reconnects to its persistence layer. |

> **💡 If ANY workflow shows as FAILED (rather than retrying), or if ANY record is lost/duplicated during the outage, the idempotency or transaction boundaries are fundamentally broken.**

---

## 31. Reactive Ingestion Pipeline Architecture

> Consolidated from two architectural research documents analyzing Spring WebFlux file upload mechanics, HTTP protocol semantics, and memory management for high-concurrency payloads.

### Why WebFlux Over MVC

The API Gateway uses **Spring WebFlux** (Reactor Netty) instead of **Spring Web MVC** (Apache Tomcat) for a single reason: the **event-loop concurrency model**.

| Dimension | Spring Web MVC (Tomcat) | Spring WebFlux (Netty) |
|-----------|------------------------|----------------------|
| **Concurrency model** | Thread-per-request (synchronous) | Event-loop (non-blocking) |
| **Default thread pool** | 200 platform threads | CPU core count (~8-16) |
| **500 concurrent uploads** | First 200 proceed, 300 queue, total thread memory overhead: **500-1000MB** | All 500 handled by ~12 threads, overhead: **~16MB** |
| **Blocked thread state** | Threads idle while waiting for network I/O | Threads never block — `epoll`/`kqueue` multiplexing |
| **Payload memory (500 × 50MB)** | Up to 25GB if buffered in heap | **4MB** (500 × 8KB `DataBuffer` chunk) |

### Clarification: The Tomcat Memory Myth

> **⚠️ Important nuance:** Default Spring Boot sets `spring.servlet.multipart.file-size-threshold=0`, meaning Tomcat **spools files to disk** (`/tmp`), NOT to JVM heap. The "Tomcat buffers in memory → OOM" claim is a common misconception.

Tomcat's actual failure mode under 500 × 50MB is **disk I/O saturation** and **thread starvation**, not direct heap exhaustion:

| Failure Mechanism | Cause |
|-------------------|-------|
| Thread starvation | 200 threads blocked on slow network I/O, 300 users queued |
| Disk flood | 25GB written to `/tmp`, read back for forwarding — doubles I/O |
| Container crash | Kubernetes pods with limited ephemeral storage → `ENOSPC` |
| Context switching | 500 platform threads × 1-2MB stack each = massive CPU overhead |

WebFlux avoids **all** of these by never allocating threads per request and never touching disk.

### The Reactive Stream: `Flux<DataBuffer>` to MinIO

```
Network Socket → Netty reads 8KB chunk → DataBuffer
    → Flux<DataBuffer> → map to Flux<ByteBuffer>
    → AsyncRequestBody.fromPublisher()
    → S3AsyncClient.putObject()
    → CompletableFuture<PutObjectResponse>
    → DataBufferUtils.release() → memory freed
```

**Key mechanics:**

1. **`FilePart.content()`** returns a `Flux<DataBuffer>` — the file as a stream of 4-8KB chunks
2. **`AsyncRequestBody.fromPublisher()`** bridges Spring's reactive stream to AWS SDK v2
3. **`S3AsyncClient`** uses Netty underneath — fully non-blocking end-to-end
4. **No intermediate disk** — bytes flow from inbound socket → outbound socket

### Backpressure: The Safety Valve

```
MinIO slow? → S3AsyncClient signals backpressure
           → WebFlux Flux pauses emission
           → Netty reduces TCP read rate from socket
           → TCP window shrinks → client browser slows upload
```

The Reactive Streams `request(n)` protocol ensures the Gateway **never reads more data than it can dispatch**. This is the mathematical guarantee behind the flat memory graph.

### Flat Memory Graph — Mathematical Proof

| Model | Formula | 500 Users × 50MB |
|-------|---------|-------------------|
| **MVC (worst case)** | `Users × FileSize` | 500 × 50MB = **25,000MB** |
| **MVC (disk spool)** | `Users × ThreadStack` + disk I/O | 500 × 2MB = **1,000MB** + 25GB disk |
| **WebFlux** | `Users × ChunkSize` | 500 × 8KB = **4MB** |

The WebFlux memory ceiling is strictly bounded by `concurrent_connections × buffer_size`, completely independent of total file size.

### Critical Anti-Patterns

> These mistakes silently defeat the entire reactive pipeline:

| Anti-Pattern | What Happens | How to Avoid |
|-------------|-------------|--------------|
| `DataBufferUtils.join()` | Aggregates **entire file** into one buffer → 50MB in heap → OOM | Stream chunk-by-chunk, never join |
| `MultipartFile.getBytes()` | Loads file from temp disk into contiguous `byte[]` → heap explosion | Use `FilePart.content()` instead |
| `ContentCachingRequestWrapper` | Caches entire HTTP body for logging/audit → 50MB in RAM | Never wrap upload requests |
| AWS CRT HTTP client | Aggressively buffers direct memory under slow consumers | Use **Netty HTTP client** for `S3AsyncClient` |
| Logging request body | Interceptors that log `@RequestBody` serialize entire payload | Exclude upload endpoints from body logging |

### Pre-Signed URL: The Optimal Path

For browser-based uploads requiring the 500ms SLA, the Gateway should **never touch the file payload**:

```java
// 1. Client sends metadata (< 1KB)
@PostMapping("/api/v1/batches/initiate")
public Mono<ResponseEntity<UploadTicket>> initiateUpload(@RequestBody UploadMetadata metadata) {
    return minioClient.presignPutObject(...)    // Generate signed URL (< 50ms)
        .map(url -> ResponseEntity
            .accepted()                          // HTTP 202 (< 50ms total)
            .body(new UploadTicket(url, batchId)));
}

// 2. Client uploads 50MB directly to MinIO using the pre-signed URL
// 3. MinIO webhook → Gateway publishes Kafka ClaimCheckEvent
```

This pattern achieves true sub-50ms response times regardless of file size, because the Gateway only handles a tiny metadata JSON — the heavy payload bypasses it entirely.

---

## 32. Matching Engine Strategy Pattern

> Refactored from monolithic `MatchingEngine` to an extensible Strategy pattern. New algorithms can be added by implementing `MatchStrategy` and annotating with `@Component`.

### Architecture

```
┌──────────────────────────────────────────────────────────────┐
│                     MatchingEngine                             │
│                                                                │
│  Accepts: List<MatchStrategy> (sorted by priority)            │
│  Behavior: Iterates strategies in priority order              │
│            First strategy that returns matches() = true WINS  │
│                                                                │
│  ┌──────────────────┐  ┌──────────────────┐  ┌────────────┐ │
│  │ ExactMatchStrategy│  │RuleBasedMatch    │  │FuzzyMatch  │ │
│  │ Priority: 1       │  │Strategy          │  │Strategy    │ │
│  │                   │  │Priority: 2       │  │Priority: 3 │ │
│  │ Exact amount +    │  │Weighted scoring  │  │±0.5% amount│ │
│  │ exact date +      │  │(40+25+15+10+10)  │  │3-day window│ │
│  │ opposite source   │  │threshold ≥ 65    │  │counterparty│ │
│  │                   │  │                  │  │substring   │ │
│  │ Confidence: 85%+  │  │Confidence: score%│  │Confidence: │ │
│  │ +3% counterparty  │  │                  │  │weighted sum│ │
│  │ +2% reference     │  │                  │  │            │ │
│  └──────────────────┘  └──────────────────┘  └────────────┘ │
└──────────────────────────────────────────────────────────────┘
```

### MatchStrategy Interface

```java
public interface MatchStrategy {
    boolean matches(Transaction a, Transaction b);
    double  confidence(Transaction a, Transaction b);
    int     priority();      // Lower = higher priority
    String  strategyName();
}
```

### Strategy Scoring Details

#### ExactMatchStrategy (Priority 1)

| Criterion | Rule | Effect |
|-----------|------|--------|
| Amount | `a.amount == b.amount` | Must match exactly |
| Date | `a.date == b.date` | Must match exactly |
| Source Type | Opposite (`BANK` ↔ `ERP`) | Must be opposite |
| Counterparty | Same counterparty string | +3% confidence bonus |
| Reference | Same transaction reference | +2% confidence bonus |
| Base confidence | — | 85% (capped at 100%) |

> **Backward compatible:** Produces identical results to the original monolithic `MatchingEngine`.

#### RuleBasedMatchStrategy (Priority 2)

| Criterion | Weight | Condition |
|-----------|--------|-----------|
| Amount | 40 pts | Exact match |
| Date | 25 pts | Exact match |
| Source Type | 15 pts | Opposite (`BANK` ↔ `ERP`) |
| Counterparty | 10 pts | Same counterparty |
| Reference | 10 pts | Same reference |
| **Threshold** | **≥ 65 pts** | Below = no match |

> Confidence = `totalScore / 100.0` (e.g., 75 pts → 75% confidence).

#### FuzzyMatchStrategy (Priority 3)

| Criterion | Tolerance | Rule |
|-----------|-----------|------|
| Amount | ±0.5% | `abs(a - b) / max(a, b) ≤ 0.005` |
| Date | 3-day window | `abs(a.date - b.date) ≤ 3 days` |
| Counterparty | Substring | `a.contains(b)` or `b.contains(a)` |
| Source Type | Opposite | Must be `BANK` ↔ `ERP` |

> Confidence = weighted sum of closeness ratios (amount distance, date proximity, counterparty match).

### Extensibility

Adding a new strategy requires only:

1. Implement `MatchStrategy` interface
2. Annotate with `@Component`
3. Spring auto-injects into `MatchingEngine`'s `List<MatchStrategy>`
4. `priority()` determines evaluation order

```java
@Component
public class MLMatchStrategy implements MatchStrategy {
    @Override public int priority() { return 4; }  // After fuzzy
    @Override public boolean matches(Transaction a, Transaction b) {
        // TensorFlow Serving inference via gRPC
    }
}
```

---

## 33. Identifier Generation Architecture

### The `UUID.randomUUID()` Thread Contention Problem

> **⚠️ Common misconception:** The bottleneck is NOT Linux entropy exhaustion (myth since kernel 5.19). It's the `synchronized` block inside OpenJDK's `SecureRandom`.

```
UUID.randomUUID()
  └── SecureRandom.nextBytes()         ← GLOBALLY SHARED instance
       └── synchronized (this) {        ← INTRINSIC LOCK
              provider.engineNextBytes() ← Only 1 thread at a time
           }
```

Under 500 concurrent threads, this single lock creates massive contention:

| Scenario | Implementation | Avg Latency (ns) | Throughput (ops/sec) | Scaling |
|----------|---------------|-------------------|---------------------|---------|
| Single Thread | `UUID.randomUUID()` | ~245 | 4.1M | — |
| Multi-Thread (500) | `UUID.randomUUID()` | ~862 | 1.2M | ❌ 15-20x degradation |
| Single Thread | `ThreadLocalRandom` | ~15 | 68.8M | — |
| Multi-Thread (500) | `ThreadLocalRandom` | ~14 | 69.4M | ✅ Lock-free, linear |

### The Birthday Paradox: Why 64-bit Random IDs Are Dangerous

Replacing 128-bit UUIDs with 64-bit `ThreadLocalRandom.nextLong()` introduces **mathematically guaranteed collisions** at scale:

$$P(\text{collision}) \approx 1 - e^{-n^2 / 2N}$$

Where `n` = number of generated IDs, `N` = `2^64` ≈ 18.4 quintillion.

| Generated Rows | Collision Probability | Risk Level |
|----------------|----------------------|------------|
| 1 million | ~0.000003% | ✅ Safe |
| 50 million | ~0.0068% | ⚠️ Borderline |
| 1 billion | **~2.66%** | ❌ Dangerous for financial data |
| 10 billion | **~73%** | ❌ Mathematical certainty |

> In financial systems, a single primary key collision = database constraint violation → rejected settlement batch → corrupted reconciliation state.

### Recommended: Time-Sorted Identifiers

| Architecture | Bits | Sortable | Collision Risk @1B | Generation Performance |
|-------------|------|----------|--------------------|----------------------|
| `UUID.randomUUID()` | 128 | ❌ Random | Negligible | ❌ Synchronized lock |
| `ThreadLocalRandom.nextLong()` | 64 | ❌ Random | **2.66%** | ✅ Lock-free |
| **UUIDv7** | 128 | ✅ Chronological | Negligible | ✅ Lock-free (modern libs) |
| **TSID** | 64 | ✅ Chronological | **Zero** (node-managed) | ✅ Lock-free |

#### UUIDv7 Structure (128-bit)

```
┌──────────────────────────────────────────────────────────┐
│  48-bit Unix Epoch ms  │ ver │  4-bit │ var │  62-bit   │
│  (time-sorted)         │  7  │ random │  2  │  random   │
└──────────────────────────────────────────────────────────┘
```

- **Time-sorted:** Sequential inserts prevent B-tree page splits → 30-50% write throughput improvement
- **Lock-free:** Modern Java libraries (e.g., `com.github.f4b6a3:uuid-creator`) use `ThreadLocalRandom` internally
- **128-bit:** Retains full collision resistance of standard UUIDs

#### TSID Structure (64-bit)

```
┌──────────────────────────────────────────────────┐
│  42-bit Custom Epoch ms │  10-bit Node │ 12-bit  │
│  (decades of space)     │  ID          │ Counter │
└──────────────────────────────────────────────────┘
```

- **Zero collisions:** Counter increments within same millisecond + node coordination
- **8 bytes:** Half the storage of UUIDs, ideal for high-volume financial records
- **4,096 IDs/ms/node:** `2^12` counter space = ~4M unique IDs per second per node

> **💡 Recommendation for FinOps:** Use **UUIDv7** for primary keys (collision-safe, time-sorted, drop-in UUID replacement). Use **TSID** if storage optimization is critical and node coordination is feasible.

---

<div align="center">

*"Architecture is the set of decisions you wish you had made earlier."*

---

**Distributed FinOps Reconciliation Engine** · Architecture Document · 2026

</div>

