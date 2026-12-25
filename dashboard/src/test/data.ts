import type { Break, Match, RunDetail, Timeline } from '@/api/types'

export const run: RunDetail = {
    id: 'r1', name: 'Main March', accountId: 'a1', accountName: 'Main', periodFrom: '2026-03-01', periodTo: '2026-03-31',
    ruleVersion: 2, status: 'COMPLETED', errorMessage: null, createdBy: 'u1', createdAt: '2026-04-01T08:00:00Z',
    completedAt: '2026-04-01T08:01:00Z', signedOffBy: null, signedOffAt: null, signOffNote: null,
    matched: 10, discrepancies: 1, pending: 0, open: 2,
    statements: [{ id: 'b1', fileName: 'bank.sta', side: 'BANK', totalRecords: 6, openingBalance: '1.0000', closingBalance: '2.0000' }],
}

export const openItem = (id: string, side: 'BANK' | 'ERP', counterparty: string): Break => ({
    id, runId: 'r1', runName: 'Main March', locked: false, transactionId: `t-${id}`, logicalTransactionId: `l-${id}`, rowNumber: 1, side,
    reference: null, amount: '100.0000', currency: 'EUR', date: '2026-03-05', counterparty, description: null,
    matchStatus: 'UNMATCHED', reason: 'NO_CANDIDATE', status: 'OPEN', assignee: null, dueDate: '2020-01-01',
    closedBy: null, closedAt: null, closeNote: null, ageDays: 12, comments: 0,
})

export const proposal: Match = {
    id: 'm1', runId: 'r1', runName: 'Main March', locked: false, rule: 'AI', status: 'PROPOSED', residual: '-15.0000', currency: 'EUR',
    discrepancy: true, confidence: 85, reason: 'Wire fee', model: 'gemma4', proposedBy: null, decidedBy: null, decidedAt: null, decisionNote: null,
    members: [
        { id: 't1', side: 'BANK', reference: 'X1', amount: '985.0000', currency: 'EUR', date: '2026-03-01', counterparty: 'GLOBALPAY', description: null, fileName: 'b', rowNumber: 2, uploadedBy: 'u1' },
        { id: 't2', side: 'ERP', reference: 'X2', amount: '1000.0000', currency: 'EUR', date: '2026-03-01', counterparty: 'GlobalPay Ltd', description: null, fileName: 'l', rowNumber: 2, uploadedBy: 'u1' },
    ],
}

export const timeline: Timeline = {
    runId: 'r1', state: 'MEASURED', measuredAt: '2026-04-01T08:05:00Z', filesLeftOut: 0,
    steps: [
        { kind: 'IMPORT', fileId: 'b1', waitingSince: '2026-04-01T08:00:00Z', startedAt: '2026-04-01T08:00:05Z', finishedAt: '2026-04-01T08:00:17Z', attempts: 3, progress: 'DONE' },
        { kind: 'AI', fileId: null, waitingSince: '2026-04-01T08:00:20Z', startedAt: '2026-04-01T08:00:20Z', finishedAt: '2026-04-01T08:01:20Z', attempts: 1, progress: 'DONE' },
    ],
    ai: {
        questions: { value: 4, measuredAt: '2026-04-01T08:05:00Z', state: 'MEASURED' }, suggestions: { value: 2, measuredAt: '2026-04-01T08:05:00Z', state: 'MEASURED' },
        accepted: { value: 1, measuredAt: '2026-04-01T08:05:00Z', state: 'MEASURED' },
    },
}
