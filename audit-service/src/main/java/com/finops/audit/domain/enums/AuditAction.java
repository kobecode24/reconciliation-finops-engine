package com.finops.audit.domain.enums;

/**
 * Audit log action types — tracks all operations for compliance.
 */
public enum AuditAction {
    CREATE,
    UPDATE,
    DELETE,
    MATCH,
    REJECT,
    MANUAL_OVERRIDE,
    STATUS_CHANGE,
    FILE_UPLOAD,
    FILE_DOWNLOAD
}
