/**
 * Review Service Tests — Tier 2 #7 (HITL Approve/Reject Mutations)
 *
 * Verifies:
 * - fetchPendingReviews returns paginated AI_SUGGESTED items
 * - fetchPendingCount returns the numeric count
 * - approveTransaction sends POST with rationale, returns updated item
 * - rejectTransaction sends POST with rationale, returns updated item
 * - bulkApprove sends confidence threshold, returns counts
 */
import { describe, it, expect } from 'vitest'
import {
    fetchPendingReviews,
    fetchPendingCount,
    approveTransaction,
    rejectTransaction,
    bulkApprove,
} from '../reviewService'

describe('reviewService', () => {
    it('fetchPendingReviews returns paginated review items', async () => {
        const result = await fetchPendingReviews({ page: 0, size: 20 })

        expect(result.content).toHaveLength(2)
        expect(result.page.totalElements).toBe(2)
        expect(result.content[0].id).toBe('review-001')
        expect(result.content[0].matchStatus).toBe('AI_SUGGESTED')
        // Monetary values must be strings (IEEE 754 safety)
        expect(typeof result.content[0].amount).toBe('string')
        expect(result.content[0].amount).toBe('1234.56')
    })

    it('fetchPendingCount returns the numeric count of pending reviews', async () => {
        const count = await fetchPendingCount()

        expect(count).toBe(2)
        expect(typeof count).toBe('number')
    })

    it('approveTransaction sends POST with rationale and returns approved item', async () => {
        const result = await approveTransaction(
            'review-001',
            'Verified against bank statement'
        )

        expect(result.matchStatus).toBe('APPROVED')
        expect(result.approvedBy).toBe('analyst-user')
        expect(result.reviewRationale).toBe('Verified against bank statement')
        expect(result.approvedAt).toBeTruthy()
        // Original fields preserved
        expect(result.transactionRef).toBe('INV-2026-0050')
        expect(result.amount).toBe('1234.56')
    })

    it('rejectTransaction sends POST with rationale and returns rejected item', async () => {
        const result = await rejectTransaction(
            'review-002',
            'Amounts do not match within tolerance'
        )

        expect(result.matchStatus).toBe('REJECTED')
        expect(result.reviewRationale).toBe(
            'Amounts do not match within tolerance'
        )
        // Original fields preserved
        expect(result.transactionRef).toBe('INV-2026-0051')
        expect(result.currency).toBe('EUR')
    })

    it('bulkApprove returns approved and eligible counts', async () => {
        const result = await bulkApprove(85, 'Batch approved: confidence ≥ 85%')

        expect(result.approvedCount).toBe(1)
        expect(result.eligibleCount).toBe(2)
    })
})
