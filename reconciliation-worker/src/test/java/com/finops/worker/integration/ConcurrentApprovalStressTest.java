package com.finops.worker.integration;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.domain.repository.TransactionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrent approval stress test — validates {@code @Version} optimistic
 * locking under real concurrent thread contention.
 *
 * <p><strong>Spring {@code @Transactional} Thread-Local Trap (Fact-Checked):</strong>
 * {@code @Transactional} is bound to the calling thread via ThreadLocal.
 * Child threads spawned from the test do NOT share the test thread's transaction.
 * Using {@code @Transactional} here would cause:
 * <ul>
 *   <li>Deadlocks: child threads wait on locks held by the test thread</li>
 *   <li>Dirty reads: child threads read uncommitted data</li>
 *   <li>False positives: test passes but DB state is corrupted</li>
 * </ul>
 * <strong>FIX:</strong> No {@code @Transactional}. Manual cleanup in {@code @AfterEach}.
 *
 * <p><strong>Source:</strong> Spring Issue #25439
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JacksonAutoConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED) // child threads need their own connections
class ConcurrentApprovalStressTest extends AbstractIntegrationTest {

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private BatchRepository batchRepository;

    private UUID txRowId;
    private UUID batchId;

    @BeforeEach
    void setUp() {
        ReconciliationBatch batch = batchRepository.save(ReconciliationBatch.builder()
            .id(UUID.randomUUID())
            .fileName("stress_test.csv")
            .filePath("batches/stress_test")
            .uploadedBy("stress-analyst")
            .build());
        batchId = batch.getId();

        Transaction tx = Transaction.builder()
            .logicalTransactionId(UUID.randomUUID())
            .batch(batch)
            .sourceType("BANK")
            .transactionRef("STRESS-TEST-001")
            .amount(new BigDecimal("10000.00"))
            .transactionDate(LocalDate.of(2026, 3, 1))
            .matchStatus(MatchStatus.AI_SUGGESTED)
            .validFrom(Instant.now())
            .systemFrom(Instant.now())
            .build();

        txRowId = transactionRepository.save(tx).getRowId();
    }

    @AfterEach
    void tearDown() {
        // Manual cleanup — no @Transactional rollback available
        try {
            transactionRepository.deleteById(txRowId);
        } catch (Exception ignored) {}
        try {
            batchRepository.deleteById(batchId);
        } catch (Exception ignored) {}
    }

    @Test
    @DisplayName("T7.1: 10 concurrent approvals — exactly 1 succeeds, 9 fail with optimistic lock")
    void tenConcurrentApprovals_exactlyOneSucceeds() throws Exception {
        int threadCount = 10;
        // Every thread must load the same version before any thread saves. With only a start
        // signal, a slow thread could load after the first commit and approve legitimately.
        CyclicBarrier loaded = new CyclicBarrier(threadCount);
        ExecutorService exec = Executors.newFixedThreadPool(threadCount);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();

        List<Future<?>> futures = IntStream.range(0, threadCount)
            .<Future<?>>mapToObj(i -> exec.submit(() -> {
                try {
                    Transaction tx = transactionRepository.findById(txRowId).orElseThrow();
                    loaded.await(15, TimeUnit.SECONDS);
                    tx.setMatchStatus(MatchStatus.APPROVED);
                    tx.setApprovedBy("checker-" + i);
                    tx.setApprovedAt(Instant.now());
                    transactionRepository.saveAndFlush(tx);
                    successes.incrementAndGet();
                } catch (ObjectOptimisticLockingFailureException e) {
                    failures.incrementAndGet();
                } catch (Exception e) {
                    throw new IllegalStateException(e);  // surfaces in f.get()
                }
            })).toList();

        for (Future<?> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        exec.shutdown();

        assertThat(successes.get()).isEqualTo(1);
        assertThat(failures.get()).isEqualTo(threadCount - 1);
    }

    @Test
    @DisplayName("T7.2: After stress test — exactly 1 APPROVED version in database")
    void afterStressTest_exactlyOneApprovedVersion() throws Exception {
        // First, run the concurrent approvals
        tenConcurrentApprovals_exactlyOneSucceeds();

        // Verify final DB state
        Transaction saved = transactionRepository.findById(txRowId).orElseThrow();
        assertThat(saved.getMatchStatus()).isEqualTo(MatchStatus.APPROVED);
        assertThat(saved.getVersion()).isEqualTo(1);  // One successful mutation
    }
}
