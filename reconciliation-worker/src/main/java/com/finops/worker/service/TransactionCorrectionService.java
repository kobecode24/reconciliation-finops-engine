package com.finops.worker.service;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Bitemporal correction service — creates new versions rather than mutating data.
 *
 * <p><strong>Phase 2 — SQL:2011 Correction Model:</strong>
 * When a transaction is corrected, the current version's {@code system_to} is set to NOW(),
 * and a new version is inserted with the corrected values. The old version remains immutable
 * in the database for audit trail purposes.
 *
 * <p>This implements the "close-and-insert" pattern:
 * <ol>
 *   <li>Lock the current version with {@code SELECT FOR UPDATE}</li>
 *   <li>Close it by setting {@code system_to = NOW()}</li>
 *   <li>Insert a new row with the corrected values and {@code system_from = NOW()}</li>
 * </ol>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TransactionCorrectionService {

    private final TransactionRepository transactionRepository;
    private final EntityManager entityManager;
    private final Clock clock;

    /**
     * Corrects a transaction by closing the current version and inserting a new one.
     *
     * @param logicalTxId  the logical transaction identifier (all versions share this)
     * @param correctedAmount   new amount (null = keep current)
     * @param correctedDate     new transaction date (null = keep current)
     * @param correctedRef      new transaction reference (null = keep current)
     * @param correctionReason  audit reason for the correction
     * @param correctedBy       Keycloak subject ID of the person making the correction
     * @return the newly created version
     */
    @Transactional
    public Transaction correctTransaction(
            UUID logicalTxId,
            BigDecimal correctedAmount,
            LocalDate correctedDate,
            String correctedRef,
            String correctionReason,
            String correctedBy) {

        // Step 1: Lock the current version with SELECT FOR UPDATE (Report 3 — TOCTOU)
        Transaction current = entityManager.createQuery(
                "SELECT t FROM Transaction t WHERE t.logicalTransactionId = :logicalTxId " +
                "AND t.systemTo = :maxInstant",
                Transaction.class)
            .setParameter("logicalTxId", logicalTxId)
            .setParameter("maxInstant", Instant.parse("9999-12-31T23:59:59Z"))
            .setLockMode(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
            .getSingleResult();

        // Step 2: Compute defensively bounded timestamp
        // Fact-Checked: GiST EXCLUDE constraint crash prevention
        // If failover node's clock drifts backward, clock.instant() could be
        // BEFORE current.systemFrom, creating an overlapping range.
        // MAX(clock, old.systemFrom + 1ms) guarantees chronological continuity.
        Instant now = Collections.max(List.of(
            clock.instant(),
            current.getSystemFrom().plusMillis(1)
        ));

        // Step 3: Close the current version (set system_to = now)
        current.setSystemTo(now);
        transactionRepository.save(current);

        // Step 3b: Orphan Cascade — sever stale matches
        // If the corrected transaction was MATCHED, the match was based on the
        // OLD values. Carrying MATCHED status onto a corrected amount/date/ref
        // silently breaks double-entry accounting (ledger drift).
        // Unmatch the partner so it returns to the reconciliation pool.
        if (current.getMatchedWithId() != null) {
            transactionRepository.findById(current.getMatchedWithId())
                .ifPresent(partner -> {
                    partner.setMatchStatus(MatchStatus.UNMATCHED);
                    partner.setMatchedWithId(null);
                    partner.setMatchConfidence(null);
                    transactionRepository.save(partner);
                    log.info("Orphan cascade: unmatched partner rowId={}, logicalTxId={}",
                        partner.getRowId(), partner.getLogicalTransactionId());
                });
        }

        // CRITICAL: Flush all UPDATEs before the INSERT.
        // Without this, Hibernate's JDBC batching may reorder the INSERT
        // (new version, system_to=sentinel) BEFORE the UPDATE (close old
        // version, system_to=now), causing the partial unique index
        // ux_tx_ref_source_batch to see two "current" rows and reject.
        entityManager.flush();

        // Step 4: Insert new version with corrected values
        Transaction corrected = Transaction.builder()
            .logicalTransactionId(logicalTxId)
            .batch(current.getBatch())
            .sourceType(current.getSourceType())
            .transactionRef(correctedRef != null ? correctedRef : current.getTransactionRef())
            .amount(correctedAmount != null ? correctedAmount : current.getAmount())
            .currency(current.getCurrency())
            .transactionDate(correctedDate != null ? correctedDate : current.getTransactionDate())
            .counterparty(current.getCounterparty())
            .description(current.getDescription())
            // Force UNMATCHED — the correction invalidates any prior match.
            // The transaction re-enters the reconciliation pool for re-matching.
            .matchStatus(MatchStatus.UNMATCHED)
            .matchedWithId(null)
            .matchConfidence(null)
            .rawData(current.getRawData())
            .aiReasoning(current.getAiReasoning())
            .aiModel(current.getAiModel())
            .approvedAt(current.getApprovedAt())
            .approvedBy(current.getApprovedBy())
            .reviewRationale(correctionReason)
            .uploadedBy(current.getUploadedBy())
            // Bitemporal: new version starts NOW in system time
            .validFrom(correctedDate != null
                ? correctedDate.atStartOfDay().toInstant(java.time.ZoneOffset.UTC)
                : current.getValidFrom())
            .validTo(current.getValidTo())
            .systemFrom(now)
            // system_to defaults to infinity via @Builder.Default
            .build();

        Transaction saved = transactionRepository.save(corrected);

        log.info("Transaction corrected: logicalTxId={}, oldRowId={}, newRowId={}, correctedBy={}",
            logicalTxId, current.getRowId(), saved.getRowId(), correctedBy);

        return saved;
    }
}
