import { useAuth } from '@/hooks/useAuth'
import type { Role } from '@/lib/constants'
import type { ReactNode } from 'react'

interface RoleGuardProps {
    children: ReactNode
    allowedRoles: Role[]
    fallback?: ReactNode
}

/**
 * RBAC route/component guard.
 * Renders children only if the user has at least one of the allowed roles.
 *
 * Document 5 §Component Lifecycle:
 * Must handle isLoading state to prevent premature access denial
 * during OIDC token initialization / silent renewal.
 */
export function RoleGuard({ children, allowedRoles, fallback = null }: RoleGuardProps) {
    const { roles, isLoading } = useAuth()

    // Don't deny access while auth is still initializing (Document 5)
    if (isLoading) return null

    const hasAccess = allowedRoles.some((role) => roles.includes(role))

    if (!hasAccess) return <>{fallback}</>
    return <>{children}</>
}
