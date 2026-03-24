# ADR-001: Reactive WebFlux for API Gateway

**Status:** Accepted  
**Date:** 2026-03-04

## Context
The API Gateway handles file uploads to MinIO. In a traditional Spring MVC (Tomcat) architecture,
each upload occupies a thread for the entire transfer duration, limiting concurrent uploads to the
thread pool size (~200 threads).

## Decision
Use **Spring WebFlux** (Netty) for the API Gateway with `FilePart` reactive streaming and
`S3AsyncClient` for non-blocking MinIO uploads.

## Consequences
- **Positive:** 500 concurrent uploads × 8KB buffer = 4MB total heap (vs. 500 × file size in MVC)
- **Positive:** Sub-50ms Gateway response times for Pre-Signed URL endpoint
- **Negative:** Cannot use JPA/JDBC in the API Gateway (blocking); batch queries live in the Worker
- **Negative:** Steeper learning curve for developers unfamiliar with reactive programming
---

# ADR-002: Claim-Check Pattern for File Ingestion

**Status:** Accepted  
**Date:** 2026-03-04

## Context
Batch reconciliation files (CSV/XLSX) range from KB to GB. Sending file content through Kafka
would cause broker memory pressure and violate the 1MB default message size limit.

## Decision
Use the **Claim-Check pattern**: store the file in MinIO (object storage), publish only the
MinIO object key as a Kafka event. The Worker retrieves the file using the key.

## Consequences
- **Positive:** Kafka messages are < 1KB regardless of file size
- **Positive:** Files are stored durably in MinIO with date-partitioned keys
- **Negative:** Two-phase operation (upload then publish) requires careful error handling
---

# ADR-003: Temporal for Workflow Orchestration

**Status:** Accepted  
**Date:** 2026-03-04

## Context
Reconciliation involves multiple steps (download, parse, match, update status, publish).
Failures at any step require retries, checkpointing, and visibility into workflow state.

## Decision
Use **Temporal** for workflow orchestration with `ContinueAsNew` for large batches and
heartbeat checkpointing for long-running activities.

## Consequences
- **Positive:** Built-in retry policies, timeout handling, and workflow history
- **Positive:** Heartbeat checkpointing enables resume-from-last-chunk on activity failure
- **Positive:** Temporal Test Server enables deterministic workflow testing
- **Negative:** Additional infrastructure dependency (Temporal server + database)
- **Negative:** Mockito annotation conflict with `@ActivityMethod` requires `withoutAnnotations()`
---

# ADR-004: Strategy Pattern for Matching Engine

**Status:** Accepted  
**Date:** 2026-03-04

## Context
Transaction matching requires multiple algorithms: exact match (amount + date + ref),
rule-based (configurable tolerance), and fuzzy match (Levenshtein distance on counterparty names).

## Decision
Use the **Strategy pattern** with a `MatchStrategy` interface and three implementations:
`ExactMatchStrategy`, `RuleBasedMatchStrategy`, `FuzzyMatchStrategy`. The engine iterates
strategies in priority order, stopping at the first match.

## Consequences
- **Positive:** New matching algorithms can be added without modifying existing code (OCP)
- **Positive:** Each strategy is independently testable
- **Negative:** Strategy selection logic must be maintained as new strategies are added
---

# ADR-005: Pre-Signed URLs for Production File Upload

**Status:** Accepted  
**Date:** 2026-03-04

## Context
Stream-through uploads (file passes through the API Gateway to MinIO) work but create a
bottleneck: the Gateway's NIC bandwidth limits throughput, and each connection is occupied
for the entire transfer.

## Decision
Implement **Pre-Signed URL uploads**: the Gateway generates a signed PUT URL (< 1ms, in-memory
HMAC-SHA256), and the client uploads directly to MinIO. Both modes coexist.

## Consequences
- **Positive:** Gateway response time drops to < 50ms (no file I/O)
- **Positive:** Client gets full MinIO NIC bandwidth for uploads
- **Positive:** S3Presigner makes zero network calls (pure cryptographic signing)
- **Negative:** Client must handle the two-step flow (initiate → upload)
- **Negative:** Requires `x-amz-content-sha256: UNSIGNED-PAYLOAD` header on client side
