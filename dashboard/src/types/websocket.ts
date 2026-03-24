export interface WebSocketMessage {
    type: WebSocketEventType
    batchId: string
    status: string
    payload: Record<string, unknown>
    timestamp: string
}

export type WebSocketEventType =
    | 'BATCH_STATUS_UPDATE'
    | 'RECONCILIATION_PROGRESS'
    | 'DISCREPANCY_DETECTED'
    | 'BATCH_COMPLETED'
    | 'BATCH_FAILED'
