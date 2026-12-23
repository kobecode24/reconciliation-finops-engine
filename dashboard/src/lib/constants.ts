export const API_BASE_URL = '/api/v1'
export const WS_URL = import.meta.env.VITE_WS_URL || `${window.location.protocol === 'https:' ? 'wss' : 'ws'}://${window.location.host}/ws`
// SockJS connects via HTTP(S), not WebSocket URL scheme
export const WS_HTTP_URL = import.meta.env.VITE_WS_URL || `${window.location.origin}/ws`

// ── DEBUG OVERRIDES FOR DEVTOOLS CONSOLE ────────────────────────
// The user console cannot access the `import.meta` scope. Exposing natively.
declare global {
    interface Window {
        __FINOPS_WS_CONFIG__?: { WS_URL: string; WS_HTTP_URL: string; RAW_ENV_URL?: string }
    }
}

if (typeof window !== 'undefined') {
    window.__FINOPS_WS_CONFIG__ = { WS_URL, WS_HTTP_URL, RAW_ENV_URL: import.meta.env.VITE_WS_URL };
    console.log("🟦 [FinOps Boot] WebSocket Constants ->", window.__FINOPS_WS_CONFIG__);
}

export const OIDC_AUTHORITY = import.meta.env.VITE_OIDC_AUTHORITY || 'http://localhost:8180/realms/finops'
export const OIDC_CLIENT_ID = import.meta.env.VITE_OIDC_CLIENT_ID || 'finops-dashboard'
export const OIDC_REDIRECT_URI = import.meta.env.VITE_OIDC_REDIRECT_URI || window.location.origin

export const ROLES = {
    ANALYST: 'finops-analyst',
    MAKER: 'finops-maker',
    CHECKER: 'finops-checker',
    ADMIN: 'finops-admin',
    AUDITOR: 'finops-auditor',
} as const

export type Role = (typeof ROLES)[keyof typeof ROLES]

export const BATCH_STATUS_COLORS: Record<string, string> = {
    PENDING: 'text-muted-foreground bg-muted',
    PROCESSING: 'text-warning-foreground bg-warning',
    COMPLETED: 'text-success-foreground bg-success',
    FAILED: 'text-destructive-foreground bg-destructive',
}

export const MATCH_STATUS_COLORS: Record<string, string> = {
    MATCHED: 'text-success-foreground bg-success',
    UNMATCHED: 'text-muted-foreground bg-muted',
    DISCREPANCY: 'text-destructive-foreground bg-destructive',
}
