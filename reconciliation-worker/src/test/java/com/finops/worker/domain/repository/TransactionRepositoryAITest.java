package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for AI-specific repository queries.
 *
 * <p>Validates:
 * <ul>
 *   <li>{@code findTopUnmatchedByAmount} — materiality threshold, ordering, pagination</li>
 *   <li>AI_SUGGESTED status persistence with audit columns (aiReasoning, aiModel)</li>
 * </ul>
 *
 * <p>Uses Testcontainers PostgreSQL with Liquibase auto-migration.
 * Follows the same pattern as {@link TransactionRepositoryTest}.
 */
@DataJpaTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JacksonAutoConfiguration.class)
class TransactionRepositoryAITest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("pgvector/pgvector:pg17-trixie")
            .withDatabaseName("finops_test")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private BatchRepository batchRepository;

    @Autowired
    private TestEntityManager entityManager;

    private ReconciliationBatch batch;
    private UUID batchId;

    @BeforeEach
    void setUp() {
        batch = batchRepository.save(ReconciliationBatch.builder()
                .id(UUID.randomUUID())
                .fileName("ai_test.csv")
                .filePath("batches/2026/03/test/ai_test.csv")
                .uploadedBy("ai-test-user")
                .build());
        batchId = batch.getId();

        // Create test transactions with varying amounts
        transactionRepository.saveAll(List.of(
                txBuilder("TX-HIGH", "15000.00", MatchStatus.UNMATCHED),  // Above materiality
                txBuilder("TX-MED", "500.00", MatchStatus.UNMATCHED),    // Above materiality
                txBuilder("TX-LOW", "25.00", MatchStatus.UNMATCHED),     // Below $50 materiality
                txBuilder("TX-TINY", "10.00", MatchStatus.UNMATCHED),    // Below materiality
                txBuilder("TX-MATCHED", "8000.00", MatchStatus.MATCHED)  // Already matched
        ));
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    @DisplayName("should return top N unmatched transactions ordered by amount DESC")
    void shouldReturnTopNByAmountDesc() {
        List<Transaction> result = transactionRepository.findTopUnmatchedByAmount(
                batchId, new BigDecimal("50.00"), PageRequest.of(0, 10));

        assertThat(result).hasSize(2);  // Only TX-HIGH and TX-MED are above $50
        assertThat(result.get(0).getAmount())
                .isGreaterThanOrEqualTo(result.get(1).getAmount());
        assertThat(result.get(0).getTransactionRef()).isEqualTo("TX-HIGH");
    }

    @Test
    @DisplayName("should filter by materiality threshold ($50 floor)")
    void shouldFilterByMaterialityThreshold() {
        List<Transaction> result = transactionRepository.findTopUnmatchedByAmount(
                batchId, new BigDecimal("50.00"), PageRequest.of(0, 100));

        // TX-LOW ($25) and TX-TINY ($10) should be excluded
        assertThat(result).extracting(Transaction::getTransactionRef)
                .doesNotContain("TX-LOW", "TX-TINY");
        // TX-HIGH ($15000) and TX-MED ($500) should be included
        assertThat(result).extracting(Transaction::getTransactionRef)
                .containsExactlyInAnyOrder("TX-HIGH", "TX-MED");
    }

    @Test
    @DisplayName("should only return UNMATCHED transactions (not MATCHED)")
    void shouldOnlyReturnUnmatched() {
        List<Transaction> result = transactionRepository.findTopUnmatchedByAmount(
                batchId, BigDecimal.ZERO, PageRequest.of(0, 100));

        assertThat(result).extracting(Transaction::getMatchStatus)
                .allMatch(status -> status == MatchStatus.UNMATCHED);
        assertThat(result).extracting(Transaction::getTransactionRef)
                .doesNotContain("TX-MATCHED");
    }

    @Test
    @DisplayName("should respect Pageable limit")
    void shouldRespectPageableLimit() {
        List<Transaction> result = transactionRepository.findTopUnmatchedByAmount(
                batchId, BigDecimal.ZERO, PageRequest.of(0, 2));

        // Even though there are 4 unmatched, limit to 2
        assertThat(result).hasSizeLessThanOrEqualTo(2);
    }

    @Test
    @DisplayName("should persist AI_SUGGESTED status with audit columns (aiReasoning, aiModel)")
    void shouldPersistAISuggestedWithAuditColumns() {
        // Find an unmatched transaction and simulate AI suggestion
        Transaction tx = transactionRepository.findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED)
                .stream()
                .filter(t -> t.getTransactionRef().equals("TX-HIGH"))
                .findFirst()
                .orElseThrow();

        tx.setMatchStatus(MatchStatus.AI_SUGGESTED);
        tx.setMatchConfidence(new BigDecimal("87.50"));
        tx.setAiReasoning("Amount matches INV-001 within 2% tolerance; settlement +2 business days");
        tx.setAiModel("qwen3:4b");
        transactionRepository.save(tx);

        entityManager.flush();
        entityManager.clear();

        // Re-fetch and verify
        Transaction saved = transactionRepository.findById(tx.getRowId()).orElseThrow();
        assertThat(saved.getMatchStatus()).isEqualTo(MatchStatus.AI_SUGGESTED);
        assertThat(saved.getMatchConfidence()).isEqualByComparingTo(new BigDecimal("87.50"));
        assertThat(saved.getAiReasoning()).contains("2% tolerance");
        assertThat(saved.getAiModel()).isEqualTo("qwen3:4b");
    }

    // ── Helper ───────────────────────────────────────────────────────

    private Transaction txBuilder(String ref, String amount, MatchStatus status) {
        return Transaction.builder()
                .batch(batch)
                .logicalTransactionId(UUID.randomUUID())
                .sourceType("BANK")
                .transactionRef(ref)
                .amount(new BigDecimal(amount))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(status)
                .build();
    }
}
