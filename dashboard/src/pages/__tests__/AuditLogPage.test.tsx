/**
 * AuditLogPage Tests — Tier 3 #16
 *
 * Verifies:
 * - Page heading and compliance description rendered for authorized users
 * - Filter controls (action dropdown, date range) present
 * - Access denied shown for unauthorized users (no admin/auditor role)
 * - Audit log data rendered from MSW
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { AuditLogPage } from '../AuditLogPage'

// ── Mock useAuth to control roles per test ────────────────────────
const mockUseAuth = vi.fn()
vi.mock('@/hooks/useAuth', () => ({
    useAuth: () => mockUseAuth(),
}))

function renderPage() {
    const queryClient = new QueryClient({
        defaultOptions: {
            queries: { retry: false },
        },
    })
    return render(
        <QueryClientProvider client={queryClient}>
            <AuditLogPage />
        </QueryClientProvider>
    )
}

describe('AuditLogPage', () => {
    beforeEach(() => {
        // Default: admin with full access
        mockUseAuth.mockReturnValue({
            roles: ['finops-admin', 'finops-auditor'],
            hasRole: (r: string) => ['finops-admin', 'finops-auditor'].includes(r),
            isAdmin: true,
            isAnalyst: false,
            isAuditor: true,
            isLoading: false,
            displayName: 'admin-user',
            accessToken: 'mock-token',
        })
    })

    it('renders page heading and compliance description for authorized users', async () => {
        renderPage()

        await waitFor(() => {
            expect(screen.getByText('Audit Log')).toBeInTheDocument()
        })
        expect(
            screen.getByText('Immutable event stream for compliance and governance')
        ).toBeInTheDocument()
    })

    it('renders filter controls (action dropdown and date inputs)', async () => {
        renderPage()

        await waitFor(() => {
            expect(screen.getByText('All Actions')).toBeInTheDocument()
        })

        // Action filter options
        expect(screen.getByText('Create')).toBeInTheDocument()
        expect(screen.getByText('Delete')).toBeInTheDocument()
        expect(screen.getByText('Match')).toBeInTheDocument()

        // Date range labels
        expect(screen.getByText('From:')).toBeInTheDocument()
        expect(screen.getByText('To:')).toBeInTheDocument()
    })

    it('shows "Access Denied" when user lacks admin/auditor role', () => {
        mockUseAuth.mockReturnValue({
            roles: ['finops-analyst'],
            hasRole: (r: string) => r === 'finops-analyst',
            isAdmin: false,
            isAnalyst: true,
            isAuditor: false,
            isLoading: false,
            displayName: 'analyst-user',
            accessToken: 'mock-token',
        })

        renderPage()

        expect(screen.getByText('Access Denied')).toBeInTheDocument()
        expect(
            screen.getByText(/Admin/)
        ).toBeInTheDocument()
    })

    it('displays audit log entries from MSW data', async () => {
        renderPage()

        // Wait for data to load from MSW
        await waitFor(() => {
            expect(screen.getByText('2 events')).toBeInTheDocument()
        })
    })
})
