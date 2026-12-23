/**
 * Batch Service Tests — Core Business Logic
 *
 * Verifies:
 * - requestPresignedUrl returns upload ticket (batchId, presignedUrl, objectKey)
 * - confirmUpload sends POST and resolves without error
 * - fetchBatches returns paginated batch list
 * - fetchBatch returns a single batch by ID
 * - fetchBatchStats returns dashboard KPI statistics
 * - fetchTransactions returns paginated transactions for a batch
 */
import { describe, it, expect } from 'vitest'
import {
    requestPresignedUrl,
    confirmUpload,
    fetchBatches,
    fetchBatch,
    fetchBatchStats,
    fetchTransactions,
} from '../batchService'

describe('batchService', () => {
    it('requestPresignedUrl returns upload ticket with presigned URL', async () => {
        const result = await requestPresignedUrl({
            fileName: 'invoices-2026.csv',
            fileSize: 5_242_880,
            contentType: 'text/csv',
            sha256Checksum: 'abc123def456',
        })

        expect(result.batchId).toBe('test-batch-123')
        expect(result.presignedUrl).toContain('mock-minio.local')
        expect(result.presignedUrl).toContain('signature=')
        expect(result.expiresIn).toBe(3600)
    })

    it('confirmUpload resolves without error on 204 response', async () => {
        // Should not throw — 204 No Content is success
        await expect(confirmUpload('test-batch-123')).resolves.toBeUndefined()
    })

    it('fetchBatches returns paginated batch list', async () => {
        const result = await fetchBatches({ page: 0, size: 20 })

        expect(result.content).toHaveLength(3)
        expect(result.page.totalElements).toBe(3)
        expect(result.content[0].id).toBe('batch-001')
        expect(result.content[0].status).toBe('COMPLETED')
    })

    it('fetchBatch returns a single batch by ID', async () => {
        const batch = await fetchBatch('batch-001')

        expect(batch.id).toBe('batch-001')
        expect(batch.fileName).toBe('invoices-2026-Q1.csv')
        expect(batch.totalRecords).toBe(10_000)
        expect(batch.matchedRecords).toBe(9_850)
        expect(batch.discrepancies).toBe(150)
    })

    it('fetchBatchStats returns dashboard KPI statistics', async () => {
        const stats = await fetchBatchStats()

        expect(stats.totalBatches).toBe(42)
        expect(stats.completedBatches).toBe(38)
        expect(stats.processingBatches).toBe(2)
        expect(stats.totalReconciled).toBe(150_000)
        // matchRate is a STRING (IEEE 754 safe)
        expect(typeof stats.matchRate).toBe('string')
        expect(stats.matchRate).toBe('98.50')
    })

    it('fetchTransactions returns paginated transactions for a batch', async () => {
        const result = await fetchTransactions('batch-001')

        expect(result.content).toHaveLength(3)
        expect(result.page.totalElements).toBe(3)
        // Verify monetary values are strings (not numbers)
        expect(typeof result.content[0].amount).toBe('string')
        expect(result.content[0].amount).toBe('100.10')
        expect(result.content[0].currency).toBe('USD')
    })
})
