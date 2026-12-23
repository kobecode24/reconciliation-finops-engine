/** Mirrors AuditLog in audit-service */
export interface AuditLog {
    id: string
    entityType: string
    entityId: string
    action: AuditAction
    actor: string
    previousState: Record<string, unknown> | null
    newState: Record<string, unknown> | null
    ipAddress: string | null
    traceId: string | null
    createdAt: string
}

export type AuditAction =
    | 'CREATE'
    | 'UPDATE'
    | 'DELETE'
    | 'MATCH'
    | 'REJECT'
    | 'MANUAL_OVERRIDE'
    | 'STATUS_CHANGE'
    | 'FILE_UPLOAD'
    | 'FILE_DOWNLOAD'
