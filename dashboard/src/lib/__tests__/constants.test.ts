import { afterEach, expect, it, vi } from 'vitest'

afterEach(() => {
    delete window.FINOPS_CONFIG
    vi.unstubAllEnvs()
    vi.resetModules()
})

it('takes the login address from the container, then from the build, then the local one', async () => {
    vi.stubEnv('VITE_OIDC_AUTHORITY', '')
    expect((await import('../constants')).OIDC_AUTHORITY).toBe('http://localhost:8180/realms/finops')

    vi.resetModules()
    vi.stubEnv('VITE_OIDC_AUTHORITY', 'http://dev/realms/finops')
    expect((await import('../constants')).OIDC_AUTHORITY).toBe('http://dev/realms/finops')

    vi.resetModules()
    window.FINOPS_CONFIG = { oidcAuthority: 'https://login.example/realms/finops', oidcClientId: 'other' }
    const constants = await import('../constants')
    expect(constants.OIDC_AUTHORITY).toBe('https://login.example/realms/finops')
    expect(constants.OIDC_CLIENT_ID).toBe('other')
})
