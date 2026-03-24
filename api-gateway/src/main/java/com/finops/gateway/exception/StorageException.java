package com.finops.gateway.exception;

/**
 * Thrown when MinIO storage operations fail
 * (upload failure, connection timeout, bucket not found).
 */
public class StorageException extends RuntimeException {

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
