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

export const mockBatches: Batch[] = [
    {
        id: 'batch-001',
        tenantId: 'tenant-1',
        status: 'COMPLETED',
        fileName: 'invoices-2026-Q1.csv',
        fileSize: 5_242_880,
        totalRecords: 10_000,
        matchedCount: 9_850,
        discrepancyCount: 150,
        createdBy: 'john.doe',
        createdAt: '2026-03-01T10:00:00Z',
        completedAt: '2026-03-01T10:05:00Z',
    },
    {
        id: 'batch-002',
        tenantId: 'tenant-1',
        status: 'PROCESSING',
        fileName: 'payments-march.csv',
        fileSize: 2_097_152,
        totalRecords: 5_000,
        matchedCount: 0,
        discrepancyCount: 0,
        createdBy: 'jane.smith',
        createdAt: '2026-03-05T08:00:00Z',
        completedAt: null,
    },
    {
        id: 'batch-003',
        tenantId: 'tenant-1',
        status: 'PENDING',
        fileName: 'refunds-march.csv',
        fileSize: 1_048_576,
        totalRecords: 2_000,
        matchedCount: 0,
        discrepancyCount: 0,
        createdBy: 'admin',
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
        tenantId: 'tenant-1',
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
    },
    {
        id: 'tx-002',
        batchId: 'batch-001',
        tenantId: 'tenant-1',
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
    },
    {
        id: 'tx-003',
        batchId: 'batch-001',
        tenantId: 'tenant-1',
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
    },
]
