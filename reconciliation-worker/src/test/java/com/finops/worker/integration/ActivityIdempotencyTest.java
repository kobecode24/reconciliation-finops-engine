package com.finops.worker.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.service.TransactionBatchWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Activity Idempotency Integration Tests — verifies the UUIDv5 + ON CONFLICT DO NOTHING
 * mechanism that guarantees exactly-once semantics during Temporal activity retries.
 *
 * <p><strong>Context:</strong> When a Temporal worker crashes mid-activity, Temporal
 * reschedules the activity on a surviving worker. The retried activity re-processes
 * (potentially) already-committed rows. Without idempotency, this creates duplicates
 * in the transactions table — breaking reconciliation accuracy.
 *
 * <p><strong>Idempotency Mechanism (3 layers):</strong>
 * <ol>
 *   <li><strong>UUIDv5 Deterministic ID:</strong> {@link TransactionBatchWriter#generateDeterministicId}
 *       hashes {@code source_type|transaction_ref|amount|transaction_date} via SHA-1
 *       (RFC 4122 §4.3). Same CSV row → same UUID on every retry.</li>
 *   <li><strong>ON CONFLICT (id) DO NOTHING:</strong> PostgreSQL silently absorbs
 *       duplicate primary key insertions without throwing constraint violations.</li>
 *   <li><strong>Heartbeat Checkpoints:</strong> Activity heartbeats record the last
 *       successfully committed row offset. On retry, the parser skips already-processed
 *       rows via {@code skipRows}.</li>
 * </ol>
 *
 * <p><strong>SOX 404 Relevance:</strong> These tests prove to auditors that financial
 * transactions cannot be double-counted during system recovery events — a critical
 * control for Processing Integrity (TSC PI1.4).
 *
 * @see TransactionBatchWriter#generateDeterministicId(Transaction)
 * @see TransactionBatchWriter#batchInsert(List)
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TransactionBatchWriter.class, JacksonAutoConfiguration.class})
class ActivityIdempotencyTest extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionBatchWriter batchWriter;

    @Autowired
    private ObjectMapper objectMapper;

    private UUID batchId;

    @BeforeEach
    void setUp() {
        // Ensure clean state
        jdbcTemplate.update("DELETE FROM transactions");
        jdbcTemplate.update("DELETE FROM reconciliation_batches");

        // Create a batch for test transactions
        batchId = UUID.randomUUID();
        jdbcTemplate.update("""
            INSERT INTO reconciliation_batches
                (id, file_name, file_path, file_type, status, uploaded_by, created_at, updated_at)
            VALUES (?::uuid, ?, ?, ?, ?, ?, NOW(), NOW())
            """,
            batchId.toString(), "test-ledger.csv", "s3://finops/test-ledger.csv",
            "CSV", "PENDING", "test-user");
    }

    // ── Test 1: Deterministic UUIDv5 ─────────────────────────────────────

    @Test
    @DisplayName("T1: Same data inserted twice produces identical row IDs — UUIDv5 determinism")
    void deterministicUuidV5_sameDataTwice_identicalIds() {
        List<Transaction> batch = List.of(
                buildTransaction("BANK", "TXN-001", "1500.00", "2026-03-15")
        );

        // First insert
        batchWriter.batchInsert(batch);

        // Capture the generated ID
        UUID firstId = jdbcTemplate.queryForObject(
                "SELECT row_id FROM transactions WHERE batch_id = ?::uuid AND transaction_ref = ?",
                UUID.class, batchId.toString(), "TXN-001");

        // Delete the row (simulating a different scenario where we re-derive the ID)
        jdbcTemplate.update("DELETE FROM transactions WHERE batch_id = ?::uuid", batchId.toString());

        // Re-insert the exact same data
        batchWriter.batchInsert(batch);

        UUID secondId = jdbcTemplate.queryForObject(
                "SELECT row_id FROM transactions WHERE batch_id = ?::uuid AND transaction_ref = ?",
                UUID.class, batchId.toString(), "TXN-001");

        // Both inserts MUST produce the identical UUID — proves determinism
        assertThat(firstId)
                .as("UUIDv5 must be deterministic — same business data = same ID across runs")
                .isEqualTo(secondId);

        // Verify it's actually UUIDv5 (version bits = 0101)
        assertThat(firstId.version())
                .as("Generated UUID must be version 5 (SHA-1 name-based)")
                .isEqualTo(5);
    }

    @Test
    @DisplayName("T1b: Different business data produces different row IDs — no collisions")
    void deterministicUuidV5_differentData_differentIds() {
        List<Transaction> batch = List.of(
                buildTransaction("BANK", "TXN-001", "1500.00", "2026-03-15"),
                buildTransaction("BANK", "TXN-002", "1500.00", "2026-03-15"),
                buildTransaction("BANK", "TXN-001", "1500.01", "2026-03-15"),
                buildTransaction("ERP",  "TXN-001", "1500.00", "2026-03-15")
        );

        batchWriter.batchInsert(batch);

        // All 4 rows must have distinct IDs — any single field change = different UUID
        Integer distinctIds = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT row_id) FROM transactions WHERE batch_id = ?::uuid",
                Integer.class, batchId.toString());
        Integer totalRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE batch_id = ?::uuid",
                Integer.class, batchId.toString());

        assertThat(distinctIds)
                .as("Different business columns must produce different UUIDs — no collisions")
                .isEqualTo(4)
                .isEqualTo(totalRows);
    }

    // ── Test 2: ON CONFLICT DO NOTHING (Temporal Retry Simulation) ────────

    @Test
    @DisplayName("T2: Duplicate batch insert produces zero new rows — ON CONFLICT DO NOTHING")
    void onConflictDoNothing_duplicateInsert_noDuplicateRows() {
        List<Transaction> batch = List.of(
                buildTransaction("BANK", "TXN-001", "1500.00", "2026-03-15"),
                buildTransaction("BANK", "TXN-002", "2000.50", "2026-03-15"),
                buildTransaction("ERP",  "TXN-003", "750.25",  "2026-03-16")
        );

        // ── First insert (initial activity execution) ──
        batchWriter.batchInsert(batch);

        Integer countAfterFirst = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE batch_id = ?::uuid",
                Integer.class, batchId.toString());
        assertThat(countAfterFirst)
                .as("First insert should create exactly 3 rows")
                .isEqualTo(3);

        // ── Second insert (Temporal retry after crash) ──
        // Same data → same UUIDv5 IDs → ON CONFLICT DO NOTHING
        batchWriter.batchInsert(batch);

        Integer countAfterRetry = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE batch_id = ?::uuid",
                Integer.class, batchId.toString());
        assertThat(countAfterRetry)
                .as("Retry must NOT create duplicate rows — ON CONFLICT DO NOTHING absorbs them")
                .isEqualTo(3);

        // ── Third insert (second retry — belt-and-suspenders) ──
        batchWriter.batchInsert(batch);

        Integer countAfterThirdAttempt = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE batch_id = ?::uuid",
                Integer.class, batchId.toString());
        assertThat(countAfterThirdAttempt)
                .as("Even after 3 attempts, row count must remain exactly 3")
                .isEqualTo(3);
    }

    // ── Test 3: Partial Retry (crash mid-batch) ────────────────────────────

    @Test
    @DisplayName("T3: Partial retry — first chunk committed, retry re-inserts all — no duplicates")
    void partialRetry_firstChunkCommitted_retryReInsertsAll_noDuplicates() {
        // Simulate: Activity processes chunk 1 (rows 1-3) then crashes before chunk 2
        List<Transaction> chunk1 = List.of(
                buildTransaction("BANK", "TXN-001", "1000.00", "2026-03-20"),
                buildTransaction("BANK", "TXN-002", "2000.00", "2026-03-20"),
                buildTransaction("BANK", "TXN-003", "3000.00", "2026-03-20")
        );
        List<Transaction> chunk2 = List.of(
                buildTransaction("BANK", "TXN-004", "4000.00", "2026-03-20"),
                buildTransaction("BANK", "TXN-005", "5000.00", "2026-03-20")
        );

        // First attempt: chunk 1 committed, then "crash" (chunk 2 never executes)
        batchWriter.batchInsert(chunk1);

        // Retry: re-processes ALL data (both chunks)
        List<Transaction> allData = List.of(
                buildTransaction("BANK", "TXN-001", "1000.00", "2026-03-20"),
                buildTransaction("BANK", "TXN-002", "2000.00", "2026-03-20"),
                buildTransaction("BANK", "TXN-003", "3000.00", "2026-03-20"),
                buildTransaction("BANK", "TXN-004", "4000.00", "2026-03-20"),
                buildTransaction("BANK", "TXN-005", "5000.00", "2026-03-20")
        );
        batchWriter.batchInsert(allData);

        Integer totalRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE batch_id = ?::uuid",
                Integer.class, batchId.toString());
        assertThat(totalRows)
                .as("Partial crash + full retry must produce exactly 5 rows, not 8")
                .isEqualTo(5);

        // Verify financial totals are correct (no double-counting)
        BigDecimal totalAmount = jdbcTemplate.queryForObject(
                "SELECT SUM(amount) FROM transactions WHERE batch_id = ?::uuid",
                BigDecimal.class, batchId.toString());
        assertThat(totalAmount.compareTo(new BigDecimal("15000.00")))
                .as("Total amount must be exactly $15,000 — no duplicate counting")
                .isZero();
    }

    // ── Test 4: Concurrent Execution Guard ─────────────────────────────────

    @Test
    @DisplayName("T4: Concurrent batch inserts produce exactly N rows — no race condition duplicates")
    void concurrentBatchInsert_exactlyOnceSemantics() throws InterruptedException {
        List<Transaction> batch = List.of(
                buildTransaction("BANK", "CONCURRENT-001", "500.00",  "2026-04-01"),
                buildTransaction("BANK", "CONCURRENT-002", "750.00",  "2026-04-01"),
                buildTransaction("ERP",  "CONCURRENT-003", "1200.00", "2026-04-01")
        );

        int threadCount = 5;
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch finishGate = new CountDownLatch(threadCount);
        AtomicInteger errorCount = new AtomicInteger(0);

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        for (int t = 0; t < threadCount; t++) {
            executor.submit(() -> {
                try {
                    startGate.await(); // All threads start simultaneously
                    batchWriter.batchInsert(batch);
                } catch (Exception e) {
                    // ON CONFLICT DO NOTHING should prevent errors,
                    // but count them for diagnostic purposes
                    errorCount.incrementAndGet();
                } finally {
                    finishGate.countDown();
                }
            });
        }

        // Release all threads simultaneously
        startGate.countDown();
        boolean completed = finishGate.await(30, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed)
                .as("All threads must complete within 30 seconds")
                .isTrue();
        assertThat(errorCount.get())
                .as("ON CONFLICT DO NOTHING should prevent all constraint violations")
                .isZero();

        Integer totalRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE batch_id = ?::uuid",
                Integer.class, batchId.toString());
        assertThat(totalRows)
                .as("5 concurrent threads inserting 3 rows each must produce exactly 3 rows, not 15")
                .isEqualTo(3);
    }

    // ── Helper Methods ─────────────────────────────────────────────────────

    /**
     * Builds a Transaction entity with the minimum fields required by
     * {@link TransactionBatchWriter#generateDeterministicId} and batchInsert.
     */
    private Transaction buildTransaction(String sourceType, String txRef,
                                          String amount, String date) {
        ReconciliationBatch batchRef = ReconciliationBatch.builder()
                .id(batchId)
                .build();

        return Transaction.builder()
                .batch(batchRef)
                .sourceType(sourceType)
                .transactionRef(txRef)
                .amount(new BigDecimal(amount))
                .currency("USD")
                .transactionDate(LocalDate.parse(date))
                .matchStatus(MatchStatus.UNMATCHED)
                .description("Test transaction " + txRef)
                .counterparty("Test Counterparty")
                .logicalTransactionId(UUID.randomUUID())
                .createdAt(Instant.now())
                .rawData(Map.of("source", sourceType, "ref", txRef))
                .build();
    }
}
