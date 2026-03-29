import api from './api'
import type { HistoricalTransaction } from '@/types/history'

/**
 * History Service — Bitemporal time-travel queries.
 *
 * Endpoints:
 *   GET /api/v1/history/{logicalTxId}        → full revision history
 *   GET /api/v1/history/{logicalTxId}/as-of   → version at a point in time
 */

/**
 * Fetch the full revision history of a logical transaction.
 * Returns all versions ordered by systemFrom DESC (newest first).
 */
export async function fetchTransactionHistory(
    logicalTxId: string
): Promise<HistoricalTransaction[]> {
    const { data } = await api.get<HistoricalTransaction[]>(
        `/history/${logicalTxId}`
    )
    return data
}

/**
 * Time-travel query — get the version(s) that were current at a specific point in time.
 *
 * @param logicalTxId - The logical transaction UUID
 * @param asOf - ISO-8601 timestamp (e.g., "2025-03-15T10:30:00Z")
 */
export async function fetchTransactionAsOf(
    logicalTxId: string,
    asOf: string
): Promise<HistoricalTransaction[]> {
    const { data } = await api.get<HistoricalTransaction[]>(
        `/history/${logicalTxId}/as-of`,
        { params: { asOf } }
    )
    return data
}
