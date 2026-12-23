package com.finops.worker.controller;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Read-only access to the current version of transactions, for the reconciliation table
 * and the discrepancy panel.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TransactionQueryController {

    /** The dashboard table is virtualized and loads a batch in one request. */
    private static final int MAX_PAGE_SIZE = 10_000;

    private final TransactionRepository transactionRepository;

    @GetMapping("/batches/{batchId}/transactions")
    public Page<TransactionResponse> listByBatch(
            @PathVariable UUID batchId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        PageRequest pageRequest = PageRequest.of(page, Math.min(size, MAX_PAGE_SIZE),
                Sort.by("transactionDate", "transactionRef", "rowId"));
        return transactionRepository.findByBatchId(batchId, pageRequest).map(TransactionResponse::from);
    }

    @GetMapping("/transactions/{rowId}")
    public ResponseEntity<TransactionResponse> getOne(@PathVariable UUID rowId) {
        return transactionRepository.findById(rowId)
                .map(tx -> ResponseEntity.ok(TransactionResponse.from(tx)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Matches the dashboard's {@code Transaction} type. Amounts are strings to stay exact in JavaScript. */
    public record TransactionResponse(
            UUID id,
            UUID batchId,
            String transactionRef,
            String amount,
            String currency,
            String counterparty,
            String description,
            String transactionDate,
            String sourceSystem,
            String matchStatus,
            UUID matchedWithId,
            String matchConfidence,
            Map<String, Object> rawData,
            String createdAt,
            String aiReasoning,
            String aiModel,
            String approvedAt,
            String approvedBy,
            String reviewRationale
    ) {
        static TransactionResponse from(Transaction tx) {
            return new TransactionResponse(
                    tx.getRowId(),
                    tx.getBatch().getId(),
                    tx.getTransactionRef(),
                    tx.getAmount().toPlainString(),
                    tx.getCurrency(),
                    tx.getCounterparty(),
                    tx.getDescription(),
                    tx.getTransactionDate().toString(),
                    tx.getSourceType(),
                    tx.getMatchStatus().name(),
                    tx.getMatchedWithId(),
                    tx.getMatchConfidence() != null ? tx.getMatchConfidence().toPlainString() : null,
                    tx.getRawData(),
                    tx.getCreatedAt().toString(),
                    tx.getAiReasoning(),
                    tx.getAiModel(),
                    tx.getApprovedAt() != null ? tx.getApprovedAt().toString() : null,
                    tx.getApprovedBy(),
                    tx.getReviewRationale());
        }
    }
}
