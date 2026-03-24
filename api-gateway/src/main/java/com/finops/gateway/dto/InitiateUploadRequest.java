package com.finops.gateway.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Request body for initiating a Pre-Signed URL upload.
 * The client provides file metadata; the Gateway creates the batch and
 * returns a pre-signed PUT URL for direct-to-MinIO upload.
 */
public record InitiateUploadRequest(
        @NotBlank(message = "Filename is required")
        @Pattern(regexp = "^.+\\.(csv|xlsx|xls)$", flags = Pattern.Flag.CASE_INSENSITIVE,
                message = "File must be CSV, XLSX, or XLS")
        String filename,

        @Min(value = 1, message = "File size must be positive")
        long sizeBytes
) {
}
