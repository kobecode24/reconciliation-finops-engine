package com.finops.audit.domain.enums;

/** What was done. The event type says it in more detail. */
public enum AuditAction {
    CREATE,
    UPDATE,
    DELETE,
    MATCH,
    REJECT,
    MANUAL_OVERRIDE,
    STATUS_CHANGE,
    FILE_UPLOAD,
    FILE_DOWNLOAD,
    LOGIN,
    LOGIN_FAILED,
    LOGOUT
}
