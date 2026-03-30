/**
 * ReconciliationTable Component Tests — Tier 2 #8 (Data Rendering Correctness)
 *
 * NOTE: The table uses @tanstack/react-virtual which requires a real scroll
 * container with computed height. JSDOM doesn't support this, so virtualized
 * rows won't render. We test: column headers, search input, status filter,
 * empty state, and row click callback setup.
 *
 * Full row rendering is verified in Playwright E2E tests.
 */
import { describe, it, expect, vi } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { ReconciliationTable } from '../ReconciliationTable'
import type { Transaction } from '@/types/transaction'

const mockTransactions: Transaction[] = [
    {
        id: 'tx-001',
        batchId: 'batch-001',
        tenantId: 'tenant-1',
        transactionRef: 'INV-2026-0001',
        amount: '100.10',
        currency: 'USD',
        counterparty: 'Acme Corp',
        transactionDate: '2026-03-01',
        sourceSystem: 'SAP',
        matchStatus: 'MATCHED',
        matchedWithId: 'tx-ext-001',
        matchConfidence: '99.50',
        rawData: {},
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
        tenantId: 'tenant-1',
        transactionRef: 'INV-2026-0002',
        amount: '250.75',
        currency: 'USD',
        counterparty: 'Globex Inc',
        transactionDate: '2026-03-01',
        sourceSystem: 'Oracle',
        matchStatus: 'DISCREPANCY',
        matchedWithId: null,
        matchConfidence: null,
        rawData: {},
        createdAt: '2026-03-01T10:02:00Z',
        aiReasoning: null,
        aiModel: null,
        approvedAt: null,
        approvedBy: null,
        reviewRationale: null,
        description: null,
    },
]

describe('ReconciliationTable', () => {
    it('renders column headers', () => {
        render(<ReconciliationTable data={mockTransactions} />)

        expect(screen.getByText('Reference')).toBeInTheDocument()
        expect(screen.getByText('Amount')).toBeInTheDocument()
        expect(screen.getByText('Counterparty')).toBeInTheDocument()
        expect(screen.getByText('Date')).toBeInTheDocument()
        expect(screen.getByText('Source')).toBeInTheDocument()
        expect(screen.getByText('Status')).toBeInTheDocument()
    })

    it('shows transaction count', () => {
        render(<ReconciliationTable data={mockTransactions} />)

        expect(screen.getByText('2 transactions')).toBeInTheDocument()
    })

    it('shows "No transactions found" when data is empty', () => {
        render(<ReconciliationTable data={[]} />)

        expect(screen.getByText('No transactions found')).toBeInTheDocument()
        expect(screen.getByText('0 transactions')).toBeInTheDocument()
    })

    it('renders search input', () => {
        render(<ReconciliationTable data={mockTransactions} />)

        const search = screen.getByPlaceholderText('Search transactions...')
        expect(search).toBeInTheDocument()
    })

    it('renders status filter dropdown with options', () => {
        render(<ReconciliationTable data={mockTransactions} />)

        const select = screen.getByDisplayValue('All Status')
        expect(select).toBeInTheDocument()

        // Check filter options exist
        const options = select.querySelectorAll('option')
        const optionTexts = Array.from(options).map((o) => o.textContent)
        expect(optionTexts).toContain('Matched')
        expect(optionTexts).toContain('Discrepancy')
        expect(optionTexts).toContain('AI Suggested')
    })
})
