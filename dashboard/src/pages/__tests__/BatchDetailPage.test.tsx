/**
 * BatchDetailPage Tests — Tier 3 #16
 *
 * Verifies:
 * - Batch metadata cards rendered (File, Uploaded By, Status, Total Records)
 * - Record breakdown stats (Matched, Discrepancies, Unmatched)
 * - Back to Reconciliation breadcrumb link
 * - Export CSV button present
 * - Transactions heading rendered
 */
import { describe, it, expect, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { BatchDetailPage } from '../BatchDetailPage'

// ── Mock useAuth ──────────────────────────────────────────────────
vi.mock('@/hooks/useAuth', () => ({
    useAuth: () => ({
        roles: ['finops-admin'],
        hasRole: () => true,
        isAdmin: true,
        isAnalyst: false,
        isAuditor: false,
        displayName: 'admin',
        accessToken: 'mock-token',
    }),
}))

function renderPage(batchId = 'batch-001') {
    const queryClient = new QueryClient({
        defaultOptions: {
            queries: { retry: false },
        },
    })
    return render(
        <QueryClientProvider client={queryClient}>
            <MemoryRouter initialEntries={[`/batch/${batchId}`]}>
                <Routes>
                    <Route path="/batch/:batchId" element={<BatchDetailPage />} />
                </Routes>
            </MemoryRouter>
        </QueryClientProvider>
    )
}

describe('BatchDetailPage', () => {
    it('renders batch metadata cards after loading', async () => {
        renderPage()

        // Wait for data to load from MSW
        await waitFor(() => {
            expect(screen.getByText('invoices-2026-Q1.csv')).toBeInTheDocument()
        })

        // Metric labels (some labels like "Status" also appear in the ReconTable header)
        expect(screen.getByText('File')).toBeInTheDocument()
        expect(screen.getByText('Uploaded By')).toBeInTheDocument()
        expect(screen.getAllByText('Status').length).toBeGreaterThanOrEqual(1)
        expect(screen.getByText('Total Records')).toBeInTheDocument()

        // Values
        expect(screen.getByText('john.doe')).toBeInTheDocument()
        expect(screen.getByText('COMPLETED')).toBeInTheDocument()
        expect(screen.getByText('10,000')).toBeInTheDocument()
    })

    it('renders record breakdown stats', async () => {
        renderPage()

        // "Matched" also appears as a filter option in ReconciliationTable
        await waitFor(() => {
            expect(screen.getAllByText('Matched').length).toBeGreaterThanOrEqual(1)
        })

        expect(screen.getByText('Discrepancies')).toBeInTheDocument()
        expect(screen.getAllByText('Unmatched').length).toBeGreaterThanOrEqual(1)

        // Counts: matched=9850, discrepancies=150, unmatched=10000-9850-150=0
        expect(screen.getByText('9,850')).toBeInTheDocument()
        expect(screen.getByText('150')).toBeInTheDocument()
    })

    it('renders breadcrumb link back to Reconciliation', async () => {
        renderPage()

        await waitFor(() => {
            expect(screen.getByText('Batch Detail')).toBeInTheDocument()
        })

        const backLink = screen.getByText('Back to Reconciliation')
        expect(backLink).toBeInTheDocument()
        expect(backLink.closest('a')).toHaveAttribute('href', '/reconciliation')
    })

    it('renders Export CSV button', async () => {
        renderPage()

        await waitFor(() => {
            expect(screen.getByText('Export CSV')).toBeInTheDocument()
        })

        const exportBtn = screen.getByText('Export CSV').closest('button')
        expect(exportBtn).not.toBeDisabled()
    })

    it('renders Transactions section heading', async () => {
        renderPage()

        await waitFor(() => {
            expect(screen.getByText('Transactions')).toBeInTheDocument()
        })
    })
})
