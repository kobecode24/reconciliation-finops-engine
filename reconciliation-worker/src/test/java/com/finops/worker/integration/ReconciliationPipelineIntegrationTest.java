package com.finops.worker.integration;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.domain.repository.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test for the full reconciliation pipeline data flow.
 *
 * <p>Validates:
 * <ol>
 *   <li>Batch creation with PENDING status</li>
 *   <li>Transaction persistence with proper decimal precision</li>
 *   <li>Matching candidate queries (same amount, date, opposite source)</li>
 *   <li>Status transitions: PENDING → PROCESSING → COMPLETED</li>
 *   <li>Batch statistics aggregation (matched/unmatched counts)</li>
 * </ol>
 *
 * <p>Uses Testcontainers PostgreSQL 16 with Liquibase auto-migration.
 */
@DataJpaTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JacksonAutoConfiguration.class)
class ReconciliationPipelineIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("pgvector/pgvector:pg17-trixie")
            .withDatabaseName("finops_integration")
            .withUsername("integration")
            .withPassword("integration");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private BatchRepository batchRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Test
    @DisplayName("Full pipeline: batch creation → transaction ingestion → matching → completion")
    void shouldProcessFullPipeline() {
        // 1. Create batch (simulates Kafka consumer creating the initial record)
        ReconciliationBatch batch = ReconciliationBatch.builder()
                .id(java.util.UUID.randomUUID())
                .fileName("bank_statement_q1.csv")
                .filePath("batches/2026/03/04/test-batch/bank_statement_q1.csv")
                .fileType("CSV")
                .fileSizeBytes(1_048_576L)
                .uploadedBy("analyst-1")
                .build();

        ReconciliationBatch savedBatch = batchRepository.save(batch);
        assertThat(savedBatch.getId()).isNotNull();
        assertThat(savedBatch.getStatus()).isEqualTo(BatchStatus.PENDING);
        assertThat(savedBatch.getCreatedAt()).isNotNull();

        // 2. Transition to PROCESSING (simulates workflow starting)
        savedBatch.setStatus(BatchStatus.PROCESSING);
        savedBatch.setStartedAt(Instant.now());
        batchRepository.save(savedBatch);

        // 3. Ingest transactions (simulates downloadAndParseFile activity)
        BigDecimal matchAmount = new BigDecimal("15000.5000");
        LocalDate txDate = LocalDate.of(2026, 3, 1);

        Transaction bankTx = Transaction.builder()
                .logicalTransactionId(java.util.UUID.randomUUID())
                .batch(savedBatch)
                .sourceType("BANK")
                .transactionRef("SWIFT-2026030100001")
                .counterparty("ACME Corp")
                .amount(matchAmount)
                .transactionDate(txDate)
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        Transaction erpTx = Transaction.builder()
                .logicalTransactionId(java.util.UUID.randomUUID())
                .batch(savedBatch)
                .sourceType("ERP")
                .transactionRef("INV-2026-00042")
                .counterparty("Acme Corporation")  // Slight name variation
                .amount(matchAmount)
                .transactionDate(txDate)
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        Transaction unmatchedTx = Transaction.builder()
                .logicalTransactionId(java.util.UUID.randomUUID())
                .batch(savedBatch)
                .sourceType("BANK")
                .transactionRef("SWIFT-2026030100002")
                .counterparty("Unknown Vendor")
                .amount(new BigDecimal("750.0000"))
                .transactionDate(txDate)
                .matchStatus(MatchStatus.UNMATCHED)
                .build();

        List<Transaction> savedTxs = transactionRepository.saveAll(List.of(bankTx, erpTx, unmatchedTx));
        bankTx = savedTxs.get(0);
        erpTx = savedTxs.get(1);
        unmatchedTx = savedTxs.get(2);

        // 4. Simulate matching engine: find candidates for bank transaction
        List<Transaction> candidates = transactionRepository
                .findByAmountAndTransactionDateAndSourceTypeNot(matchAmount, txDate, "BANK");

        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).getTransactionRef()).isEqualTo("INV-2026-00042");

        // 5. Mark matched transactions (modify managed entities directly)
        bankTx.setMatchStatus(MatchStatus.MATCHED);
        bankTx.setMatchedWithId(erpTx.getRowId());
        erpTx.setMatchStatus(MatchStatus.MATCHED);
        erpTx.setMatchedWithId(bankTx.getRowId());
        transactionRepository.saveAll(List.of(bankTx, erpTx));

        // 6. Update batch statistics and complete
        long matched = transactionRepository.countByBatchIdAndMatchStatus(
                savedBatch.getId(), MatchStatus.MATCHED);
        long unmatched = transactionRepository.countByBatchIdAndMatchStatus(
                savedBatch.getId(), MatchStatus.UNMATCHED);

        savedBatch.setTotalRecords(3);
        savedBatch.setMatchedRecords((int) matched);
        savedBatch.setUnmatchedRecords((int) unmatched);
        savedBatch.setStatus(BatchStatus.COMPLETED);
        savedBatch.setCompletedAt(Instant.now());
        batchRepository.save(savedBatch);

        // 7. Verify final state
        ReconciliationBatch completed = batchRepository.findById(savedBatch.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(completed.getTotalRecords()).isEqualTo(3);
        assertThat(completed.getMatchedRecords()).isEqualTo(2);    // bank + ERP matched
        assertThat(completed.getUnmatchedRecords()).isEqualTo(1);  // unknown vendor
        assertThat(completed.getCompletedAt()).isAfter(completed.getStartedAt());
    }

    @Test
    @DisplayName("Batch failure: should transition to FAILED with error message")
    void shouldHandleBatchFailure() {
        ReconciliationBatch batch = ReconciliationBatch.builder()
                .id(java.util.UUID.randomUUID())
                .fileName("corrupted_data.csv")
                .filePath("batches/2026/03/04/fail-batch/corrupted_data.csv")
                .uploadedBy("analyst-2")
                .build();

        ReconciliationBatch saved = batchRepository.save(batch);
        saved.setStatus(BatchStatus.PROCESSING);
        saved.setStartedAt(Instant.now());
        batchRepository.save(saved);

        // Simulate processing failure
        saved.setStatus(BatchStatus.FAILED);
        saved.setErrorMessage("CSV parsing error: malformed row at line 42");
        saved.setCompletedAt(Instant.now());
        batchRepository.save(saved);

        ReconciliationBatch failed = batchRepository.findById(saved.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(failed.getErrorMessage()).contains("line 42");

        // Stats should reflect the failure
        assertThat(batchRepository.countByStatus(BatchStatus.FAILED)).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("Query: should find batches by uploader and status")
    void shouldQueryBatchesByUploaderAndStatus() {
        // Create batches for different users
        for (int i = 0; i < 3; i++) {
            batchRepository.save(ReconciliationBatch.builder()
                    .id(java.util.UUID.randomUUID())
                    .fileName("batch_" + i + ".csv")
                    .filePath("batches/batch_" + i)
                    .uploadedBy("analyst-1")
                    .status(i == 2 ? BatchStatus.COMPLETED : BatchStatus.PENDING)
                    .build());
        }
        batchRepository.save(ReconciliationBatch.builder()
                .id(java.util.UUID.randomUUID())
                .fileName("other.csv")
                .filePath("batches/other")
                .uploadedBy("analyst-2")
                .build());

        List<ReconciliationBatch> analyst1Batches =
                batchRepository.findByUploadedByOrderByCreatedAtDesc("analyst-1");
        assertThat(analyst1Batches).hasSize(3);

        List<ReconciliationBatch> pendingBatches =
                batchRepository.findByStatusOrderByCreatedAtAsc(BatchStatus.PENDING);
        assertThat(pendingBatches.size()).isGreaterThanOrEqualTo(2);
    }
}
