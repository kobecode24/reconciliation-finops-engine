/**
 * useAuth Hook Tests — Tier 1 #5 (Privilege Escalation Prevention)
 *
 * Verifies:
 * - Realm roles extraction from JWT realm_access.roles
 * - Client-specific roles extraction from resource_access.[clientId].roles
 * - Merge and deduplication of roles from both vectors
 * - Empty profile gracefully returns empty roles
 * - hasRole() correctly checks role membership
 * - displayName fallback chain: preferred_username → name → email → 'User'
 */
import { describe, it, expect, vi } from 'vitest'
import { renderHook } from '@testing-library/react'

// Mock react-oidc-context BEFORE importing useAuth
const mockUseAuth = vi.fn()
vi.mock('react-oidc-context', () => ({
    useAuth: () => mockUseAuth(),
}))

import { useAuth } from '../useAuth'

/** Helper: create a mock OIDC auth state with custom profile */
function createAuthState(profile: Record<string, unknown> | null, overrides?: Record<string, unknown>) {
    return {
        isAuthenticated: profile !== null,
        isLoading: false,
        user: profile
            ? {
                  access_token: 'mock-jwt-token',
                  profile: {
                      sub: 'user-uuid-001',
                      ...profile,
                  },
                  ...overrides,
              }
            : null,
        signinRedirect: vi.fn(),
        signoutRedirect: vi.fn(),
    }
}

describe('useAuth', () => {
    it('extracts realm-level roles from JWT realm_access.roles', () => {
        mockUseAuth.mockReturnValue(
            createAuthState({
                realm_access: { roles: ['finops-analyst', 'finops-auditor'] },
            })
        )

        const { result } = renderHook(() => useAuth())

        expect(result.current.roles).toContain('finops-analyst')
        expect(result.current.roles).toContain('finops-auditor')
        expect(result.current.isAnalyst).toBe(true)
        expect(result.current.isAuditor).toBe(true)
        expect(result.current.isAdmin).toBe(false)
    })

    it('extracts client-specific roles from resource_access.[clientId].roles', () => {
        mockUseAuth.mockReturnValue(
            createAuthState({
                resource_access: {
                    'finops-dashboard': {
                        roles: ['finops-admin'],
                    },
                },
            })
        )

        const { result } = renderHook(() => useAuth())

        expect(result.current.roles).toContain('finops-admin')
        expect(result.current.isAdmin).toBe(true)
    })

    it('reads roles from the access token when the ID token has none (Keycloak default)', () => {
        const payload = btoa(JSON.stringify({ realm_access: { roles: ['finops-checker'] } }))
        mockUseAuth.mockReturnValue(
            createAuthState({}, { access_token: `header.${payload}.signature` })
        )

        const { result } = renderHook(() => useAuth())

        expect(result.current.roles).toEqual(['finops-checker'])
    })

    it('merges and deduplicates roles from both JWT vectors', () => {
        mockUseAuth.mockReturnValue(
            createAuthState({
                realm_access: { roles: ['finops-analyst', 'finops-admin'] },
                resource_access: {
                    'finops-dashboard': {
                        roles: ['finops-admin', 'finops-auditor'], // finops-admin duplicated
                    },
                },
            })
        )

        const { result } = renderHook(() => useAuth())

        // Should be 3, not 4 (dedup of finops-admin)
        expect(result.current.roles).toHaveLength(3)
        expect(result.current.roles).toEqual(
            expect.arrayContaining(['finops-analyst', 'finops-admin', 'finops-auditor'])
        )
    })

    it('returns empty roles when user profile is null', () => {
        mockUseAuth.mockReturnValue(createAuthState(null))

        const { result } = renderHook(() => useAuth())

        expect(result.current.roles).toEqual([])
        expect(result.current.isAnalyst).toBe(false)
        expect(result.current.isAdmin).toBe(false)
        expect(result.current.isAuditor).toBe(false)
    })

    it('hasRole() correctly checks role membership', () => {
        mockUseAuth.mockReturnValue(
            createAuthState({
                realm_access: { roles: ['finops-analyst'] },
            })
        )

        const { result } = renderHook(() => useAuth())

        expect(result.current.hasRole('finops-analyst')).toBe(true)
        expect(result.current.hasRole('finops-admin')).toBe(false)
    })

    it('displayName follows fallback chain: preferred_username → name → email → "User"', () => {
        // Case 1: preferred_username available
        mockUseAuth.mockReturnValue(
            createAuthState({
                preferred_username: 'john.doe',
                name: 'John Doe',
                email: 'john@example.com',
            })
        )
        const { result: r1 } = renderHook(() => useAuth())
        expect(r1.current.displayName).toBe('john.doe')

        // Case 2: only name available
        mockUseAuth.mockReturnValue(
            createAuthState({
                name: 'John Doe',
                email: 'john@example.com',
            })
        )
        const { result: r2 } = renderHook(() => useAuth())
        expect(r2.current.displayName).toBe('John Doe')

        // Case 3: only email available
        mockUseAuth.mockReturnValue(
            createAuthState({
                email: 'john@example.com',
            })
        )
        const { result: r3 } = renderHook(() => useAuth())
        expect(r3.current.displayName).toBe('john@example.com')

        // Case 4: nothing available → fallback to 'User'
        mockUseAuth.mockReturnValue(createAuthState({}))
        const { result: r4 } = renderHook(() => useAuth())
        expect(r4.current.displayName).toBe('User')
    })
})
