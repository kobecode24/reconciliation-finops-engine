/**
 * RoleGuard — RBAC Security Test
 *
 * SOC 2 Compliance: Security / Logical Access (CC6.0)
 *
 * PROVES: The RoleGuard correctly parses roles and denies access
 * when roles don't match. Also proves isLoading guard prevents
 * premature access denial (Document 5 §Component Lifecycle).
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen } from '@testing-library/react'
import { RoleGuard } from '../RoleGuard'

// Mock useAuth for different roles and states
const mockUseAuth = vi.fn()
vi.mock('@/hooks/useAuth', () => ({
    useAuth: () => mockUseAuth(),
}))

describe('RoleGuard — RBAC Security', () => {
    beforeEach(() => {
        mockUseAuth.mockReset()
    })

    // ── Loading State (Document 5) ──

    it('renders nothing while auth is loading', () => {
        mockUseAuth.mockReturnValue({
            roles: [],
            isLoading: true,
        })

        const { container } = render(
            <RoleGuard
                allowedRoles={['finops_admin']}
                fallback={<div>Access Denied</div>}
            >
                <div>Protected Content</div>
            </RoleGuard>,
        )

        // Should NOT show fallback OR children during loading
        expect(screen.queryByText('Protected Content')).not.toBeInTheDocument()
        expect(screen.queryByText('Access Denied')).not.toBeInTheDocument()
        expect(container.innerHTML).toBe('')
    })

    // ── Role-Based Access ──

    it('renders children when user has the exact required role', () => {
        mockUseAuth.mockReturnValue({
            roles: ['finops_admin'],
            isLoading: false,
        })

        render(
            <RoleGuard allowedRoles={['finops_admin']}>
                <div>Admin Dashboard</div>
            </RoleGuard>,
        )

        expect(screen.getByText('Admin Dashboard')).toBeInTheDocument()
    })

    it('blocks analyst from admin-only content', () => {
        mockUseAuth.mockReturnValue({
            roles: ['finops_analyst'],
            isLoading: false,
        })

        render(
            <RoleGuard
                allowedRoles={['finops_admin', 'finops_auditor']}
                fallback={<div>Access Denied</div>}
            >
                <div>Audit Logs</div>
            </RoleGuard>,
        )

        expect(screen.queryByText('Audit Logs')).not.toBeInTheDocument()
        expect(screen.getByText('Access Denied')).toBeInTheDocument()
    })

    it('allows auditor to view audit content', () => {
        mockUseAuth.mockReturnValue({
            roles: ['finops_auditor'],
            isLoading: false,
        })

        render(
            <RoleGuard allowedRoles={['finops_admin', 'finops_auditor']}>
                <div>Audit Logs</div>
            </RoleGuard>,
        )

        expect(screen.getByText('Audit Logs')).toBeInTheDocument()
    })

    it('blocks unauthenticated users (empty roles)', () => {
        mockUseAuth.mockReturnValue({
            roles: [],
            isLoading: false,
        })

        render(
            <RoleGuard
                allowedRoles={['finops_admin']}
                fallback={<div>Login Required</div>}
            >
                <div>Protected Content</div>
            </RoleGuard>,
        )

        expect(screen.queryByText('Protected Content')).not.toBeInTheDocument()
        expect(screen.getByText('Login Required')).toBeInTheDocument()
    })

    it('renders fallback as null when no fallback prop provided', () => {
        mockUseAuth.mockReturnValue({
            roles: ['finops_analyst'],
            isLoading: false,
        })

        const { container } = render(
            <RoleGuard allowedRoles={['finops_admin']}>
                <div>Admin Only</div>
            </RoleGuard>,
        )

        expect(screen.queryByText('Admin Only')).not.toBeInTheDocument()
        expect(container.innerHTML).toBe('')
    })

    it('grants access when user has one of multiple allowed roles', () => {
        mockUseAuth.mockReturnValue({
            roles: ['finops_analyst', 'finops_auditor'],
            isLoading: false,
        })

        render(
            <RoleGuard allowedRoles={['finops_auditor']}>
                <div>Auditor Content</div>
            </RoleGuard>,
        )

        expect(screen.getByText('Auditor Content')).toBeInTheDocument()
    })
})
