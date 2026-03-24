export interface AuditLog {
    id: number
    entityType: string
    entityId: string
    action: AuditAction
    actor: string
    beforeState: Record<string, unknown> | null
    afterState: Record<string, unknown> | null
    ipAddress: string
    traceId: string
    createdAt: string
}

export type AuditAction = 'CREATE' | 'UPDATE' | 'DELETE' | 'MATCH' | 'UPLOAD' | 'RESOLVE'
