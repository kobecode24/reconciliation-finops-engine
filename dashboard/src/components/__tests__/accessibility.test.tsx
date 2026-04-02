/**
 * Accessibility Tests — Section 8.3 (WCAG 2.1 Level AA Compliance)
 *
 * Uses vitest-axe (axe-core engine) to automated-check all critical UI
 * components against WCAG 2.1 Level AA rules. Each test renders a component
 * and asserts `toHaveNoViolations()`.
 *
 * Coverage:
 *  - ReconciliationTable: data table, search, filters
 *  - MatchConfidenceBadge: status indicator with color-coded badges
 *
 * @see https://github.com/chaance/vitest-axe
 * @see https://www.w3.org/WAI/WCAG21/quickref/
 */

// Type augmentation for vitest-axe matchers
import type { AxeMatchers } from 'vitest-axe'
declare module 'vitest' {
    interface Assertion<T> extends AxeMatchers {}
    interface AsymmetricMatchersContaining extends AxeMatchers {}
}
import { describe, it, expect } from 'vitest'
import { render } from '@testing-library/react'
import { axe } from 'vitest-axe'
import * as matchers from 'vitest-axe/matchers'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ReactNode } from 'react'

// Components under test
import { ReconciliationTable } from '../reconciliation/ReconciliationTable'
import { MatchConfidenceBadge } from '../reconciliation/MatchConfidenceBadge'
import type { Transaction } from '@/types/transaction'

// Extend vitest expect with axe matchers
expect.extend(matchers)

// ── Test Helpers ─────────────────────────────────────────────

function createQueryClient() {
    return new QueryClient({
        defaultOptions: { queries: { retry: false } },
    })
}

function withQueryClient(ui: ReactNode) {
    return (
        <QueryClientProvider client={createQueryClient()}>
            {ui}
        </QueryClientProvider>
    )
}

const mockTransaction: Transaction = {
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
}

const mockDiscrepancy: Transaction = {
    ...mockTransaction,
    id: 'tx-002',
    transactionRef: 'INV-2026-0002',
    amount: '250.75',
    matchStatus: 'DISCREPANCY',
    matchedWithId: null,
    matchConfidence: null,
}

// ── Tests ────────────────────────────────────────────────────

describe('Accessibility — WCAG 2.1 AA', () => {
    describe('ReconciliationTable', () => {
        it('has no a11y violations with data', async () => {
            const { container } = render(
                <ReconciliationTable data={[mockTransaction, mockDiscrepancy]} />
            )
            const results = await axe(container)
            expect(results).toHaveNoViolations()
        })

        it('has no a11y violations in empty state', async () => {
            const { container } = render(
                <ReconciliationTable data={[]} />
            )
            const results = await axe(container)
            expect(results).toHaveNoViolations()
        })
    })

    describe('MatchConfidenceBadge', () => {
        it('MATCHED badge has no a11y violations', async () => {
            const { container } = render(
                <MatchConfidenceBadge status="MATCHED" confidence="99.5" />
            )
            const results = await axe(container)
            expect(results).toHaveNoViolations()
        })

        it('DISCREPANCY badge has no a11y violations', async () => {
            const { container } = render(
                <MatchConfidenceBadge status="DISCREPANCY" />
            )
            const results = await axe(container)
            expect(results).toHaveNoViolations()
        })

        it('UNMATCHED badge has no a11y violations', async () => {
            const { container } = render(
                <MatchConfidenceBadge status="UNMATCHED" />
            )
            const results = await axe(container)
            expect(results).toHaveNoViolations()
        })
    })
})
