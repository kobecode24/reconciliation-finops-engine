/** Mirrors BatchQueryController.BatchResponse in reconciliation-worker */
export interface Batch {
    id: string
    status: BatchStatus
    fileName: string
    fileSizeBytes: number | null
    totalRecords: number
    matchedRecords: number
    unmatchedRecords: number
    discrepancies: number
    uploadedBy: string | null
    createdAt: string
    completedAt: string | null
}

export type BatchStatus =
    | 'PENDING'
    | 'VALIDATING'
    | 'PROCESSING'
    | 'MATCHED'
    | 'AWAITING_REVIEW'
    | 'COMPLETED'
    | 'FAILED'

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
