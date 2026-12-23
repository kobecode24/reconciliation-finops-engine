package com.finops.worker.workflow;

import com.finops.worker.domain.dto.AISuggestion;
import com.finops.worker.domain.entity.OutboxEvent;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.domain.repository.OutboxRepository;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.AIExceptionAnalyzer;
import com.finops.worker.service.FileProcessingService;
import com.finops.worker.service.MatchingEngine;
import com.finops.worker.service.TransactionBatchWriter;
import io.temporal.activity.Activity;
import io.temporal.client.ActivityCompletionException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Temporal activity implementations — concrete execution of each pipeline step.
 *
 * <p><strong>Performance Hardening (Changes 1-4, 7):</strong>
 * <ul>
 *   <li>{@code downloadAndParseFile} does NOT use {@code @Transactional} — I/O is
 *       decoupled from DB writes to prevent HikariCP connection pool exhaustion.</li>
 *   <li>Status updates use {@link TransactionTemplate} for millisecond-scoped
 *       micro-transactions (~2ms each).</li>
 *   <li>Data persistence uses {@link TransactionBatchWriter} with
 *       {@code JdbcTemplate.batchUpdate()} — completely bypasses Hibernate's
 *       PersistenceContext. No flush()/clear() needed.</li>
 *   <li>UUIDv5 deterministic hashing + {@code ON CONFLICT DO NOTHING} ensures
 *       idempotent ingestion during Temporal worker crash-and-retry.</li>
 *   <li>Heartbeat checkpoint {@code skipRows} is passed to the parser for true
 *       crash-recovery resumption.</li>
 * </ul>
 *
 * <p><strong>AI Integration (Corrections #1, #8, #15):</strong>
 * <ul>
 *   <li>{@code analyzeAnomalies} runs as a separate activity with independent timeouts.</li>
 *   <li>Materiality threshold ($50 floor) filters low-value unmatched transactions.</li>
 *   <li>Bifurcated exception handling catches {@link ActivityCompletionException}
 *       first and rethrows it, preventing zombie GPU processes on cancellation.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReconciliationActivitiesImpl implements ReconciliationActivities {

    private static final int CHUNK_SIZE = 5_000;

    private final BatchRepository batchRepository;
    private final TransactionRepository transactionRepository;
    private final OutboxRepository outboxRepository;
    private final FileProcessingService fileProcessingService;
    private final MatchingEngine matchingEngine;
    private final TransactionTemplate transactionTemplate;
    private final TransactionBatchWriter transactionBatchWriter;

    // AI dependencies — nullable when AI is disabled via feature flag
    private final Optional<AIExceptionAnalyzer> aiExceptionAnalyzer;

    @Value("${reconciliation.ai.enabled:false}")
    private boolean aiEnabled;

    @Value("${reconciliation.ai.max-unmatched-per-batch:100}")
    private int maxUnmatchedPerBatch;

    @Value("${reconciliation.ai.min-materiality-amount:50.00}")
    private BigDecimal minMaterialityAmount;

    @Value("${spring.ai.ollama.chat.model:qwen3:4b}")
    private String aiModelVersion;

    /**
     * Downloads a file from MinIO, parses it, and persists transactions in chunks.
     *
     * <p><strong>Change 1:</strong> NO {@code @Transactional} — the MinIO download
     * and CSV parsing run outside any transaction boundary. DB connections are only
     * borrowed for ~5ms per chunk via {@link TransactionTemplate}.
     *
     * <p><strong>Change 13 — Parser-Writer Fusion:</strong> Instead of loading all rows
     * into a {@code List<Transaction>} (500K rows = ~500MB heap spike), uses
     * {@link FileProcessingService#streamAndPersist} to stream in chunks of 5,000.
     * Memory capped at ~5MB regardless of file size.
     *
     * <p><strong>Change 3:</strong> The {@code skipRows} checkpoint is passed to
     * the streaming parser so it physically skips already-processed rows.
     *
     * <p><strong>Change 4:</strong> The status update to PROCESSING runs in its own
     * micro-transaction before the file download begins.
     */
    @Override
    // NO @Transactional — I/O is fully decoupled from DB writes (Change 1)
    public void downloadAndParseFile(String batchId) {
        UUID id = UUID.fromString(batchId);

        // ── Checkpoint Recovery ──────────────────────────────────────
        Optional<Integer> lastCheckpoint = Activity.getExecutionContext()
                .getHeartbeatDetails(Integer.class);
        int skipRows = lastCheckpoint.orElse(0);

        if (skipRows > 0) {
            log.info("Resuming from heartbeat checkpoint: batchId={}, skipRows={}", batchId, skipRows);
        }

        // ── Micro-Transaction 1: Update status to PROCESSING (Change 4) ──
        // Borrows a connection for ~2ms, then returns it to the pool.
        ReconciliationBatch batch = transactionTemplate.execute(status -> {
            ReconciliationBatch b = batchRepository.findById(id)
                    .orElseThrow(() -> new RuntimeException("Batch not found: " + batchId));
            b.setStatus(BatchStatus.PROCESSING);
            b.setStartedAt(Instant.now());
            return batchRepository.save(b);
        });

        // ── Parser-Writer Fusion (Change 13) ─────────────────────────────
        // Memory capped at ~5MB (5,000 rows) regardless of file size.
        AtomicInteger totalPersisted = new AtomicInteger(skipRows);

        int rowsParsed = fileProcessingService.streamAndPersist(batch, skipRows, (chunk, offset) -> {
            // Micro-Transaction per chunk: borrow connection for ~5ms
            transactionTemplate.executeWithoutResult(status ->
                transactionBatchWriter.batchInsert(chunk)
            );

            totalPersisted.set(offset);

            // Heartbeat AFTER commit — checkpoint offset is durably recorded
            Activity.getExecutionContext().heartbeat(offset);
            log.debug("Heartbeat: batchId={}, totalProgress={}",
                    batchId, offset);
        });

        // ── Micro-Transaction N+1: Update batch total count ────────────
        transactionTemplate.executeWithoutResult(status -> {
            ReconciliationBatch b = batchRepository.findById(id)
                    .orElseThrow(() -> new RuntimeException("Batch not found: " + batchId));
            b.setTotalRecords(totalPersisted.get());
            batchRepository.save(b);
        });

        log.info("File parsed: batchId={}, rowsParsed={}, resumedFrom={}",
                batchId, rowsParsed, skipRows);
    }

    @Override
    // NO @Transactional — same anti-pattern as old downloadAndParseFile (Change 18)
    // Status update runs in its own µTX. matchTransactions() has its own @Transactional.
    public int runMatchingEngine(String batchId) {
        UUID id = UUID.fromString(batchId);

        // ── Micro-Transaction: Update status to MATCHING (Change 18) ──
        transactionTemplate.executeWithoutResult(status -> {
            ReconciliationBatch batch = batchRepository.findById(id)
                    .orElseThrow(() -> new RuntimeException("Batch not found: " + batchId));
            batch.setStatus(BatchStatus.MATCHED);
            batchRepository.save(batch);
        });

        // Heartbeat before long-running matching operation
        Activity.getExecutionContext().heartbeat("MATCHING_STARTED");

        // matchTransactions() has its own @Transactional — runs in its own connection
        int matchCount = matchingEngine.matchTransactions(id);

        // Heartbeat after completion
        Activity.getExecutionContext().heartbeat("MATCHING_COMPLETED");

        return matchCount;
    }

    /**
     * Analyze top-N unmatched transactions via AI (Correction #1 — separate activity).
     *
     * <p><strong>Correction #8:</strong> Minimum materiality threshold ($50) filters
     * low-value transactions where AI cost exceeds potential recovery value.
     *
     * <p><strong>Correction #15 — BIFURCATED exception handling:</strong>
     * {@link ActivityCompletionException} is caught FIRST and RETHROWN. This is CRITICAL:
     * Temporal delivers cancellation signals during {@code heartbeat()}. If a generic
     * {@code catch(Exception)} swallows this exception, the loop continues running on a
     * cancelled batch — creating zombie GPU processes that hold VRAM indefinitely.
     * On an RTX 2060 with 6GB VRAM, even one zombie causes OOM → CUDA context corruption.
     */
    @Override
    public int analyzeAnomalies(String batchId) {
        UUID id = UUID.fromString(batchId);

        // Feature flag guard
        if (!aiEnabled || aiExceptionAnalyzer.isEmpty()) {
            log.info("AI analysis disabled via feature flag or no analyzer available: batchId={}", batchId);
            return 0;
        }

        AIExceptionAnalyzer analyzer = aiExceptionAnalyzer.get();

        // Fetch top N unmatched by amount DESC (Correction #8: above materiality floor)
        List<Transaction> unmatched = transactionRepository
                .findTopUnmatchedByAmount(id, minMaterialityAmount,
                        PageRequest.of(0, maxUnmatchedPerBatch));

        // Fetch all possible candidates (opposite source type, UNMATCHED)
        List<Transaction> candidates = transactionRepository
                .findByBatchIdAndMatchStatus(id, MatchStatus.UNMATCHED);

        int aiSuggestionCount = 0;

        for (Transaction tx : unmatched) {
            try {
                // Per-transaction heartbeat — prevents Temporal timeout
                // ALSO the ONLY way Temporal can deliver cancellation signals to this thread
                Activity.getExecutionContext().heartbeat(
                        Map.of("processed", aiSuggestionCount, "total", unmatched.size()));

                Optional<AISuggestion> suggestion = analyzer.analyze(tx, candidates);

                if (suggestion.isPresent() && suggestion.get().confidenceScore() >= 60.0) {
                    tx.setMatchStatus(MatchStatus.AI_SUGGESTED);
                    tx.setMatchConfidence(BigDecimal.valueOf(suggestion.get().confidenceScore()));
                    tx.setAiReasoning(suggestion.get().reasoning());
                    tx.setAiModel(aiModelVersion);  // Correction #5: exact model version
                    transactionRepository.save(tx);
                    aiSuggestionCount++;
                }

            // ── Correction #15: BIFURCATED exception handling ──────────────────
            // Temporal lifecycle exceptions MUST be caught FIRST and RETHROWN.
            // Without this: cancelled batch → zombie GPU → OOM → CUDA corruption.
            } catch (ActivityCompletionException e) {
                log.info("Temporal cancellation received for batchId={}. " +
                         "Halting AI pipeline to release GPU resources.", batchId);
                throw e;  // MUST rethrow — allows SDK to unroll stack + release thread

            } catch (Exception e) {
                // Safe to swallow non-fatal errors (JSON parse, network timeout, etc.)
                log.warn("Non-fatal AI failure for tx={}: {}", tx.getRowId(), e.getMessage());
                // Fail-open: continue to next transaction
            }
        }

        log.info("AI analysis complete: batchId={}, suggestions={}", batchId, aiSuggestionCount);
        return aiSuggestionCount;
    }

    @Override
    @Transactional
    public void updateBatchStatus(String batchId, String status, int matched, int unmatched, int discrepancies) {
        UUID id = UUID.fromString(batchId);
        ReconciliationBatch batch = batchRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Batch not found: " + batchId));

        batch.setStatus(BatchStatus.valueOf(status));

        // Count records from actual data. 'matched' is a number of PAIRS, while the batch
        // stores records, so using it here would cap the match rate at 50%.
        long actualMatched = transactionRepository.countByBatchIdAndMatchStatus(id, MatchStatus.MATCHED);
        long actualUnmatched = transactionRepository.countByBatchIdAndMatchStatus(id, MatchStatus.UNMATCHED);
        long actualDiscrepancies = transactionRepository.countByBatchIdAndMatchStatus(id, MatchStatus.DISCREPANCY);

        batch.setMatchedRecords((int) actualMatched);
        batch.setUnmatchedRecords((int) actualUnmatched);
        batch.setDiscrepancies((int) actualDiscrepancies);
        batch.setCompletedAt(Instant.now());

        batchRepository.save(batch);

        log.info("Batch status updated: batchId={}, status={}, matched={}, unmatched={}, discrepancies={}",
                batchId, status, actualMatched, actualUnmatched, actualDiscrepancies);
    }

    /**
     * Process a HITL review decision — persist to database.
     * Called by the workflow's reviewDecision signal handler via activity execution.
     *
     * <p><strong>Audit trail:</strong> Sets approvedAt/approvedBy for SOX 404,
     * reviewRationale for audit evidence, and rejectionReason if rejected.
     * Also writes an OutboxEvent for event-driven notification downstream.
     */
    @Override
    @Transactional
    public void processReviewDecision(String transactionId, String decision, String rationale, String reviewerId) {
        UUID txId = UUID.fromString(transactionId);
        Transaction tx = transactionRepository.findById(txId)
                .orElseThrow(() -> new RuntimeException("Transaction not found: " + transactionId));

        // Only allow review of AI_SUGGESTED transactions
        if (tx.getMatchStatus() != MatchStatus.AI_SUGGESTED) {
            log.warn("Cannot review transaction in status {}: txId={}", tx.getMatchStatus(), txId);
            return;
        }

        MatchStatus newStatus = "APPROVED".equalsIgnoreCase(decision)
                ? MatchStatus.APPROVED
                : MatchStatus.REJECTED;

        tx.setMatchStatus(newStatus);
        tx.setApprovedAt(Instant.now());
        // Null only for signals recorded before reviewerId was added to the signal
        String reviewer = reviewerId != null ? reviewerId : "unknown:legacy-signal";
        tx.setApprovedBy(reviewer);
        tx.setReviewRationale(rationale);

        if (newStatus == MatchStatus.REJECTED) {
            tx.setRejectionReason(rationale);
        }

        transactionRepository.save(tx);

        // Write audit event to outbox. actor/action/previousState/newState/metadata are the
        // fields audit-service stores; HashMap because rationale is optional on approvals.
        Map<String, Object> newState = new HashMap<>();
        newState.put("matchStatus", newStatus.name());
        newState.put("reviewRationale", rationale);
        newState.put("reviewedAt", tx.getApprovedAt().toString());

        OutboxEvent event = OutboxEvent.create(
                "Transaction",
                txId,
                "REVIEW_DECISION",
                Map.of(
                        "transactionId", transactionId,
                        "decision", decision,
                        "actor", reviewer,
                        "action", newStatus == MatchStatus.APPROVED ? "MATCH" : "REJECT",
                        "previousState", Map.of("matchStatus", MatchStatus.AI_SUGGESTED.name()),
                        "newState", newState,
                        "metadata", Map.of("batchId", tx.getBatch().getId().toString())
                ));
        outboxRepository.save(event);

        log.info("Review decision persisted: txId={}, decision={}", txId, decision);
    }

    @Override
    @Transactional
    public void publishCompletionEvent(String batchId) {
        UUID id = UUID.fromString(batchId);
        ReconciliationBatch batch = batchRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Batch not found: " + batchId));

        Map<String, Object> summary = Map.of(
                "fileName", batch.getFileName(),
                "status", batch.getStatus().name(),
                "totalRecords", batch.getTotalRecords(),
                "matchedRecords", batch.getMatchedRecords(),
                "unmatchedRecords", batch.getUnmatchedRecords(),
                "discrepancies", batch.getDiscrepancies());

        // Flat fields feed the notification service; action/newState feed the audit service
        Map<String, Object> payload = new HashMap<>(summary);
        payload.put("batchId", batchId);
        payload.put("action", "STATUS_CHANGE");
        payload.put("newState", summary);

        // Write to outbox within the same transaction as the batch update
        OutboxEvent event = OutboxEvent.create(
                "ReconciliationBatch",
                id,
                "BATCH_COMPLETED",
                payload);

        outboxRepository.save(event);

        log.info("Completion event written to outbox: batchId={}", batchId);
    }
}
