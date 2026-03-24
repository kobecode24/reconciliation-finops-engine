import api from './api'
import type { AuditLog } from '@/types/audit'

export async function fetchAuditLogs(params?: {
    entityType?: string
    action?: string
    actor?: string
    from?: string
    to?: string
    page?: number
    size?: number
}): Promise<{ content: AuditLog[]; totalElements: number }> {
    const { data } = await api.get('/audit', { params })
    return data
}
