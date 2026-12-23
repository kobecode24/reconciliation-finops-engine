import { OIDC_AUTHORITY, OIDC_CLIENT_ID, OIDC_REDIRECT_URI } from './constants'
import type { AuthProviderProps } from 'react-oidc-context'
import { WebStorageStateStore } from 'oidc-client-ts'

export const oidcConfig: AuthProviderProps = {
    authority: OIDC_AUTHORITY,
    client_id: OIDC_CLIENT_ID,
    redirect_uri: OIDC_REDIRECT_URI,
    post_logout_redirect_uri: OIDC_REDIRECT_URI,
    scope: 'openid profile email',
    response_type: 'code',

    // Survives a new tab. The API client reads the token from here too
    userStore: new WebStorageStateStore({ store: window.localStorage }),

    automaticSilentRenew: true,

    onSigninCallback: () => {
        // Remove OIDC query params from URL after login
        window.history.replaceState({}, document.title, window.location.pathname)
    },
}
