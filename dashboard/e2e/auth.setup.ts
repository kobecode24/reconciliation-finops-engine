/**
 * Playwright Auth Setup — API-Driven Token Exchange
 *
 * REPLACES the legacy UI-based Keycloak login flow.
 *
 * Doc A/B: API-driven auth eliminates UI flakiness entirely.
 * - Before: 2 browser launches + form fills + redirects = ~10s, flaky
 * - After:  2 HTTP POST requests = ~200ms, deterministic, fresh JWT
 *
 * Doc C Gotcha #2: The localStorage key MUST match EXACTLY what
 * react-oidc-context generates. A single trailing slash mismatch
 * causes UserManager.getUser() to return null → user appears logged out.
 *
 * Security: ROPC (grant_type=password) is deprecated for production
 * but industry standard for automated E2E testing pipelines.
 */
import { test as setup, expect } from '@playwright/test'
import fs from 'fs'
import path from 'path'

// Must match VITE_OIDC_AUTHORITY exactly — NO trailing slash (Doc C Gotcha #2)
const KEYCLOAK_AUTHORITY = 'http://localhost:8180/realms/finops'
const KEYCLOAK_TOKEN_URL = `${KEYCLOAK_AUTHORITY}/protocol/openid-connect/token`
const CLIENT_ID = 'finops-dashboard'
const APP_ORIGIN = 'http://localhost:5173'

/**
 * Perform machine-to-machine ROPC token exchange with Keycloak.
 * No browser, no UI, no flakiness.
 */
async function apiLogin(
    request: import('@playwright/test').APIRequestContext,
    username: string,
    password: string,
    roleCategory: string,
) {
    // Direct REST call to Keycloak token endpoint
    // CRITICAL: must include scope=openid to get id_token and openid claims back
    // Without scope=openid, Keycloak returns scope="email profile" (no id_token)
    // and oidc-client-ts User.fromStorageString() leaves isAuthenticated=false
    const response = await request.post(KEYCLOAK_TOKEN_URL, {
        form: {
            client_id: CLIENT_ID,
            grant_type: 'password',
            username,
            password,
            scope: 'openid profile email',
        },
    })

    expect(response.status()).toBe(200)
    const tokens = await response.json()

    // Build storageState matching react-oidc-context's WebStorageStateStore key
    // Key format: oidc.user:<authority>:<client_id>
    const storageKey = `oidc.user:${KEYCLOAK_AUTHORITY}:${CLIENT_ID}`

    /**
     * Decode a base64url JWT payload segment to a JSON object.
     * Uses manual URL-safe char replacement + padding — reliable across all Node.js versions.
     * Buffer.from(str, 'base64url') is NOT available in Node < 22 and silently returns garbage.
     */
    function decodeJwtPayload(token: string): Record<string, unknown> {
        const segment = token.split('.')[1]
        // base64url → base64: replace URL-safe chars, add padding
        const base64 = segment.replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((segment.length + 3) % 4)
        return JSON.parse(Buffer.from(base64, 'base64').toString('utf-8'))
    }

    // Decode access token for RBAC claims (realm_access, resource_access)
    const accessPayload = decodeJwtPayload(tokens.access_token)
    // Decode id_token for profile claims — id_token GUARANTEED to have sub, iss
    const idPayload = tokens.id_token ? decodeJwtPayload(tokens.id_token) : accessPayload

    // oidc-client-ts User.fromStorageString() requires these exact fields:
    //   - id_token: must be present (oidc-client-ts checks for OIDC session)
    //   - scope: must contain 'openid' (determines User validity)
    //   - profile.iss: must match authority (User expiry check)
    //   - profile.sub: required for OIDC identity
    // Missing ANY of them causes auth.isAuthenticated === false in the React app.
    const storageState = {
        cookies: [],
        origins: [
            {
                origin: APP_ORIGIN,
                localStorage: [
                    {
                        name: storageKey,
                        value: JSON.stringify({
                            access_token: tokens.access_token,
                            refresh_token: tokens.refresh_token ?? null,
                            id_token: tokens.id_token ?? null,
                            token_type: tokens.token_type || 'Bearer',
                            // Hard-code 'openid profile email' — Keycloak ROPC sometimes
                            // returns 'email profile' without 'openid' in scope field
                            scope: 'openid profile email',
                            expires_at: Math.floor(Date.now() / 1000) + (tokens.expires_in ?? 300),
                            session_state: tokens.session_state ?? (idPayload.sid as string) ?? null,
                            profile: {
                                // Required by oidc-client-ts for User validity
                                iss: idPayload.iss as string,
                                sub: idPayload.sub as string,
                                // User display fields
                                preferred_username: (idPayload.preferred_username as string) || username,
                                email: (idPayload.email as string) || `${username}@finops.local`,
                                // RBAC claims — extracted from access_token JWT (both vectors)
                                realm_access: accessPayload.realm_access,
                                resource_access: accessPayload.resource_access,
                            },
                        }),
                    },
                ],
            },
        ],
    }

    // Persist to disk for dependent test projects — uniquely by OS worker
    const dir = path.resolve('e2e/.auth')
    if (!fs.existsSync(dir)) fs.mkdirSync(dir, { recursive: true })

    // Provision 8 distinct state files per role to support maximum local CI concurrency
    const MAX_WORKERS = 8;
    for (let i = 0; i < MAX_WORKERS; i++) {
        const workerStateFile = path.resolve(dir, `${roleCategory}-worker-${i}.json`);
        fs.writeFileSync(workerStateFile, JSON.stringify(storageState, null, 2));
    }
}

// ── Admin role — full access ──
setup('authenticate as admin', async ({ request }) => {
    await apiLogin(request, 'admin', 'admin123', 'admin')
})

// ── Analyst role — restricted access (for RBAC tests) ──
setup('authenticate as analyst', async ({ request }) => {
    await apiLogin(request, 'analyst', 'analyst123', 'analyst')
})
