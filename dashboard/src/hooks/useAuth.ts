import { useAuth as useOidcAuth } from 'react-oidc-context'
import { useMemo } from 'react'
import { OIDC_CLIENT_ID, type Role } from '@/lib/constants'

interface RoleClaims {
    organization?: string[]
    realm_access?: { roles?: string[] }
    resource_access?: Record<string, { roles?: string[] }>
}

/**
 * Reads the claims of the access token without verifying it. Good enough to decide what
 * to show; the gateway and the services verify the token and enforce the roles.
 */
function accessTokenClaims(token: string | undefined): RoleClaims {
    try {
        const payload = token!.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
        return JSON.parse(atob(payload)) as RoleClaims
    } catch {
        return {}
    }
}

/**
 * Custom auth hook wrapping react-oidc-context.
 *
 * Document 5: Extracts roles from BOTH JWT vectors:
 * - Vector 1: realm_access.roles (global across all Keycloak clients)
 * - Vector 2: resource_access.[clientId].roles (scoped to this app)
 *
 * Both are read from the profile (ID token) and from the access token: by default
 * Keycloak puts roles in the access token only.
 *
 * Memoized via useMemo to prevent re-renders on every parent render cycle.
 * Dependency: auth.user — only re-parses when the OIDC token changes.
 */
export function useAuth() {
    const auth = useOidcAuth()

    // Extract roles from both JWT claim vectors (Document 5 §Extracting RBAC Claims)
    const roles = useMemo<string[]>(() => {
        if (!auth.user) return []

        const sources = [auth.user.profile as RoleClaims, accessTokenClaims(auth.user.access_token)]

        // Merge and deduplicate
        return [...new Set(sources.flatMap((claims) => [
            ...(claims.realm_access?.roles ?? []),
            ...(claims.resource_access?.[OIDC_CLIENT_ID]?.roles ?? []),
        ]))]
    }, [auth.user])

    /** The organization, as the backend reads it from the same claim */
    const organizations = accessTokenClaims(auth.user?.access_token).organization ?? []
    const tenant = organizations.length === 1 ? organizations[0] : undefined

    const hasRole = (role: Role): boolean => roles.includes(role)


    const displayName =
        auth.user?.profile?.preferred_username ??
        auth.user?.profile?.name ??
        auth.user?.profile?.email ??
        'User'

    return {
        ...auth,
        roles,
        hasRole,
        tenant,
        displayName: displayName as string,
        accessToken: auth.user?.access_token,
    }
}
