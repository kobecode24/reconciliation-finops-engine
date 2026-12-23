import api from './api'
import type { Page } from '@/types/page'

/**
 * Review item — matches TransactionReviewController.ReviewItemResponse
 */
export interface ReviewItem {
    id: string
    transactionRef: string
    amount: string
    currency: string
    transactionDate: string | null
    counterparty: string | null
    description: string | null
    matchStatus: string
    matchConfidence: string | null
    aiReasoning: string | null
    aiModel: string | null
    approvedAt: string | null
    approvedBy: string | null
    reviewRationale: string | null
    batchId: string | null
    createdAt: string | null
}

/**
 * Fetch paginated AI_SUGGESTED transactions awaiting review.
 */
export async function fetchPendingReviews(params?: {
    page?: number
    size?: number
}): Promise<Page<ReviewItem>> {
    const { data } = await api.get('/review/pending', { params })
    return data
}

/**
 * Get count of pending reviews — used for nav badge.
 */
export async function fetchPendingCount(): Promise<number> {
    const { data } = await api.get<number>('/review/count')
    return data
}

/**
 * Approve an AI-suggested match.
 */
export async function approveTransaction(
    txId: string,
    rationale: string
): Promise<ReviewItem> {
    const { data } = await api.post<ReviewItem>(`/review/${txId}/approve`, {
        rationale,
    })
    return data
}

/**
 * Reject an AI-suggested match.
 */
export async function rejectTransaction(
    txId: string,
    rationale: string
): Promise<ReviewItem> {
    const { data } = await api.post<ReviewItem>(`/review/${txId}/reject`, {
        rationale,
    })
    return data
}

/**
 * Bulk approve all AI_SUGGESTED above a confidence threshold.
 */
export async function bulkApprove(
    minConfidencePercent: number,
    rationale: string
): Promise<{ approvedCount: number; eligibleCount: number }> {
    const { data } = await api.post('/review/bulk-approve', {
        minConfidencePercent,
        rationale,
    })
    return data
}
