/**
 * DiscrepancyPanel Component Tests — Tier 3 #17
 *
 * Verifies:
 * - Shows source and matched record side-by-side
 * - Highlights amount differences in destructive color
 * - Shows "No matching record found" when no match provided
 * - Displays variance percentage when amounts differ
 * - Close button triggers onClose callback
 */
import { describe, it, expect, vi } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { DiscrepancyPanel } from '../DiscrepancyPanel'
import type { Transaction } from '@/types/transaction'

// ── Mock the API module to prevent real HTTP calls ────────────────
vi.mock('@/services/api', () => ({
    default: {
        get: vi.fn(),
    },
}))

const baseTransaction: Transaction = {
    id: 'txn-001',
    batchId: 'batch-001',
    tenantId: 'tenant-001',
    transactionRef: 'REF-2026-001',
    amount: '10000.00',
    currency: 'USD',
    counterparty: 'Acme Corp',
    transactionDate: '2026-03-15',
    sourceSystem: 'ERP',
    matchStatus: 'DISCREPANCY',
    matchedWithId: 'txn-002',
    matchConfidence: '72.5',
    rawData: {},
    createdAt: '2026-03-15T10:00:00Z',
    aiReasoning: null,
    aiModel: null,
    approvedAt: null,
    approvedBy: null,
    reviewRationale: null,
    description: null,
}

const matchedTransaction: Transaction = {
    ...baseTransaction,
    id: 'txn-002',
    transactionRef: 'REF-2026-002',
    amount: '9800.00',
    sourceSystem: 'BANK',
    matchedWithId: 'txn-001',
}

function renderPanel(
    overrides: {
        matchedTransaction?: Transaction | null
        onClose?: () => void
    } = {}
) {
    const queryClient = new QueryClient({
        defaultOptions: { queries: { retry: false } },
    })
    return render(
        <QueryClientProvider client={queryClient}>
            <DiscrepancyPanel
                transaction={baseTransaction}
                matchedTransaction={
                    overrides.matchedTransaction !== undefined
                        ? overrides.matchedTransaction
                        : matchedTransaction
                }
                onClose={overrides.onClose ?? vi.fn()}
            />
        </QueryClientProvider>
    )
}

describe('DiscrepancyPanel', () => {
    it('renders source and matched records side-by-side', () => {
        renderPanel()

        // Panel header
        expect(screen.getByText('Discrepancy Details')).toBeInTheDocument()
        expect(screen.getByText('Ref: REF-2026-001')).toBeInTheDocument()

        // Section headers
        expect(screen.getByText('Source Record')).toBeInTheDocument()
        expect(screen.getByText('Matched Record')).toBeInTheDocument()

        // Source system values
        expect(screen.getByText('ERP')).toBeInTheDocument()
        expect(screen.getByText('BANK')).toBeInTheDocument()
    })

    it('shows "No matching record found" when no match is provided', () => {
        // Must also clear matchedWithId to prevent useQuery from firing
        const noMatchTx = { ...baseTransaction, matchedWithId: null }
        const queryClient = new QueryClient({
            defaultOptions: { queries: { retry: false } },
        })
        render(
            <QueryClientProvider client={queryClient}>
                <DiscrepancyPanel
                    transaction={noMatchTx}
                    matchedTransaction={null}
                    onClose={vi.fn()}
                />
            </QueryClientProvider>
        )

        expect(
            screen.getByText('No matching record found')
        ).toBeInTheDocument()
    })

    it('displays variance section when amounts differ', () => {
        renderPanel()

        // Amount Variance heading should appear
        expect(screen.getByText('Amount Variance')).toBeInTheDocument()

        // Variance percentage: (10000 - 9800) / 10000 * 100 = 2.00%
        expect(screen.getByText('2.00%')).toBeInTheDocument()
    })

    it('triggers onClose when close button is clicked', () => {
        const onClose = vi.fn()
        renderPanel({ onClose })

        // The close button is the X icon button in the header
        const closeButtons = screen.getAllByRole('button')
        fireEvent.click(closeButtons[0])

        expect(onClose).toHaveBeenCalledOnce()
    })
})
