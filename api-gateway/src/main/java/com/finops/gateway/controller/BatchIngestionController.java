package com.finops.gateway.controller;

import com.finops.gateway.dto.BatchUploadResponse;
import com.finops.gateway.dto.ClaimCheckEvent;
import com.finops.gateway.dto.InitiateUploadRequest;
import com.finops.gateway.dto.UploadTicket;
import com.finops.gateway.service.ClaimCheckService;
import com.finops.gateway.service.EventPublisherService;
import com.finops.gateway.service.FileValidationService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestHeader;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Batch file ingestion endpoint — implements the Claim-Check pattern (reactive):
 *
 * 1. Client uploads CSV/XLSX file via multipart POST
 * 2. File headers are validated (type, extension — NOT body)
 * 3. File body is streamed to MinIO via S3AsyncClient (never buffered in memory)
 * 4. A ClaimCheckEvent (containing MinIO object key) is published to Kafka
 * 5. Reconciliation Worker later retrieves the file using the object key
 *
 * The file content NEVER passes through Kafka — only the reference (claim check).
 * Memory graph stays flat: 500 concurrent uploads × 8KB buffer = 4MB total.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/batches")
@RequiredArgsConstructor
public class BatchIngestionController {

    private final FileValidationService fileValidationService;
    private final ClaimCheckService claimCheckService;
    private final EventPublisherService eventPublisherService;

    // ── Ephemeral state for presigned URL uploads ──────────────────
    // Stores upload metadata between /initiate and /confirm.
    // Entries expire after 20 minutes (matching presigned URL TTL + buffer).
    // Cleanup runs every 5 minutes on an isolated thread (not on Netty event loop).
    private final ConcurrentHashMap<UUID, PendingUpload> pendingUploads = new ConcurrentHashMap<>();
    private final ScheduledExecutorService cleanupExecutor = Executors.newSingleThreadScheduledExecutor();

    private record PendingUpload(ClaimCheckEvent event, Instant createdAt) {}

    @PostConstruct
    public void startCleanupTask() {
        cleanupExecutor.scheduleAtFixedRate(() -> {
            Instant cutoff = Instant.now().minus(Duration.ofMinutes(20));
            int removed = 0;
            var it = pendingUploads.entrySet().iterator();
            while (it.hasNext()) {
                if (it.next().getValue().createdAt().isBefore(cutoff)) {
                    it.remove();
                    removed++;
                }
            }
            if (removed > 0) log.info("Cleaned up {} expired pending uploads", removed);
        }, 5, 5, TimeUnit.MINUTES);
    }

    @PreDestroy
    public void stopCleanupTask() {
        cleanupExecutor.shutdown();
    }

