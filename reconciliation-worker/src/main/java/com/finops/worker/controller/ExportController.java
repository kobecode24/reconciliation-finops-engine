package com.finops.worker.controller;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.StringWriter;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Export controller for batch reconciliation data.
 *
 * <p>Provides CSV export for transactions within a batch or pending reviews.
 * All exports include audit-ready metadata (timestamps, match status, AI reasoning).
 *
 * <p><strong>Endpoints:</strong>
 * <ul>
 *   <li>{@code GET /api/v1/batches/{id}/export/csv} — All transactions in batch</li>
 *   <li>{@code GET /api/v1/review/export/csv} — All pending AI reviews</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ExportController {

    private final TransactionRepository transactionRepository;

    /**
     * Export all transactions in a batch as CSV.
     * Includes match status, confidence, AI reasoning, and review details.
     */
    @GetMapping("/batches/{batchId}/export/csv")
    public ResponseEntity<byte[]> exportBatchCsv(@PathVariable String batchId) {
        log.info("Exporting batch {} as CSV", batchId);

        List<Transaction> transactions = transactionRepository.findAll()
                .stream()
                .filter(tx -> batchId.equals(tx.getBatch() != null ? tx.getBatch().getId().toString() : ""))
                .toList();

        String csv = buildCsv(transactions);
        String filename = "batch_" + batchId + "_" + timestamp() + ".csv";

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(csv.getBytes());
    }

    /**
     * Export all pending AI-suggested reviews as CSV.
     */
    @GetMapping("/review/export/csv")
    public ResponseEntity<byte[]> exportPendingReviewsCsv() {
        log.info("Exporting pending reviews as CSV");

        var pending = transactionRepository.findByMatchStatus(
                com.finops.worker.domain.enums.MatchStatus.AI_SUGGESTED,
                org.springframework.data.domain.Pageable.unpaged());

        String csv = buildCsv(pending.getContent());
        String filename = "pending_reviews_" + timestamp() + ".csv";

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(csv.getBytes());
    }

    // ── Private Helpers ──────────────────────────────────────────

    private String buildCsv(List<Transaction> transactions) {
        StringWriter writer = new StringWriter();

        // CSV header
        writer.write("id,transaction_ref,amount,currency,transaction_date,counterparty,");
        writer.write("description,source_type,match_status,match_confidence,");
        writer.write("ai_reasoning,approved_at,approved_by,review_rationale,rejection_reason\n");

        // Data rows
        for (Transaction tx : transactions) {
            writer.write(csvEscape(tx.getRowId() != null ? tx.getRowId().toString() : ""));
            writer.write(",");
            writer.write(csvEscape(tx.getTransactionRef()));
            writer.write(",");
            writer.write(tx.getAmount() != null ? tx.getAmount().toPlainString() : "0");
            writer.write(",");
            writer.write(csvEscape(tx.getCurrency()));
            writer.write(",");
            writer.write(tx.getTransactionDate() != null ? tx.getTransactionDate().toString() : "");
            writer.write(",");
            writer.write(csvEscape(tx.getCounterparty()));
            writer.write(",");
            writer.write(csvEscape(tx.getDescription()));
            writer.write(",");
            writer.write(csvEscape(tx.getSourceType()));
            writer.write(",");
            writer.write(tx.getMatchStatus() != null ? tx.getMatchStatus().name() : "");
            writer.write(",");
            writer.write(tx.getMatchConfidence() != null ? tx.getMatchConfidence().toPlainString() : "");
            writer.write(",");
            writer.write(csvEscape(tx.getAiReasoning()));
            writer.write(",");
            writer.write(tx.getApprovedAt() != null ? tx.getApprovedAt().toString() : "");
            writer.write(",");
            writer.write(csvEscape(tx.getApprovedBy()));
            writer.write(",");
            writer.write(csvEscape(tx.getReviewRationale()));
            writer.write(",");
            writer.write(csvEscape(tx.getRejectionReason()));
            writer.write("\n");
        }

        return writer.toString();
    }

    private String csvEscape(String value) {
        if (value == null) return "";
        // Escape quotes and wrap in quotes if contains comma, quote or newline
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private String timestamp() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
    }
}
