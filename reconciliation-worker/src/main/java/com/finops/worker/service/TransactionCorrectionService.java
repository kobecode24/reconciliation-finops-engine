package com.finops.worker.service;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
                "AND t.systemTo = '9999-12-31T23:59:59Z'",
                Transaction.class)
            .setParameter("logicalTxId", logicalTxId)
            .setLockMode(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
            .getSingleResult();

        Instant now = Instant.now();

        // Step 2: Close the current version (set system_to = now)
        current.setSystemTo(now);
        transactionRepository.save(current);

        // Step 3: Insert new version with corrected values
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
            .matchStatus(current.getMatchStatus())
            .matchedWithId(current.getMatchedWithId())
            .matchConfidence(current.getMatchConfidence())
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
