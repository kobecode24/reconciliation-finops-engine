package com.finops.gateway.service;

import com.finops.gateway.exception.FileValidationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * Checks the name of a file before it is uploaded. The worker detects the real format from the
 * content; the extension only decides whether the upload is accepted.
 */
@Slf4j
@Service
public class FileValidationService {

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "csv", "xlsx",
            "pdf",                       // read by the worker, uncertain rows are checked by a person
            "sta", "mt940", "940",       // SWIFT MT940
            "xml", "camt053", "camt052", "camt054",  // ISO 20022
            "bai", "bai2",               // BAI2 (US banking)
            "ret", "rem",                // CNAB (Brazil)
            "ach", "nacha",              // NACHA (US)
            "aba", "cemtext",            // ABA (Australia)
            "cfonb", "afb"               // CFONB 120 (France)
    );

    /** @throws FileValidationException if the extension is not supported */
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
            case "STA", "940" -> "MT940";
            case "BAI" -> "BAI2";
            case "RET", "REM" -> "CNAB";
            case "ACH" -> "NACHA";
            case "CEMTEXT" -> "ABA";
            case "AFB", "CFONB" -> "CFONB120";
            default -> ext;
        };
    }
}
