import { useQuery } from '@tanstack/react-query'
import { fetchBatches, fetchBatch, fetchBatchStats } from '@/services/batchService'

export function useBatches(params?: { status?: string; page?: number; size?: number }) {
    return useQuery({
        queryKey: ['batches', params],
        queryFn: () => fetchBatches(params),
        refetchInterval: 15_000,
    })
}

export function useBatch(batchId: string | undefined) {
    return useQuery({
        queryKey: ['batch', batchId],
        queryFn: () => fetchBatch(batchId!),
        enabled: !!batchId,
        refetchInterval: 5_000,
    })
}

export function useBatchStats() {
    return useQuery({
        queryKey: ['batchStats'],
        queryFn: fetchBatchStats,
        refetchInterval: 10_000,
    })
}
