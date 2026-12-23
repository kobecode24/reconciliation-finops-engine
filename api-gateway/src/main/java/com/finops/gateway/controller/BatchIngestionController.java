package com.finops.gateway.controller;

import com.finops.common.tenant.TenantClaim;
import com.finops.gateway.dto.ClaimCheckEvent;
import com.finops.gateway.dto.InitiateUploadRequest;
import com.finops.gateway.dto.UploadTicket;
import com.finops.gateway.service.ClaimCheckService;
import com.finops.gateway.service.EventPublisherService;
import com.finops.gateway.service.FileValidationService;
import com.finops.gateway.service.PendingUploadStore;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.UUID;

/**
 * File upload in two steps: {@code initiate} returns a pre-signed URL, the browser sends the
 * file to object storage, and {@code confirm} hands it to the worker through Kafka.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/batches")
@RequiredArgsConstructor
public class BatchIngestionController {

    private final FileValidationService fileValidationService;
    private final ClaimCheckService claimCheckService;
    private final EventPublisherService eventPublisherService;
    private final PendingUploadStore pendingUploads;

    @Value("${app.upload.max-size}")
    private DataSize maxSize;

    @PostMapping("/initiate")
    public Mono<UploadTicket> initiateUpload(@Valid @RequestBody InitiateUploadRequest request,
                                             @AuthenticationPrincipal Jwt jwt) {
        fileValidationService.validateFilename(request.filename());
        if (request.sizeBytes() > maxSize.toBytes()) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE,
                    "The file is larger than " + maxSize.toMegabytes() + " MB");
        }

        String tenant = tenant(jwt);
        UUID batchId = UUID.randomUUID();
        ClaimCheckService.PresignResult presign = claimCheckService.presignPutObject(
                tenant, batchId, request.filename(), request.sizeBytes());

        ClaimCheckEvent event = new ClaimCheckEvent(
                batchId, tenant, request.filename(),
                fileValidationService.extractFileType(request.filename()),
                request.sizeBytes(), presign.objectKey(), jwt.getSubject(), Instant.now(),
                request.accountId(), request.side(),
                request.openingBalance(), request.closingBalance());

        return pendingUploads.save(event)
                .thenReturn(UploadTicket.of(batchId, presign.presignedUrl(), presign.objectKey(), presign.expiresAt()));
    }

    /**
     * Publishes the upload. The pending entry is deleted only after Kafka accepted the event, so
     * a failed call can be repeated; the worker ignores a batch it already knows.
     */
    @PostMapping("/{id}/confirm")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Mono<Void> confirmUpload(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        String tenant = tenant(jwt);
        return pendingUploads.find(id)
                .filter(event -> event.tenantId().equals(tenant) && event.uploadedBy().equals(jwt.getSubject()))
                .switchIfEmpty(Mono.error(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Unknown or expired upload")))
                .flatMap(event -> claimCheckService.uploadedSize(event.objectKey())
                        .switchIfEmpty(Mono.error(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                                "The file has not been uploaded")))
                        .then(eventPublisherService.publishBatchIngestionEvent(event)))
                .then(Mono.defer(() -> pendingUploads.delete(id)));
    }

    private static String tenant(Jwt jwt) {
        return TenantClaim.from(jwt.getClaims()).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.FORBIDDEN, "The token does not name one organization"));
    }
}
