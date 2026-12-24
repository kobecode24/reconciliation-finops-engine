export const API_BASE_URL = '/api/v1'
/** SockJS starts with HTTP, so this is no ws:// address */
export const WS_HTTP_URL = import.meta.env.VITE_WS_URL || `${window.location.origin}/ws`

declare global {
    interface Window {
        /** From /config.js, which the container writes when it starts. Empty in the development server */
        FINOPS_CONFIG?: { oidcAuthority?: string; oidcClientId?: string; guest?: string; resetAt?: string }
    }
}

export const OIDC_AUTHORITY = window.FINOPS_CONFIG?.oidcAuthority || import.meta.env.VITE_OIDC_AUTHORITY || 'http://localhost:8180/realms/finops'
export const OIDC_CLIENT_ID = window.FINOPS_CONFIG?.oidcClientId || import.meta.env.VITE_OIDC_CLIENT_ID || 'finops-dashboard'
/** Only on the public demo: a user who may only read, and the UTC time of the daily reset, like 03:00 */
export const GUEST = window.FINOPS_CONFIG?.guest
export const RESET_AT = window.FINOPS_CONFIG?.resetAt
export const OIDC_REDIRECT_URI = import.meta.env.VITE_OIDC_REDIRECT_URI || window.location.origin

export const ROLES = {
    ANALYST: 'finops-analyst',
    MAKER: 'finops-maker',
    CHECKER: 'finops-checker',
    ADMIN: 'finops-admin',
    AUDITOR: 'finops-auditor',
} as const

export type Role = (typeof ROLES)[keyof typeof ROLES]

/** Prepare: upload, start runs, propose matches, correct. Must fit SecurityConfig of the worker. */
export const MAKERS: Role[] = [ROLES.MAKER, ROLES.ANALYST, ROLES.ADMIN]
/** Decide: approve, reject, settle, sign off */
export const CHECKERS: Role[] = [ROLES.CHECKER, ROLES.ADMIN]
export const AUDITORS: Role[] = [ROLES.AUDITOR, ROLES.ADMIN]
