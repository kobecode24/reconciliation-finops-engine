package com.finops.worker.controller;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.matching.Side;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/** @param systemTo null for the current version */
record TransactionView(UUID id, UUID logicalTransactionId, UUID batchId, int rowNumber, Side side, String reference,
                       BigDecimal amount, String currency, LocalDate date, String counterparty, String description,
                       MatchStatus matchStatus, UUID matchGroupId, String uploadedBy, String correctedBy,
                       String correctionReason, Map<String, Object> rawData, Instant validFrom, Instant systemFrom,
                       Instant systemTo) {

    static TransactionView of(Transaction t) {
        return new TransactionView(t.getRowId(), t.getLogicalTransactionId(), t.getBatchId(), t.getRowNumber(), t.getSide(),
                t.getTransactionRef(), t.getAmount(), t.getCurrency(), t.getTransactionDate(), t.getCounterparty(),
                t.getDescription(), t.getMatchStatus(), t.getMatchGroupId(), t.getUploadedBy(), t.getCorrectedBy(),
                t.getCorrectionReason(), t.getRawData(), t.getValidFrom(), t.getSystemFrom(),
                Transaction.CURRENT.equals(t.getSystemTo()) ? null : t.getSystemTo());
    }
}
