/**
 * Mock Data Factories
 *
 * CRITICAL: ALL monetary values MUST be strings (not numbers).
 * The backend serializes BigDecimal with @JsonFormat(shape = STRING).
 * If these were JSON numbers, JSON.parse() would corrupt precision
 * BEFORE big.js could process them.
 */
import type { Batch, BatchStats } from '@/types/batch'
import type { Transaction } from '@/types/transaction'
import type { ReviewItem } from '@/services/reviewService'
import type { HistoricalTransaction } from '@/types/history'

export const mockBatches: Batch[] = [
    {
        id: 'batch-001',
        status: 'COMPLETED',
        fileName: 'invoices-2026-Q1.csv',
        fileSizeBytes: 5_242_880,
        totalRecords: 10_000,
        matchedRecords: 9_850,
        unmatchedRecords: 0,
        discrepancies: 150,
        uploadedBy: 'john.doe',
        createdAt: '2026-03-01T10:00:00Z',
        completedAt: '2026-03-01T10:05:00Z',
    },
    {
        id: 'batch-002',
        status: 'PROCESSING',
        fileName: 'payments-march.csv',
        fileSizeBytes: 2_097_152,
        totalRecords: 5_000,
        matchedRecords: 0,
        unmatchedRecords: 0,
        discrepancies: 0,
        uploadedBy: 'jane.smith',
        createdAt: '2026-03-05T08:00:00Z',
        completedAt: null,
    },
    {
        id: 'batch-003',
        status: 'PENDING',
        fileName: 'refunds-march.csv',
        fileSizeBytes: 1_048_576,
        totalRecords: 2_000,
        matchedRecords: 0,
        unmatchedRecords: 0,
        discrepancies: 0,
        uploadedBy: 'admin',
        createdAt: '2026-03-05T12:00:00Z',
        completedAt: null,
    },
]

export const mockBatchStats: BatchStats = {
    totalBatches: 42,
    completedBatches: 38,
    processingBatches: 2,
    totalReconciled: 150_000,
    matchRate: '98.50', // STRING — IEEE 754 safe
    discrepancyCount: 2_250,
}

// IEEE 754 trap values — designed to trigger native JS floating-point errors
// If any component uses `+` instead of Big().plus(), the test WILL catch it.
export const mockTransactions: Transaction[] = [
    {
        id: 'tx-001',
        batchId: 'batch-001',
        transactionRef: 'INV-2026-0001',
        amount: '100.10', // STRING — NOT 100.10 number!
        currency: 'USD',
        counterparty: 'Acme Corp',
        transactionDate: '2026-03-01',
        sourceSystem: 'SAP',
        matchStatus: 'MATCHED',
        matchedWithId: 'tx-ext-001',
        matchConfidence: '99.50', // STRING — IEEE 754 safe
        rawData: { invoiceNumber: 'INV-2026-0001', amount: '100.10' },
        createdAt: '2026-03-01T10:01:00Z',
        aiReasoning: null,
        aiModel: null,
        approvedAt: null,
        approvedBy: null,
        reviewRationale: null,
        description: null,
    },
    {
        id: 'tx-002',
        batchId: 'batch-001',
        transactionRef: 'INV-2026-0002',
        amount: '250.75', // STRING
        currency: 'USD',
        counterparty: 'Globex Inc',
        transactionDate: '2026-03-01',
        sourceSystem: 'Oracle',
        matchStatus: 'DISCREPANCY',
        matchedWithId: 'tx-ext-002',
        matchConfidence: null,
        rawData: { invoiceNumber: 'INV-2026-0002', amount: '250.75' },
        createdAt: '2026-03-01T10:02:00Z',
        aiReasoning: null,
        aiModel: null,
        approvedAt: null,
        approvedBy: null,
        reviewRationale: null,
        description: null,
    },
    {
        id: 'tx-003',
        batchId: 'batch-001',
        transactionRef: 'INV-2026-0003',
        amount: '0.10', // IEEE 754 trap: 0.1 + 0.2 ≠ 0.3 in native JS
        currency: 'USD',
        counterparty: 'Wayne Enterprises',
        transactionDate: '2026-03-01',
        sourceSystem: 'SAP',
        matchStatus: 'UNMATCHED',
        matchedWithId: null,
        matchConfidence: null,
        rawData: { invoiceNumber: 'INV-2026-0003', amount: '0.10' },
        createdAt: '2026-03-01T10:03:00Z',
        aiReasoning: null,
        aiModel: null,
        approvedAt: null,
        approvedBy: null,
        reviewRationale: null,
        description: null,
    },
]

