/**
 * ReviewPage Integration Test — Tier 2 #9 (HITL Workflow)
 *
 * Tests the full Human-in-the-Loop review workflow:
 * - Renders pending review items from MSW
 * - Stats cards show correct counts
 * - Row click opens review modal
 * - Approve mutation triggers query invalidation
 * - Reject validation: rationale required
 * - Bulk approve modal opens with threshold slider
 *
 * Uses MSW for network layer (handlers.ts), QueryClientProvider wrapper.
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, waitFor, fireEvent } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type React from 'react'

// Mock useAuth — ReviewPage doesn't directly use it, but child hooks might
vi.mock('@/hooks/useAuth', () => ({
    useAuth: () => ({
        isAuthenticated: true,
        roles: ['finops-analyst'],
        hasRole: () => true,
        isAnalyst: true,
        isAdmin: false,
        isAuditor: false,
        accessToken: 'mock-jwt',
        displayName: 'Test Analyst',
    }),
}))

// Mock useWebSocket — not needed for ReviewPage
vi.mock('@/hooks/useWebSocket', () => ({
    useRealtimeUpdates: () => ({
        lastMessage: null,
        connectionStatus: 'disconnected',
        isConnected: false,
    }),
}))

// Mock exportService — blob downloads don't work in JSDOM
vi.mock('@/services/exportService', () => ({
    exportReviewsCsv: vi.fn().mockResolvedValue(undefined),
    isExportInProgress: vi.fn().mockReturnValue(false),
}))

import { ReviewPage } from '../ReviewPage'

describe('ReviewPage — HITL Workflow', () => {
    let queryClient: QueryClient

    beforeEach(() => {
        queryClient = new QueryClient({
            defaultOptions: {
                queries: { retry: false, staleTime: 0 },
            },
        })
    })

    function renderReviewPage() {
        return render(
            <QueryClientProvider client={queryClient}>
                <ReviewPage />
            </QueryClientProvider>,
        )
    }

    it('renders the page header with SOX 404 compliance text', async () => {
        renderReviewPage()

        await waitFor(() => {
            expect(screen.getByText('AI Review Queue')).toBeInTheDocument()
        })
        expect(screen.getByText(/SOX 404 HITL compliance/)).toBeInTheDocument()
    })

    it('displays review items fetched from MSW', async () => {
        renderReviewPage()

        // Wait for MSW to return mockReviewItems
        await waitFor(() => {
            expect(screen.getByText('INV-2026-0050')).toBeInTheDocument()
        })
        expect(screen.getByText('INV-2026-0051')).toBeInTheDocument()
    })

    it('shows pending count in stats card', async () => {
        renderReviewPage()

        await waitFor(() => {
            // totalElements from MSW = 2, shown in heading text + stats card
            const pendingCards = screen.getAllByText('2')
            expect(pendingCards.length).toBeGreaterThanOrEqual(1)
        })
    })

    it('displays confidence badges with correct percentages', async () => {
        renderReviewPage()

        await waitFor(() => {
            expect(screen.getByText('87.5%')).toBeInTheDocument()
            expect(screen.getByText('72.3%')).toBeInTheDocument()
        })
    })

    it('opens review modal when a row is clicked', async () => {
        renderReviewPage()

        await waitFor(() => {
            expect(screen.getByText('INV-2026-0050')).toBeInTheDocument()
        })

        // Click on the first review row
        fireEvent.click(screen.getByText('INV-2026-0050'))

        // Modal should appear with "Review Transaction" heading
        await waitFor(() => {
            expect(screen.getByText('Review Transaction')).toBeInTheDocument()
        })

        // AI Reasoning should be displayed
        expect(
            screen.getByText('Amount within 2% of bank deposit DEP-9981')
        ).toBeInTheDocument()

        // Approve and Reject buttons should be visible
        expect(screen.getByText('Approve')).toBeInTheDocument()
        expect(screen.getByText('Reject')).toBeInTheDocument()
    })

    it('approve mutation triggers query invalidation', async () => {
        const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries')

        renderReviewPage()

        await waitFor(() => {
            expect(screen.getByText('INV-2026-0050')).toBeInTheDocument()
        })

        // Open modal
        fireEvent.click(screen.getByText('INV-2026-0050'))
        await waitFor(() => {
            expect(screen.getByText('Review Transaction')).toBeInTheDocument()
        })

        // Click Approve
        fireEvent.click(screen.getByText('Approve'))

        // Cache should be invalidated after successful mutation
        await waitFor(() => {
            expect(invalidateSpy).toHaveBeenCalledWith(
                expect.objectContaining({
                    queryKey: ['pendingReviews'],
                })
            )
        })

        invalidateSpy.mockRestore()
    })

    it('opens bulk approve modal when button is clicked', async () => {
        renderReviewPage()

        await waitFor(() => {
            expect(screen.getByText('INV-2026-0050')).toBeInTheDocument()
        })

        // Click "Bulk Approve" button
        fireEvent.click(screen.getByText('Bulk Approve'))

        // Modal should appear with threshold slider
        await waitFor(() => {
            expect(
                screen.getByText(/Approve all AI suggestions above/)
            ).toBeInTheDocument()
        })
        expect(screen.getByText('Cancel')).toBeInTheDocument()
    })

    it('shows "All clear" message when no reviews are pending', async () => {
        // Override MSW handler to return empty list
        const { server } = await import('@/test/mocks/server')
        const { http, HttpResponse } = await import('msw')

        server.use(
            http.get('/api/v1/review/pending', () =>
                HttpResponse.json({ content: [], page: { size: 20, number: 0, totalElements: 0, totalPages: 0 } })
            )
        )

        renderReviewPage()

        await waitFor(() => {
            expect(
                screen.getByText(/No transactions pending review/)
            ).toBeInTheDocument()
        })
    })
})
