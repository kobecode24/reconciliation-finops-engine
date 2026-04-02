package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.enums.MatchStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test for TransactionRepository using Testcontainers PostgreSQL.
 * Liquibase auto-runs on test context to create the schema.
 */
@DataJpaTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JacksonAutoConfiguration.class)
class TransactionRepositoryTest {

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

    private ReconciliationBatch createBatch() {
        ReconciliationBatch batch = ReconciliationBatch.builder()
                .id(java.util.UUID.randomUUID())
                .fileName("test.csv")
                .filePath("batches/2026/03/03/test/test.csv")
                .uploadedBy("test-user")
                .build();
        return batchRepository.save(batch);
    }

    @Test
    @DisplayName("should persist transaction with DECIMAL(19,4) precision")
    void shouldPersistWithDecimalPrecision() {
        ReconciliationBatch batch = createBatch();

        Transaction tx = Transaction.builder()
                .batch(batch)
                .logicalTransactionId(java.util.UUID.randomUUID())
                .sourceType("BANK")
                .transactionRef("TX-001")
                .amount(new BigDecimal("123456789012345.6789"))
                .transactionDate(LocalDate.of(2026, 3, 1))
                .matchStatus(MatchStatus.UNMATCHED)
                .rawData(Map.of("original_amount", "123456789012345.6789"))
                .build();

        Transaction saved = transactionRepository.save(tx);
        entityManager.flush();
        entityManager.clear();

        Transaction found = transactionRepository.findById(saved.getRowId()).orElseThrow();

        assertThat(found.getAmount()).isEqualByComparingTo(new BigDecimal("123456789012345.6789"));
        assertThat(found.getRawData()).containsKey("original_amount");
    }

    @Test
    @DisplayName("should find matching candidates by amount, date, and opposite source")
    void shouldFindMatchingCandidates() {
        ReconciliationBatch batch = createBatch();
        BigDecimal amount = new BigDecimal("1500.5000");
        LocalDate date = LocalDate.of(2026, 3, 1);

        Transaction bankTx = Transaction.builder()
                .batch(batch).logicalTransactionId(java.util.UUID.randomUUID()).sourceType("BANK").transactionRef("TX-B1")
                .amount(amount).transactionDate(date)
                .matchStatus(MatchStatus.UNMATCHED).build();

        Transaction erpTx = Transaction.builder()
                .batch(batch).logicalTransactionId(java.util.UUID.randomUUID()).sourceType("ERP").transactionRef("TX-E1")
                .amount(amount).transactionDate(date)
                .matchStatus(MatchStatus.UNMATCHED).build();

        Transaction differentAmount = Transaction.builder()
                .batch(batch).logicalTransactionId(java.util.UUID.randomUUID()).sourceType("ERP").transactionRef("TX-E2")
                .amount(new BigDecimal("2000.0000")).transactionDate(date)
                .matchStatus(MatchStatus.UNMATCHED).build();

        transactionRepository.saveAll(List.of(bankTx, erpTx, differentAmount));
        entityManager.flush();

        List<Transaction> candidates = transactionRepository
                .findByAmountAndTransactionDateAndSourceTypeNot(amount, date, "BANK");

        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).getSourceType()).isEqualTo("ERP");
        assertThat(candidates.get(0).getTransactionRef()).isEqualTo("TX-E1");
    }

    @Test
    @DisplayName("should count by batch and match status")
    void shouldCountByBatchAndStatus() {
        ReconciliationBatch batch = createBatch();

        Transaction matched = Transaction.builder()
                .batch(batch).logicalTransactionId(java.util.UUID.randomUUID()).sourceType("BANK").transactionRef("TX-1")
                .amount(new BigDecimal("100.0000")).transactionDate(LocalDate.now())
                .matchStatus(MatchStatus.MATCHED).build();

        Transaction unmatched = Transaction.builder()
                .batch(batch).logicalTransactionId(java.util.UUID.randomUUID()).sourceType("BANK").transactionRef("TX-2")
                .amount(new BigDecimal("200.0000")).transactionDate(LocalDate.now())
                .matchStatus(MatchStatus.UNMATCHED).build();

        transactionRepository.saveAll(List.of(matched, unmatched));
        entityManager.flush();

        assertThat(transactionRepository.countByBatchIdAndMatchStatus(batch.getId(), MatchStatus.MATCHED))
                .isEqualTo(1);
        assertThat(transactionRepository.countByBatchIdAndMatchStatus(batch.getId(), MatchStatus.UNMATCHED))
                .isEqualTo(1);
    }
}
