package com.finops.worker.controller;

import com.finops.worker.domain.entity.HistoricalTransaction;
import com.finops.worker.domain.repository.HistoricalTransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Phase 2 — Time-Travel Query Controller.
 *
 * <p>Provides endpoints for auditors to view the full bitemporal history
 * of a transaction, including all corrections and their timestamps.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/history")
@RequiredArgsConstructor
public class TransactionHistoryController {

    private final HistoricalTransactionRepository historyRepository;

    /**
     * Get the full revision history of a logical transaction.
     */
    @GetMapping("/{logicalTxId}")
    @PreAuthorize("hasAnyRole('AUDITOR', 'ADMIN')")
    public ResponseEntity<List<HistoricalTransaction>> getHistory(@PathVariable UUID logicalTxId) {
        List<HistoricalTransaction> history =
            historyRepository.findByLogicalTransactionIdOrderBySystemFromDesc(logicalTxId);

        if (history.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(history);
    }

    /**
     * Time-travel query — get the version that was current at a specific point in time.
     *
     * @param logicalTxId the logical transaction ID
     * @param asOf        ISO-8601 timestamp (e.g., "2025-03-15T10:30:00Z")
     */
    @GetMapping("/{logicalTxId}/as-of")
    @PreAuthorize("hasAnyRole('AUDITOR', 'ADMIN')")
    public ResponseEntity<List<HistoricalTransaction>> getAsOf(
            @PathVariable UUID logicalTxId,
            @RequestParam Instant asOf) {

        List<HistoricalTransaction> versions = historyRepository.findAsOf(logicalTxId, asOf);

        if (versions.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(versions);
    }
}