export const mockReviewItems: ReviewItem[] = [
    {
        id: 'review-001',
        transactionRef: 'INV-2026-0050',
        amount: '1234.56',
        currency: 'USD',
        transactionDate: '2026-03-10',
        counterparty: 'Stark Industries',
        description: 'Q1 consulting invoice',
        matchStatus: 'AI_SUGGESTED',
        matchConfidence: '87.50',
        aiReasoning: 'Amount within 2% of bank deposit DEP-9981',
        aiModel: 'finops-matcher-v3',
        approvedAt: null,
        approvedBy: null,
        reviewRationale: null,
        batchId: 'batch-001',
        createdAt: '2026-03-10T14:00:00Z',
    },
    {
        id: 'review-002',
        transactionRef: 'INV-2026-0051',
        amount: '567.89',
        currency: 'EUR',
        transactionDate: '2026-03-11',
        counterparty: 'Oscorp Ltd',
        description: 'Maintenance fee',
        matchStatus: 'AI_SUGGESTED',
        matchConfidence: '72.30',
        aiReasoning: 'Partial match on reference and date',
        aiModel: 'finops-matcher-v3',
        approvedAt: null,
        approvedBy: null,
        reviewRationale: null,
        batchId: 'batch-001',
        createdAt: '2026-03-11T09:00:00Z',
    },
]

export const mockHistoricalTransactions: HistoricalTransaction[] = [
    {
        rowId: 'hist-001',
        logicalTransactionId: 'ltx-001',
        sourceType: 'INVOICE',
        transactionRef: 'INV-2026-0001',
        amount: '100.10',
        currency: 'USD',
        transactionDate: '2026-03-01',
        counterparty: 'Acme Corp',
        description: 'Original entry',
        matchStatus: 'MATCHED',
        matchConfidence: '99.50',
        validFrom: '2026-03-01T10:00:00Z',
        validTo: null,
        systemFrom: '2026-03-01T10:01:00Z',
        systemTo: null,
        aiReasoning: null,
        aiModel: null,
        approvedAt: '2026-03-01T11:00:00Z',
        approvedBy: 'john.doe',
        reviewRationale: 'Verified against bank statement',
        uploadedBy: 'jane.smith',
        createdAt: '2026-03-01T10:01:00Z',
        rawData: { invoiceNumber: 'INV-2026-0001', amount: '100.10' },
    },
    {
        rowId: 'hist-002',
        logicalTransactionId: 'ltx-001',
        sourceType: 'INVOICE',
        transactionRef: 'INV-2026-0001',
        amount: '100.00',
        currency: 'USD',
        transactionDate: '2026-03-01',
        counterparty: 'Acme Corp',
        description: 'Corrected amount',
        matchStatus: 'MATCHED',
        matchConfidence: '99.80',
        validFrom: '2026-03-01T10:00:00Z',
        validTo: '2026-03-05T14:00:00Z',
        systemFrom: '2026-03-05T14:00:00Z',
        systemTo: null,
        aiReasoning: null,
        aiModel: null,
        approvedAt: '2026-03-05T15:00:00Z',
        approvedBy: 'admin',
        reviewRationale: 'Amount corrected per vendor invoice',
        uploadedBy: 'jane.smith',
        createdAt: '2026-03-05T14:00:00Z',
        rawData: { invoiceNumber: 'INV-2026-0001', amount: '100.00' },
    },
]
