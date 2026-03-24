package com.finops.gateway.service;

import com.finops.gateway.exception.FileValidationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * Validates uploaded batch files before storage.
 * In WebFlux, validation operates on FilePart headers (filename, content-type)
 * rather than reading the file body — the body streams directly to MinIO.
 *
 * Checks: file extension (CSV/XLSX), content type header.
 * Size validation is handled by Spring WebFlux codec limits.
 */
@Slf4j
@Service
public class FileValidationService {

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "csv", "xlsx", "xls",
            "sta", "mt940", "940",       // SWIFT MT940
            "xml", "camt053",             // ISO 20022 CAMT.053
            "bai", "bai2",               // BAI2 (US banking)
            "ret", "rem"                 // CNAB (Brazilian banking)
    );

    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "text/csv",
            "text/plain",                 // MT940, BAI2 text formats
            "application/xml",            // CAMT.053
            "text/xml",                   // CAMT.053 alternative
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/octet-stream"    // Generic binary — many browsers fall back to this
    );

    /**
     * Validates a reactive FilePart by inspecting headers only (filename + content type).
     * Does NOT read the file body — that streams directly to MinIO.
     *
     * @param filePart the uploaded file
     * @throws FileValidationException if validation fails
     */
    public void validate(FilePart filePart) {
        if (filePart == null) {
            throw new FileValidationException("File is required and cannot be empty");
        }

        String filename = filePart.filename();
        if (filename == null || filename.isBlank()) {
            throw new FileValidationException("File must have a valid filename");
        }

        // Validate file extension
        if (!filename.contains(".")) {
            throw new FileValidationException("File must have a valid extension (.csv, .xlsx, .mt940, .xml, .bai2, etc.)");
        }

        String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase();
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new FileValidationException(
                    String.format("Unsupported file extension '.%s'. Allowed: %s",
                            extension, ALLOWED_EXTENSIONS));
        }

        // Validate content type from headers (best-effort, some browsers may send octet-stream)
        var contentType = filePart.headers().getContentType();
        if (contentType != null && !ALLOWED_CONTENT_TYPES.contains(contentType.toString())) {
            log.warn("Unexpected content type '{}' for file '{}', proceeding with extension check",
                    contentType, filename);
        }

        log.info("File validation passed: name={}, type={}", filename, extension);
    }

    /**
     * Validates a filename string (for Pre-Signed URL flow where no FilePart is available).
     * Checks extension only — content type validation isn't possible without the actual file.
     *
     * @param filename the proposed filename
     * @throws FileValidationException if the extension is not allowed
     */
    public void validateFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            throw new FileValidationException("Filename is required and cannot be empty");
        }
        if (!filename.contains(".")) {
            throw new FileValidationException("File must have a valid extension (.csv, .xlsx, .mt940, .xml, .bai2, etc.)");
        }
        String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase();
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new FileValidationException(
                    String.format("Unsupported file extension '.%s'. Allowed: %s",
                            extension, ALLOWED_EXTENSIONS));
        }
        log.info("Filename validation passed: name={}", filename);
    }

    /**
     * Extracts the file type (CSV or XLSX) from the filename extension.
     */
    public String extractFileType(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            return "UNKNOWN";
        }
        String ext = fileName.substring(fileName.lastIndexOf('.') + 1).toUpperCase();
        return switch (ext) {
            case "XLS" -> "XLSX";
            case "STA", "940" -> "MT940";
            case "BAI" -> "BAI2";
            case "RET", "REM" -> "CNAB";
            case "CAMT053" -> "CAMT053";
            default -> ext;
        };
    }
}
