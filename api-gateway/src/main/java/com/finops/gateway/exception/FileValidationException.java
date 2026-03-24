package com.finops.gateway.exception;

/**
 * Thrown when an uploaded file fails validation checks
 * (unsupported format, exceeds size limit, malformed content).
 */
public class FileValidationException extends RuntimeException {

    public FileValidationException(String message) {
        super(message);
    }

    public FileValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
