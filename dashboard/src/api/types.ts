/** Answers of the backend. Amounts are strings, because a JavaScript number would round them. */

export interface Page<T> {
    content: T[]
    page: { size: number; number: number; totalElements: number; totalPages: number }
}

export type Side = 'BANK' | 'ERP'

export interface Account {
    id: string
    name: string
    number: string | null
    currency: string
}

export interface User {
    id: string
    name: string
}

export type BatchStatus = 'PENDING' | 'PROCESSING' | 'NEEDS_REVIEW' | 'IMPORTED' | 'FAILED'

export interface Batch {
    id: string
    fileName: string
    fileType: string
    fileSizeBytes: number | null
    accountId: string | null
    side: Side | null
    status: BatchStatus
    totalRecords: number | null
    openingBalance: string | null
    closingBalance: string | null
    uploadedBy: string
    synthetic: boolean
    errorMessage: string | null
    createdAt: string
    completedAt: string | null
}

/** What was read from a PDF. `doubt` says why a person has to look at a row. */
export interface StatementDraft {
    openingBalance: string | null
    closingBalance: string | null
    rows: { page: number; date: string | null; text: string; amount: string | null; doubt: string | null }[]
    pages: number
    scanned: boolean
    doubts: string[]
}

export interface Stats {
    totalBatches: number
    importedBatches: number
    processingBatches: number
    failedBatches: number
    transactions: number
    matched: number
    discrepancies: number
    matchRate: string | null
    openItems: number
    overdueItems: number
    pendingReviews: number
}

export type MatchStatus = 'UNMATCHED' | 'PROPOSED' | 'MATCHED' | 'DISCREPANCY'

export interface Transaction {
    id: string
    logicalTransactionId: string
    batchId: string
    rowNumber: number
    side: Side
    reference: string | null
    amount: string
    currency: string
    date: string
    counterparty: string | null
    description: string | null
    matchStatus: MatchStatus
    correctedBy: string | null
    correctionReason: string | null
    systemFrom: string
    /** null for the current version */
    systemTo: string | null
}

export type RunStatus = 'MATCHING' | 'AWAITING_REVIEW' | 'COMPLETED' | 'FAILED'

export interface Run {
    id: string
    name: string
    accountId: string | null
    accountName: string | null
    periodFrom: string | null
    periodTo: string | null
    ruleVersion: number
    status: RunStatus
    errorMessage: string | null
    createdBy: string
    createdAt: string
    completedAt: string | null
    signedOffBy: string | null
    signedOffAt: string | null
    signOffNote: string | null
    matched: number
    discrepancies: number
    pending: number
    open: number
}

export interface RunDetail extends Run {
    statements: Pick<Batch, 'id' | 'fileName' | 'side' | 'totalRecords' | 'openingBalance' | 'closingBalance'>[]
}

export type GroupStatus = 'PROPOSED' | 'CONFIRMED' | 'REJECTED' | 'UNMATCH_PROPOSED' | 'UNMATCHED'

export interface MatchMember {
    id: string
    side: Side
    reference: string | null
    amount: string
    currency: string
    date: string
    counterparty: string | null
    description: string | null
    fileName: string
    rowNumber: number
    uploadedBy: string
}

export interface Match {
    id: string
    runId: string
    runName: string
    /** The run is signed off */
    locked: boolean
    rule: 'REFERENCE' | 'EXACT' | 'TOLERANCE' | 'AGGREGATE' | 'FX' | 'AI' | 'MANUAL'
    status: GroupStatus
    residual: string
    currency: string
    discrepancy: boolean
    confidence: number
    reason: string | null
    model: string | null
    proposedBy: string | null
    decidedBy: string | null
    decidedAt: string | null
    decisionNote: string | null
    members: MatchMember[]
}

export const BREAK_REASONS = {
    NO_CANDIDATE: 'No candidate',
    DATE_OUT_OF_WINDOW: 'Dates too far apart',
    AMOUNT_OUT_OF_TOLERANCE: 'Amount differs too much',
    COUNTERPARTY_MISMATCH: 'Other counterparty',
    AMBIGUOUS: 'Several candidates',
    TOO_MANY_CANDIDATES: 'Too many combinations',
    FX_RATE_MISSING: 'No exchange rate',
    REJECTED: 'Match was rejected',
    UNMATCHED: 'Match was taken apart',
} as const

export type BreakReason = keyof typeof BREAK_REASONS

export interface Break {
    id: string
    runId: string
    runName: string
    locked: boolean
    transactionId: string
    logicalTransactionId: string
    rowNumber: number
    side: Side
    reference: string | null
    amount: string
    currency: string
    date: string
    counterparty: string | null
    description: string | null
    matchStatus: MatchStatus
    reason: BreakReason
    status: 'OPEN' | 'MATCHED' | 'CLOSED'
    assignee: string | null
    dueDate: string
    closedBy: string | null
    closedAt: string | null
    closeNote: string | null
    ageDays: number
    comments: number
}

export interface Comment {
    author: string
    text: string
    createdAt: string
}

export interface RuleSet {
    amountTolerancePercent: string
    amountToleranceAbsolute: string
    dateWindowDays: number
    referenceWindowDays: number
    nameSimilarity: number
    maxGroupSize: number
    groupWindowDays: number
    fxTolerancePercent: string
}

export interface RuleVersion {
    version: number
    rules: RuleSet
    comment: string
    createdBy: string
    createdAt: string | null
}

export interface PreviewSummary {
    matched: number
    discrepancies: number
    open: number
    largestResidual: string
}

export interface Preview {
    items: number
    before: PreviewSummary
    after: PreviewSummary
}

export interface AuditEntry {
    id: string
    eventType: string
    entityType: string
    entityId: string
    action: string
    actor: string
    previousState: Record<string, unknown> | null
    newState: Record<string, unknown> | null
    ipAddress: string | null
    createdAt: string
}

export interface AuditVerification {
    intact: boolean
    entries: number
    brokenAt: number | null
    digest: 'MATCH' | 'MISMATCH' | 'NONE'
    digestDate: string | null
}

export interface DemoJob {
    jobId: string
    accountName: string
}

/** Sent over the WebSocket, mirrors NotificationMessage in the notification service */
export interface NotificationMessage {
    id: string
    type: string
    title: string
    message: string
    severity: 'success' | 'warning' | 'error'
    path: string
    timestamp: string
}
