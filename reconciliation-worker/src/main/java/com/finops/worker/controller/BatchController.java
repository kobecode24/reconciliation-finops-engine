package com.finops.worker.controller;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.pdf.StatementDraft;
import com.finops.worker.service.NotFoundException;
import com.finops.worker.service.StatementDraftService;
import com.finops.worker.service.StatementDraftService.Reviewed;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** The uploaded files and their transactions. */
@RestController
@RequestMapping("/api/v1/batches")
@RequiredArgsConstructor
class BatchController {

    private final BatchRepository batches;
    private final TransactionRepository transactions;
    private final JdbcClient jdbc;
    private final StatementDraftService drafts;

    /** Newest first. All filters are optional, the dates are inclusive and in UTC. */
    @GetMapping
    Page<BatchView> list(@RequestParam(required = false) BatchStatus status,
                         @RequestParam(required = false) UUID accountId,
                         @RequestParam(required = false) String search,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                         @RequestParam(defaultValue = "0") int page,
                         @RequestParam(defaultValue = "20") int size) {
        return batches.findAll((root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (status != null) where.add(cb.equal(root.get("status"), status));
            if (accountId != null) where.add(cb.equal(root.get("accountId"), accountId));
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.toLowerCase(Locale.ROOT).replaceAll("([\\\\%_])", "\\\\$1") + "%";
                where.add(cb.like(cb.lower(root.get("fileName")), pattern, '\\'));
            }
            if (from != null) where.add(cb.greaterThanOrEqualTo(root.get("createdAt"), startOf(from)));
            if (to != null) where.add(cb.lessThan(root.get("createdAt"), startOf(to.plusDays(1))));
            return cb.and(where);
        }, PageRequest.of(page, Math.min(size, 100), Sort.by("createdAt").descending())).map(BatchView::of);
    }

    @GetMapping("/{id}")
    BatchView get(@PathVariable UUID id) {
        return batches.findById(id).map(BatchView::of).orElseThrow(() -> new NotFoundException("Batch"));
    }

    @GetMapping("/{id}/transactions")
    Page<TransactionView> transactions(@PathVariable UUID id,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "100") int size) {
        return transactions.findByBatchIdAndSystemTo(id, Transaction.CURRENT,
                PageRequest.of(page, Math.min(size, 1000), Sort.by("rowNumber"))).map(TransactionView::of);
    }

    /** What was read from a PDF that needs a person. */
    @GetMapping("/{id}/draft")
    StatementDraft draft(@PathVariable UUID id) {
        return drafts.draft(id);
    }

    @GetMapping(value = "/{id}/draft/pages/{page}", produces = MediaType.IMAGE_PNG_VALUE)
    byte[] page(@PathVariable UUID id, @PathVariable int page) throws IOException {
        return drafts.picture(id, page);
    }

    @PostMapping("/{id}/draft/confirm")
    void confirm(@PathVariable UUID id, @Valid @RequestBody ReviewedStatement statement, @CurrentUser String user) {
        drafts.confirm(id, new Reviewed(statement.openingBalance(), statement.closingBalance(), statement.rows().stream()
                .map(row -> new Reviewed.Row(row.date(), row.text(), row.amount())).toList()), user);
    }

    @PostMapping("/{id}/draft/discard")
    void discard(@PathVariable UUID id, @CurrentUser String user) {
        drafts.discard(id, user);
    }

    record ReviewedStatement(@NotNull BigDecimal openingBalance, @NotNull BigDecimal closingBalance,
                             @NotEmpty @Size(max = 20_000) List<@Valid Row> rows) {
        @Schema(name = "ReviewedRow")
        record Row(@NotNull LocalDate date, @NotNull @Size(max = 2000) String text, @NotNull BigDecimal amount) {
        }
    }

    /** Numbers for the start page. */
    @GetMapping("/stats")
    Stats stats() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM reconciliation_batches) AS total_batches,
                               (SELECT count(*) FROM reconciliation_batches WHERE status = 'IMPORTED') AS imported_batches,
                               (SELECT count(*) FROM reconciliation_batches WHERE status IN ('PENDING', 'PROCESSING', 'NEEDS_REVIEW')) AS processing_batches,
                               (SELECT count(*) FROM reconciliation_batches WHERE status = 'FAILED') AS failed_batches,
                               t.total AS transactions, t.matched, t.discrepancies,
                               CASE WHEN t.total = 0 THEN NULL ELSE round(100.0 * (t.matched + t.discrepancies) / t.total, 1) END AS match_rate,
                               (SELECT count(*) FROM breaks WHERE status = 'OPEN') AS open_items,
                               (SELECT count(*) FROM breaks WHERE status = 'OPEN' AND due_date < current_date) AS overdue_items,
                               (SELECT count(*) FROM match_groups WHERE status IN ('PROPOSED', 'UNMATCH_PROPOSED')) AS pending_reviews
                        FROM (SELECT count(*) AS total, count(*) FILTER (WHERE match_status = 'MATCHED') AS matched,
                                     count(*) FILTER (WHERE match_status = 'DISCREPANCY') AS discrepancies
                              FROM transactions WHERE system_to = '9999-12-31T23:59:59Z') t""")
                .query(Stats.class).single();
    }

    private static Instant startOf(LocalDate date) {
        return date.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    /** @param matchRate percent of all transactions, null without any */
    record Stats(long totalBatches, long importedBatches, long processingBatches, long failedBatches, long transactions,
                 long matched, long discrepancies, BigDecimal matchRate, long openItems, long overdueItems,
                 long pendingReviews) {
    }

    record BatchView(UUID id, String fileName, String fileType, Long fileSizeBytes, UUID accountId, String side,
                     BatchStatus status, Integer totalRecords, BigDecimal openingBalance, BigDecimal closingBalance,
                     String uploadedBy, boolean synthetic, String errorMessage, Instant createdAt,
                     Instant completedAt) {

        static BatchView of(ReconciliationBatch batch) {
            return new BatchView(batch.getId(), batch.getFileName(), batch.getFileType(), batch.getFileSizeBytes(),
                    batch.getAccountId(), batch.getSide() == null ? null : batch.getSide().name(), batch.getStatus(),
                    batch.getTotalRecords(), batch.getOpeningBalance(), batch.getClosingBalance(), batch.getUploadedBy(),
                    batch.isSynthetic(), batch.getErrorMessage(), batch.getCreatedAt(), batch.getCompletedAt());
        }
    }
}
