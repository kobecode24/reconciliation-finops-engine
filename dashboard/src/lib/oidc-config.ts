import { OIDC_AUTHORITY, OIDC_CLIENT_ID, OIDC_REDIRECT_URI } from './constants'
import type { AuthProviderProps } from 'react-oidc-context'
import { WebStorageStateStore } from 'oidc-client-ts'

// Detect Playwright E2E mode — set via dashboard/.env.test or VITE_E2E env var.
// In E2E mode we inject tokens via storageState (Playwright auth fixtures).
// oidc-client-ts must NOT try to independently verify/refresh them via:
//   - monitorSession: launches check_session_iframe → fails headlessly → clears token
//   - automaticSilentRenew: triggers /protocol/openid-connect/token calls → CORS issues
const isE2E = import.meta.env.VITE_E2E === 'true'

export const oidcConfig: AuthProviderProps = {
    authority: OIDC_AUTHORITY,
    client_id: OIDC_CLIENT_ID,
    redirect_uri: OIDC_REDIRECT_URI,
    post_logout_redirect_uri: OIDC_REDIRECT_URI,
    scope: 'openid profile email',
    response_type: 'code',

    // CRITICAL: Force oidc-client-ts to use localStorage (not sessionStorage default).
    // Playwright's storageState ONLY injects into localStorage + cookies — it cannot
    // touch sessionStorage. Without this, the "ghost login" occurs:
    //   Playwright writes token → localStorage ✅
    //   oidc-client-ts reads from → sessionStorage (empty) ❌
    //   Result: auth.isAuthenticated === false → login screen persists
    // Official docs: https://authts.github.io/oidc-client-ts/interfaces/UserManagerSettings.html
    userStore: new WebStorageStateStore({ store: window.localStorage }),

    // E2E KILL SWITCHES: prevent oidc-client-ts from invalidating storageState tokens
    automaticSilentRenew: !isE2E,   // disabled in E2E — no silent renew iframe
    monitorSession: !isE2E,         // disabled in E2E — no check_session_iframe

    onSigninCallback: () => {
        // Remove OIDC query params from URL after login
        window.history.replaceState({}, document.title, window.location.pathname)
    },
}
