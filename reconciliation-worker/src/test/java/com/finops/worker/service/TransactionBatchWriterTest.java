package com.finops.worker.service;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link TransactionBatchWriter} — idempotent JDBC batch persistence.
 *
 * <p><strong>Activity Idempotency Test (Plan Item):</strong> Verifies the core
 * idempotency mechanism used during Temporal Activity retries:
 * <ul>
 *   <li><strong>UUIDv5 Determinism:</strong> Same business columns → identical UUID on every retry</li>
 *   <li><strong>UUIDv5 Uniqueness:</strong> Different business columns → distinct UUIDs</li>
 *   <li><strong>RFC 4122 Compliance:</strong> Version=5, Variant=RFC4122 bit patterns</li>
 *   <li><strong>Batch Insert:</strong> JDBC batch update called with ON CONFLICT DO NOTHING</li>
 * </ul>
 *
 * <p>This is the critical idempotency guard: when a Temporal worker crashes mid-batch
 * and retries, the deterministic UUIDv5 + {@code ON CONFLICT (id) DO NOTHING} ensures
 * no duplicate financial records are created.
 *
 * @see TransactionBatchWriter#generateDeterministicId(Transaction)
 * @see TransactionBatchWriter#uuidV5(UUID, String)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("TransactionBatchWriter — Idempotent Ingestion")
class TransactionBatchWriterTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private TransactionBatchWriter writer;

    private static final UUID BATCH_ID = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        writer = new TransactionBatchWriter(jdbcTemplate, new ObjectMapper());
    }

    // ═══════════════════════════════════════════════════════════════════
    // UUIDv5 Determinism — Core Idempotency Guarantee
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("UUIDv5 Determinism — Temporal Retry Safety")
    class Determinism {

        @Test
        @DisplayName("Same business columns → identical UUIDv5 on every invocation (idempotency key)")
        void sameTxProducesSameId() {
            Transaction tx = buildTx("BANK", "REF-001", "1500.00", "2025-03-20");

            UUID id1 = writer.generateDeterministicId(tx);
            UUID id2 = writer.generateDeterministicId(tx);
            UUID id3 = writer.generateDeterministicId(tx);

            // CRITICAL: identical on every retry — this is what ON CONFLICT detects
            assertThat(id1).isEqualTo(id2);
            assertThat(id2).isEqualTo(id3);
        }

        @Test
        @DisplayName("Rebuilt Transaction from same CSV row → identical UUIDv5")
        void rebuiltTxProducesSameId() {
            // Simulates: Temporal worker crashes, new worker re-parses the same CSV row
            Transaction tx1 = buildTx("BANK", "REF-001", "1500.00", "2025-03-20");
            Transaction tx2 = buildTx("BANK", "REF-001", "1500.00", "2025-03-20");

            // Different Java objects, same business payload → same UUID
            assertThat(tx1).isNotSameAs(tx2);
            assertThat(writer.generateDeterministicId(tx1))
                    .isEqualTo(writer.generateDeterministicId(tx2));
        }

        @Test
        @DisplayName("Same row in another batch → different UUIDv5 (must not be dropped as a duplicate)")
        void sameRowInOtherBatchGetsOwnId() {
            Transaction tx1 = buildTx(UUID.randomUUID(), "BANK", "REF-001", "1500.00", "2025-03-20");
            Transaction tx2 = buildTx(UUID.randomUUID(), "BANK", "REF-001", "1500.00", "2025-03-20");

            assertThat(writer.generateDeterministicId(tx1))
                    .isNotEqualTo(writer.generateDeterministicId(tx2));
        }

        @Test
        @DisplayName("Different business columns → different UUIDv5 (no false collisions)")
        void differentTxProduceDifferentIds() {
            Transaction tx1 = buildTx("BANK", "REF-001", "1500.00", "2025-03-20");
            Transaction tx2 = buildTx("BANK", "REF-002", "1500.00", "2025-03-20");
            Transaction tx3 = buildTx("BANK", "REF-001", "1500.01", "2025-03-20");
            Transaction tx4 = buildTx("BANK", "REF-001", "1500.00", "2025-03-21");
            Transaction tx5 = buildTx("INTERNAL", "REF-001", "1500.00", "2025-03-20");

            UUID id1 = writer.generateDeterministicId(tx1);
            UUID id2 = writer.generateDeterministicId(tx2);
            UUID id3 = writer.generateDeterministicId(tx3);
            UUID id4 = writer.generateDeterministicId(tx4);
            UUID id5 = writer.generateDeterministicId(tx5);

            // Each has at least one different business column → distinct UUIDs
            assertThat(id1).isNotEqualTo(id2); // different ref
            assertThat(id1).isNotEqualTo(id3); // different amount (1 cent)
            assertThat(id1).isNotEqualTo(id4); // different date
            assertThat(id1).isNotEqualTo(id5); // different source type
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // RFC 4122 §4.3 — UUIDv5 Compliance
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("RFC 4122 §4.3 — UUIDv5 Bit Pattern Compliance")
    class Rfc4122Compliance {

        @Test
        @DisplayName("Generated UUID has version=5 (SHA-1 name-based)")
        void versionBits() {
            Transaction tx = buildTx("BANK", "REF-001", "1500.00", "2025-03-20");
            UUID id = writer.generateDeterministicId(tx);

            // UUID.version() extracts bits 48-51 from the most significant 64 bits
            assertThat(id.version()).isEqualTo(5);
        }

        @Test
        @DisplayName("Generated UUID has variant=RFC4122 (IETF standard)")
        void variantBits() {
            Transaction tx = buildTx("BANK", "REF-001", "1500.00", "2025-03-20");
            UUID id = writer.generateDeterministicId(tx);

            // UUID.variant() must be 2 (IETF RFC 4122)
            assertThat(id.variant()).isEqualTo(2);
        }

        @Test
        @DisplayName("uuidV5 static method: known namespace + name → deterministic result")
        void staticUuidV5Method() {
            UUID namespace = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8"); // DNS namespace
            String name = "test-payload";

            UUID result1 = TransactionBatchWriter.uuidV5(namespace, name);
            UUID result2 = TransactionBatchWriter.uuidV5(namespace, name);

            assertThat(result1).isEqualTo(result2);
            assertThat(result1.version()).isEqualTo(5);
            assertThat(result1.variant()).isEqualTo(2);
        }

        @Test
        @DisplayName("uuidV5 is NOT UUID.nameUUIDFromBytes (which is v3/MD5, not v5/SHA-1)")
        void notUuidV3() {
            UUID namespace = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
            String name = "test-payload";

            UUID v5 = TransactionBatchWriter.uuidV5(namespace, name);
            UUID v3 = UUID.nameUUIDFromBytes(name.getBytes()); // Java's built-in is v3

            // Different algorithms → different UUIDs
            assertThat(v5).isNotEqualTo(v3);
            assertThat(v5.version()).isEqualTo(5); // SHA-1
            assertThat(v3.version()).isEqualTo(3); // MD5
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // Batch Insert — JDBC Integration
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Batch Insert — JDBC batchUpdate")
    class BatchInsert {

        @Test
        @DisplayName("batchInsert calls jdbcTemplate.batchUpdate with ON CONFLICT SQL")
        void batchInsertCallsJdbc() {
            Transaction tx = buildTx("BANK", "REF-001", "1500.00", "2025-03-20");

            writer.batchInsert(List.of(tx));

            ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
            verify(jdbcTemplate).batchUpdate(sqlCaptor.capture(), any(BatchPreparedStatementSetter.class));

            // Verify the SQL contains ON CONFLICT DO NOTHING (idempotency clause)
            assertThat(sqlCaptor.getValue()).containsIgnoringCase("ON CONFLICT");
            assertThat(sqlCaptor.getValue()).containsIgnoringCase("DO NOTHING");
        }

        @Test
        @DisplayName("Empty list → no JDBC call (short-circuit)")
        void emptyListNoop() {
            writer.batchInsert(List.of());

            verify(jdbcTemplate, never()).batchUpdate(anyString(), any(BatchPreparedStatementSetter.class));
        }

        @Test
        @DisplayName("Batch size matches transaction count")
        void batchSizeMatchesCount() {
            List<Transaction> txns = List.of(
                    buildTx("BANK", "REF-001", "100.00", "2025-01-01"),
                    buildTx("BANK", "REF-002", "200.00", "2025-01-02"),
                    buildTx("BANK", "REF-003", "300.00", "2025-01-03")
            );

            writer.batchInsert(txns);

            ArgumentCaptor<BatchPreparedStatementSetter> setterCaptor =
                    ArgumentCaptor.forClass(BatchPreparedStatementSetter.class);
            verify(jdbcTemplate).batchUpdate(anyString(), setterCaptor.capture());

            assertThat(setterCaptor.getValue().getBatchSize()).isEqualTo(3);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // Helpers
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Builds a minimal Transaction with the 4 business columns used for UUIDv5 hashing.
     */
    private Transaction buildTx(String sourceType, String ref, String amount, String date) {
        return buildTx(BATCH_ID, sourceType, ref, amount, date);
    }

    private Transaction buildTx(UUID batchId, String sourceType, String ref, String amount, String date) {
        ReconciliationBatch mockBatch = mock(ReconciliationBatch.class);
        when(mockBatch.getId()).thenReturn(batchId);

        return Transaction.builder()
                .batch(mockBatch)
                .sourceType(sourceType)
                .transactionRef(ref)
                .amount(new BigDecimal(amount))
                .currency("USD")
                .transactionDate(LocalDate.parse(date))
                .matchStatus(MatchStatus.UNMATCHED)
                .logicalTransactionId(UUID.randomUUID())
                .build();
    }
}
