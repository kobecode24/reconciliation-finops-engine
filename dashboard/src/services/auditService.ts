import api from './api'
import type { Page } from '@/types/page'
import type { AuditLog } from '@/types/audit'

export async function fetchAuditLogs(params?: {
    entityType?: string
    action?: string
    actor?: string
    from?: string
    to?: string
    page?: number
    size?: number
}): Promise<Page<AuditLog>> {
    const { data } = await api.get('/audit', { params })
    return data
}
