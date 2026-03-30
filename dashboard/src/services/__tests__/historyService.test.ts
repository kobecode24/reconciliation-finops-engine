/**
 * History Service Tests — Bitemporal Time-Travel Queries
 *
 * Verifies:
 * - fetchTransactionHistory returns all revisions for a logical TX
 * - fetchTransactionAsOf returns the version active at a point-in-time
 * - Bitemporal fields (validFrom/To, systemFrom/To) are present
 */
import { describe, it, expect } from 'vitest'
import {
    fetchTransactionHistory,
    fetchTransactionAsOf,
} from '../historyService'

describe('historyService', () => {
    it('fetchTransactionHistory returns all revisions for a logical transaction', async () => {
        const history = await fetchTransactionHistory('ltx-001')

        expect(history).toHaveLength(2)
        // Both revisions share the same logical ID
        expect(history[0].logicalTransactionId).toBe('ltx-001')
        expect(history[1].logicalTransactionId).toBe('ltx-001')
        // Different amounts (correction)
        expect(history[0].amount).toBe('100.10')
        expect(history[1].amount).toBe('100.00')
        // Monetary values must be strings
        expect(typeof history[0].amount).toBe('string')
    })

    it('fetchTransactionAsOf returns the version active at a specific time', async () => {
        const versions = await fetchTransactionAsOf(
            'ltx-001',
            '2026-03-02T00:00:00Z'
        )

        expect(versions).toHaveLength(1)
        expect(versions[0].rowId).toBe('hist-001')
        // Bitemporal fields present
        expect(versions[0].validFrom).toBeTruthy()
        expect(versions[0].systemFrom).toBeTruthy()
    })

    it('history entries contain complete bitemporal metadata', async () => {
        const history = await fetchTransactionHistory('ltx-001')

        const corrected = history[1]
        // validTo set (superseded by correction)
        expect(corrected.validTo).toBe('2026-03-05T14:00:00Z')
        // systemFrom reflects when correction was recorded
        expect(corrected.systemFrom).toBe('2026-03-05T14:00:00Z')
        // Audit trail
        expect(corrected.approvedBy).toBe('admin')
        expect(corrected.reviewRationale).toBe(
            'Amount corrected per vendor invoice'
        )
    })
})
