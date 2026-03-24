import { useQuery } from '@tanstack/react-query'
import { fetchAuditLogs } from '@/services/auditService'

export function useAuditLogs(params?: {
    entityType?: string
    action?: string
    actor?: string
    from?: string
    to?: string
    page?: number
    size?: number
}) {
    return useQuery({
        queryKey: ['auditLogs', params],
        queryFn: () => fetchAuditLogs(params),
    })
}
