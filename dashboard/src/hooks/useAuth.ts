import { useAuth as useOidcAuth } from 'react-oidc-context'
import { useMemo } from 'react'
import { OIDC_CLIENT_ID, ROLES, type Role } from '@/lib/constants'

/**
 * Custom auth hook wrapping react-oidc-context.
 *
 * Document 5: Extracts roles from BOTH JWT vectors:
 * - Vector 1: realm_access.roles (global across all Keycloak clients)
 * - Vector 2: resource_access.[clientId].roles (scoped to this app)
 *
 * Memoized via useMemo to prevent re-renders on every parent render cycle.
 * Dependency: auth.user — only re-parses when the OIDC token changes.
 */
export function useAuth() {
    const auth = useOidcAuth()

    // Extract roles from both JWT claim vectors (Document 5 §Extracting RBAC Claims)
    const roles = useMemo<string[]>(() => {
        const profile = auth.user?.profile as Record<string, unknown> | undefined
        if (!profile) return []

        // Vector 1: Realm-level roles (global permissions)
        const realmRoles =
            (profile.realm_access as { roles?: string[] } | undefined)?.roles ?? []

        // Vector 2: Client-specific roles (scoped to this frontend application)
        const resourceAccess =
            profile.resource_access as Record<string, { roles?: string[] }> | undefined
        const clientRoles = resourceAccess?.[OIDC_CLIENT_ID]?.roles ?? []

        // Merge and deduplicate
        return [...new Set([...realmRoles, ...clientRoles])]
    }, [auth.user])

    const hasRole = (role: Role): boolean => roles.includes(role)

    const isAnalyst = hasRole(ROLES.ANALYST)
    const isAdmin = hasRole(ROLES.ADMIN)
    const isAuditor = hasRole(ROLES.AUDITOR)

    const displayName =
        auth.user?.profile?.preferred_username ??
        auth.user?.profile?.name ??
        auth.user?.profile?.email ??
        'User'

    return {
        ...auth,
        roles,
        hasRole,
        isAnalyst,
        isAdmin,
        isAuditor,
        displayName: displayName as string,
        accessToken: auth.user?.access_token,
    }
}
