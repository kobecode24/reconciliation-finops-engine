/** Mirrors TransactionQueryController.TransactionResponse in reconciliation-worker */
export interface Transaction {
    id: string
    batchId: string
    transactionRef: string
    amount: string       // String — IEEE 754 safe (BigDecimal serialized)
    currency: string
    counterparty: string | null
    transactionDate: string
    sourceSystem: string
    matchStatus: MatchStatus
    matchedWithId: string | null
    matchConfidence: string | null  // String — IEEE 754 safe
    rawData: Record<string, unknown> | null
    createdAt: string
    // ── AI + HITL Fields (Phase 1) ─────────────
    aiReasoning: string | null
    aiModel: string | null
    approvedAt: string | null
    approvedBy: string | null
    reviewRationale: string | null
    description: string | null
}

export type MatchStatus =
    | 'MATCHED'
    | 'UNMATCHED'
    | 'DISCREPANCY'
    | 'MANUAL_REVIEW'
    | 'AI_SUGGESTED'
    | 'APPROVED'
    | 'REJECTED'
    | 'CANCELLED'
    | 'FAILED'
