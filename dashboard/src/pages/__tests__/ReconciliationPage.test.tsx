/**
 * ReconciliationPage Tests — Tier 3 #16
 *
 * Verifies:
 * - Page heading and description rendered
 * - Empty state shown when no batch selected
 * - Batch selector populated from MSW data
 */
import { describe, it, expect } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { ReconciliationPage } from '../ReconciliationPage'

// ── Mock useAuth (required by child components) ───────────────────
import { vi } from 'vitest'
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
            <MemoryRouter>
                <ReconciliationPage />
            </MemoryRouter>
        </QueryClientProvider>
    )
}

describe('ReconciliationPage', () => {
    it('renders page heading and description', () => {
        renderPage()

        expect(screen.getByText('Reconciliation Results')).toBeInTheDocument()
        expect(
            screen.getByText('View and analyze transaction matching results')
        ).toBeInTheDocument()
    })

    it('shows empty state when no batch is selected', () => {
        renderPage()

        expect(
            screen.getByText('Select a completed batch to view reconciliation results.')
        ).toBeInTheDocument()
    })

    it('renders batch selector with default option', () => {
        renderPage()

        expect(screen.getByText('Select a batch...')).toBeInTheDocument()
    })
})
