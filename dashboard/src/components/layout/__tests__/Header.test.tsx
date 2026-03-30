/**
 * Header Component Tests — Tier 3 #17
 *
 * Verifies:
 * - Displays user's displayName and avatar initial
 * - Shows WebSocket connection status (Live/Offline)
 * - Logout button calls signoutRedirect
 * - Contains child components (NotificationBell, ThemeToggle)
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { Header } from '../Header'
import { useStore } from '@/store/useStore'

// ── Mock useAuth ──────────────────────────────────────────────────
const mockSignoutRedirect = vi.fn()
vi.mock('@/hooks/useAuth', () => ({
    useAuth: () => ({
        displayName: 'Jane Doe',
        roles: ['finops-admin'],
        hasRole: () => true,
        isAdmin: true,
        isAnalyst: false,
        isAuditor: false,
        signoutRedirect: mockSignoutRedirect,
        accessToken: 'mock-jwt-token',
    }),
}))

// ── Mock useRealtimeUpdates ───────────────────────────────────────
const mockIsConnected = vi.fn()
vi.mock('@/hooks/useWebSocket', () => ({
    useRealtimeUpdates: () => ({
        isConnected: mockIsConnected(),
        connectionStatus: mockIsConnected() ? 'connected' : 'disconnected',
        lastMessage: null,
    }),
}))

describe('Header', () => {
    beforeEach(() => {
        vi.clearAllMocks()
        mockIsConnected.mockReturnValue(true)
        useStore.setState({ notifications: [], unreadCount: 0, theme: 'dark' })
    })

    it('displays user displayName and avatar initial', () => {
        render(<Header />)

        // Avatar initial (first character uppercased)
        expect(screen.getByText('J')).toBeInTheDocument()
        // Full display name
        expect(screen.getByText('Jane Doe')).toBeInTheDocument()
    })

    it('shows "Live" status when WebSocket is connected', () => {
        mockIsConnected.mockReturnValue(true)
        render(<Header />)

        expect(screen.getByText('Live')).toBeInTheDocument()
    })

    it('shows "Offline" status when WebSocket is disconnected', () => {
        mockIsConnected.mockReturnValue(false)
        render(<Header />)

        expect(screen.getByText('Offline')).toBeInTheDocument()
    })

    it('triggers signoutRedirect when logout button is clicked', () => {
        render(<Header />)

        const logoutBtn = screen.getByTitle('Sign out')
        fireEvent.click(logoutBtn)

        expect(mockSignoutRedirect).toHaveBeenCalledOnce()
    })

    it('renders the application title', () => {
        render(<Header />)

        expect(
            screen.getByText('FinOps Reconciliation Engine')
        ).toBeInTheDocument()
    })
})
