export interface Batch {
    id: string
    tenantId: string
    status: BatchStatus
    fileName: string
    fileSize: number
    totalRecords: number
    matchedCount: number
    discrepancyCount: number
    createdBy: string
    createdAt: string
    completedAt: string | null
}

export type BatchStatus = 'PENDING' | 'PROCESSING' | 'COMPLETED' | 'FAILED'

export interface BatchUploadResponse {
    batchId: string
    presignedUrl: string
    objectKey: string
    expiresIn: number
}

export interface BatchStats {
    totalBatches: number
    completedBatches: number
    processingBatches: number
    totalReconciled: number
    matchRate: string
    discrepancyCount: number
}
