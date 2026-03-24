package com.finops.worker.controller;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Batch status query API — provides read-only access to batch processing state.
 *
 * <p>Endpoints:
 * <ul>
 *   <li>GET  /api/v1/batches/{id}  — single batch status</li>
 *   <li>GET  /api/v1/batches       — paginated list of all batches</li>
 *   <li>GET  /api/v1/batches/stats — aggregate batch statistics</li>
 * </ul>
 *
 * <p>This controller lives in the Worker module because {@link ReconciliationBatch}
 * and its PostgreSQL backing table are owned by this module. The API Gateway
 * proxies these read requests in production.
 *
 * <p><strong>Bounded context:</strong> Upload confirmation and workflow triggering
 * are handled by the Kafka consumer ({@code BatchIngestionConsumer}), not by HTTP.
 * The worker's only ingestion input is the Kafka partition, reducing attack surface.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/batches")
@RequiredArgsConstructor
public class BatchQueryController {

    private final BatchRepository batchRepository;

    // ── GET Endpoints ────────────────────────────────────────────

    /**
     * Get a single batch by ID.
     *
     * @param id batch UUID
     * @return the batch entity or 404
     */
    @GetMapping("/{id}")
    public ResponseEntity<BatchResponse> getBatch(@PathVariable UUID id) {
        return batchRepository.findById(id)
                .map(batch -> ResponseEntity.ok(BatchResponse.from(batch)))
                .orElseGet(() -> {
                    log.warn("Batch not found: id={}", id);
                    return ResponseEntity.notFound().build();
                });
    }

    /**
     * List all batches with pagination, sorted by creation date (newest first).
     *
     * @param page page number (0-indexed)
     * @param size page size (default 20, max 100)
     * @return paginated batch list
     */
    @GetMapping
    public Page<BatchResponse> listBatches(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        size = Math.min(size, 100); // Cap at 100
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by("createdAt").descending());
        return batchRepository.findAll(pageRequest).map(BatchResponse::from);
    }

    /**
     * Aggregate batch statistics for the dashboard KPIs.
     *
     * <p>Response shape matches the frontend's {@code BatchStats} TypeScript interface.
     * Uses COALESCE-protected aggregate queries for Day Zero safety (empty tables → 0).
     * Division-by-zero guard prevents ArithmeticException/NaN on matchRate calculation.
     */
    @GetMapping("/stats")
    public StatsResponse getStats() {
        long totalBatches     = batchRepository.count();
        long completedBatches = batchRepository.countByStatus(BatchStatus.COMPLETED);
        long processingBatches = batchRepository.countByStatus(BatchStatus.PROCESSING);
        long totalReconciled  = batchRepository.sumTotalRecords();   // COALESCE → 0
        long matchedRecords   = batchRepository.sumMatchedRecords(); // COALESCE → 0
        long discrepancyCount = batchRepository.sumDiscrepancies();  // COALESCE → 0

        // Division-by-zero guard: if no records have been reconciled, return "0.00"
        // instead of causing ArithmeticException (integer) or NaN (floating-point)
        String matchRate = totalReconciled == 0
                ? "0.00"
                : String.format("%.2f", (matchedRecords * 100.0) / totalReconciled);

        return new StatsResponse(
                totalBatches, completedBatches, processingBatches,
                totalReconciled, matchRate, discrepancyCount
        );
    }

    // ── DTOs ─────────────────────────────────────────────────────

    /**
     * Dashboard KPI statistics — matches frontend {@code BatchStats} TypeScript interface.
     */
    public record StatsResponse(
            long totalBatches,
            long completedBatches,
            long processingBatches,
            long totalReconciled,
            String matchRate,
            long discrepancyCount
    ) {}

    /**
     * Read-only projection of a ReconciliationBatch — hides internal fields
     * like the transaction list from API consumers.
     */
    public record BatchResponse(
            UUID id,
            String fileName,
            String fileType,
            Long fileSizeBytes,
            String status,
            Integer totalRecords,
            Integer matchedRecords,
            Integer unmatchedRecords,
            Integer discrepancies,
            String uploadedBy,
            String errorMessage,
            String createdAt,
            String updatedAt,
            String completedAt
    ) {
        public static BatchResponse from(ReconciliationBatch b) {
            return new BatchResponse(
                    b.getId(),
                    b.getFileName(),
                    b.getFileType(),
                    b.getFileSizeBytes(),
                    b.getStatus() != null ? b.getStatus().name() : "UNKNOWN",
                    b.getTotalRecords(),
                    b.getMatchedRecords(),
                    b.getUnmatchedRecords(),
                    b.getDiscrepancies(),
                    b.getUploadedBy(),
                    b.getErrorMessage(),
                    b.getCreatedAt() != null ? b.getCreatedAt().toString() : null,
                    b.getUpdatedAt() != null ? b.getUpdatedAt().toString() : null,
                    b.getCompletedAt() != null ? b.getCompletedAt().toString() : null
            );
        }
    }
}
