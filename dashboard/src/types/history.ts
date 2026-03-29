/**
 * Bitemporal Historical Transaction type.
 * Maps to HistoricalTransaction.java entity.
 *
 * Bitemporal columns:
 * - validFrom / validTo   → when the business data was/is effective
 * - systemFrom / systemTo → when the system recorded this version
 */
export interface HistoricalTransaction {
    rowId: string
    logicalTransactionId: string
    sourceType: string
    transactionRef: string
    amount: string       // BigDecimal serialized as string — IEEE 754 safe
    currency: string
    transactionDate: string
    counterparty: string
    description: string | null
    matchStatus: string
    matchConfidence: string | null

    // Bitemporal
    validFrom: string    // ISO-8601 Instant
    validTo: string | null
    systemFrom: string   // ISO-8601 Instant
    systemTo: string | null

    // Audit
    aiReasoning: string | null
    aiModel: string | null
    approvedAt: string | null
    approvedBy: string | null
    reviewRationale: string | null
    uploadedBy: string | null
    createdAt: string

    rawData: Record<string, unknown>
}