    /**
     * Upload a batch file for reconciliation processing (reactive stream-through).
     * File streams directly from the HTTP socket to MinIO — zero heap buffering.
     * The 202 response is returned AFTER the full upload completes (HTTP protocol constraint).
     *
     * @param filePart the CSV/XLSX batch file as a reactive FilePart
     * @param contentLength the Content-Length header for S3 ContentLength
     * @param jwt the authenticated user's JWT token (injected by Spring Security)
     * @return Mono wrapping batch tracking ID and upload metadata
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ResponseEntity<BatchUploadResponse>> uploadBatch(
            @RequestPart("file") FilePart filePart,
            @RequestHeader(value = "Content-Length", defaultValue = "-1") long contentLength,
            @AuthenticationPrincipal Jwt jwt) {

        // 1. Extract authenticated user info from JWT
        String uploadedBy = jwt.getSubject();
        String userName = jwt.getClaimAsString("preferred_username");
        log.info("Batch upload initiated: user={}, file={}",
                userName, filePart.filename());

        // 2. Validate file headers (extension, content type — NOT body)
        fileValidationService.validate(filePart);

        // 3. Generate a unique batch ID
        UUID batchId = UUID.randomUUID();

        // 4. Stream file to MinIO (reactive: Flux<DataBuffer> → S3AsyncClient)
        return claimCheckService.uploadFile(filePart, batchId, contentLength)
                .flatMap(objectKey -> {
                    // 5. Publish ClaimCheckEvent to Kafka
                    String fileType = fileValidationService.extractFileType(filePart.filename());
                    ClaimCheckEvent event = ClaimCheckEvent.of(
                            batchId, filePart.filename(), fileType,
                            contentLength, objectKey, uploadedBy);

                    return eventPublisherService.publishBatchIngestionEvent(event)
                            .thenReturn(objectKey);
                })
                .map(objectKey -> {
                    // 6. Return batch tracking response
                    BatchUploadResponse response = BatchUploadResponse.of(
                            batchId, filePart.filename(), objectKey);
                    log.info("Batch upload completed: batchId={}, objectKey={}", batchId, objectKey);
                    return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
                });
    }

    // ── Pre-Signed URL Endpoint ────────────────────────────────────

    /**
     * Initiate a pre-signed URL upload — the client sends file METADATA only.
     * The Gateway generates a pre-signed PUT URL (< 1ms, in-memory HMAC signing)
     * and returns it so the client can upload the file directly to MinIO.
     *
     * <p>This decouples the Gateway from file transfer:
     * <ul>
     *   <li>Gateway response time: < 50ms (no file I/O)</li>
     *   <li>Client uploads directly to MinIO (full NIC bandwidth)</li>
     *   <li>Header: {@code x-amz-content-sha256: UNSIGNED-PAYLOAD}</li>
     * </ul>
     *
     * @param request file metadata (filename, sizeBytes)
     * @param jwt     authenticated user's JWT token
     * @return Mono wrapping the pre-signed URL and batch tracking info
     */
    @PostMapping("/initiate")
    public Mono<ResponseEntity<UploadTicket>> initiateUpload(
            @RequestBody InitiateUploadRequest request,
            @AuthenticationPrincipal Jwt jwt) {

        String uploadedBy = jwt.getSubject();
        String userName = jwt.getClaimAsString("preferred_username");
        log.info("Pre-signed upload initiated: user={}, file={}, size={} bytes",
                userName, request.filename(), request.sizeBytes());

        // Validate file extension
        fileValidationService.validateFilename(request.filename());

        UUID batchId = UUID.randomUUID();

        // Generate pre-signed PUT URL (in-memory, no network call)
        ClaimCheckService.PresignResult presign = claimCheckService.presignPutObject(batchId, request.filename());

        // Store event for deferred Kafka publishing in /confirm (after file upload)
        String fileType = fileValidationService.extractFileType(request.filename());
        ClaimCheckEvent event = ClaimCheckEvent.of(
                batchId, request.filename(), fileType,
                request.sizeBytes(), presign.objectKey(), uploadedBy);

        pendingUploads.put(batchId, new PendingUpload(event, Instant.now()));
        log.info("Upload metadata stored for deferred Kafka publish: batchId={}", batchId);

        return Mono.just(ResponseEntity.ok(
                UploadTicket.of(batchId, presign.presignedUrl(),
                        presign.objectKey(), presign.expiresAt())));
    }

    // ── Confirm Upload Endpoint ─────────────────────────────────────

    /**
     * Confirm file upload — publishes ClaimCheckEvent to Kafka NOW.
     * Called by the frontend AFTER uploading the file to MinIO via presigned URL.
     *
     * <p>The event is only published after explicit confirmation, ensuring the
     * Kafka consumer will never attempt to process a non-existent file.
     *
     * @param id the batch ID returned from /initiate
     * @return 202 Accepted if event published, 404 if batch ID unknown/expired
     */
    @PostMapping("/{id}/confirm")
    public Mono<ResponseEntity<Void>> confirmUpload(@PathVariable UUID id) {
        PendingUpload pending = pendingUploads.remove(id);
        if (pending == null) {
            log.warn("Confirm called for unknown/expired batchId={}", id);
            return Mono.just(ResponseEntity.notFound().build());
        }
        log.info("Upload confirmed, publishing Kafka event: batchId={}", id);
        return eventPublisherService.publishBatchIngestionEvent(pending.event())
                .thenReturn(ResponseEntity.accepted().build());
    }
}
