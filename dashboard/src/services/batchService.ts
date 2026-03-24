import api from './api'
import type { Batch, BatchStats, BatchUploadResponse } from '@/types/batch'
import type { Transaction } from '@/types/transaction'

/**
 * Request a presigned URL for direct-to-MinIO upload.
 * Control Plane only — no file data is sent to the backend.
 *
 * Maps to: POST /api/v1/batches/initiate (BatchIngestionController)
 * Returns: UploadTicket { batchId, presignedUrl, objectKey, expiresAt }
 */
export async function requestPresignedUrl(params: {
    fileName: string
    fileSize: number
    contentType: string
    sha256Checksum: string
}): Promise<BatchUploadResponse> {
    const { data } = await api.post<BatchUploadResponse>(
        '/batches/initiate',
        {
            filename: params.fileName,
            sizeBytes: params.fileSize,
            contentType: params.contentType,
            sha256Checksum: params.sha256Checksum,
        }
    )
    return data
}

/**
 * Confirm upload completion after direct PUT to MinIO.
 */
export async function confirmUpload(batchId: string): Promise<void> {
    await api.post(`/batches/${batchId}/confirm`)
}

/**
 * Fetch all batches with optional filters.
 */
export async function fetchBatches(params?: {
    status?: string
    page?: number
    size?: number
}): Promise<{ content: Batch[]; totalElements: number }> {
    const { data } = await api.get('/batches', { params })
    return data
}

/**
 * Fetch a single batch by ID.
 */
export async function fetchBatch(batchId: string): Promise<Batch> {
    const { data } = await api.get<Batch>(`/batches/${batchId}`)
    return data
}

/**
 * Fetch batch statistics for the dashboard.
 */
export async function fetchBatchStats(): Promise<BatchStats> {
    const { data } = await api.get<BatchStats>('/batches/stats')
    return data
}

/**
 * Fetch transactions for a specific batch.
 */
export async function fetchTransactions(
    batchId: string,
    params?: { matchStatus?: string; page?: number; size?: number }
): Promise<{ content: Transaction[]; totalElements: number }> {
    const { data } = await api.get(`/batches/${batchId}/transactions`, {
        params,
    })
    return data
}
