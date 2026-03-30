/**
 * TransactionHistoryPage Tests — Tier 3 #16 (Bitemporal Time-Travel)
 *
 * Verifies:
 * - Page heading and bitemporal description
 * - Search bar and Look Up button present
 * - Empty state shown before search
 * - Search form triggers history query
 * - Revision timeline table renders after data loads
 */
import { describe, it, expect, vi } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { TransactionHistoryPage } from '../TransactionHistoryPage'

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

function renderPage() {
    const queryClient = new QueryClient({
        defaultOptions: {
            queries: { retry: false },
        },
    })
    return render(
        <QueryClientProvider client={queryClient}>
            <TransactionHistoryPage />
        </QueryClientProvider>
    )
}

describe('TransactionHistoryPage', () => {
    it('renders page heading and bitemporal description', () => {
        renderPage()

        expect(screen.getByText('Transaction History')).toBeInTheDocument()
        expect(
            screen.getByText('Bitemporal time-travel queries — view all revisions and corrections')
        ).toBeInTheDocument()
    })

    it('renders search input and Look Up button', () => {
        renderPage()

        expect(
            screen.getByPlaceholderText('Enter logical transaction ID (UUID)...')
        ).toBeInTheDocument()
        expect(screen.getByText('Look Up')).toBeInTheDocument()
    })

    it('shows empty state before any search', () => {
        renderPage()

        expect(
            screen.getByText('Enter a logical transaction ID to view its full bitemporal history.')
        ).toBeInTheDocument()
        expect(
            screen.getByText('Time-travel across system time and valid time dimensions')
        ).toBeInTheDocument()
    })

    it('loads revision data after submitting search form', async () => {
        renderPage()

        // Enter a transaction ID and submit
        const input = screen.getByPlaceholderText('Enter logical transaction ID (UUID)...')
        fireEvent.change(input, { target: { value: 'ltx-001' } })
        fireEvent.click(screen.getByText('Look Up'))

        // Wait for MSW data to load — revision timeline becomes visible
        await waitFor(() => {
            expect(screen.getByText('Revision Timeline')).toBeInTheDocument()
        })

        // Summary cards should display revision count
        expect(screen.getByText('Revisions')).toBeInTheDocument()
        expect(screen.getByText('2')).toBeInTheDocument()

        // Time-travel section
        expect(screen.getByText(/Time-Travel Query/)).toBeInTheDocument()
    })

    it('renders revision table columns after search', async () => {
        renderPage()

        const input = screen.getByPlaceholderText('Enter logical transaction ID (UUID)...')
        fireEvent.change(input, { target: { value: 'ltx-001' } })
        fireEvent.click(screen.getByText('Look Up'))

        await waitFor(() => {
            expect(screen.getByText('System Time')).toBeInTheDocument()
        })

        expect(screen.getByText('Valid From')).toBeInTheDocument()
        expect(screen.getByText('Valid To')).toBeInTheDocument()
        expect(screen.getByText('Amount')).toBeInTheDocument()
    })
})
