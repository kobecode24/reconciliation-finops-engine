import { renderHook } from '@testing-library/react'
import { expect, it, vi } from 'vitest'
import { useAuth } from '../useAuth'

let user: unknown
vi.mock('react-oidc-context', () => ({ useAuth: () => ({ user }) }))

const token = (claims: object) => `x.${btoa(JSON.stringify(claims))}.y`

it('reads roles and organization from the access token', () => {
    user = { profile: { preferred_username: 'jane' }, access_token: token({ realm_access: { roles: ['finops-maker'] }, organization: ['acme'] }) }
    const { result } = renderHook(() => useAuth())
    expect(result.current).toMatchObject({ roles: ['finops-maker'], tenant: 'acme', displayName: 'jane' })
    expect(result.current.hasRole('finops-admin')).toBe(false)
})

it('has no organization if the token names several, like the backend', () => {
    user = { profile: {}, access_token: token({ organization: ['a', 'b'] }) }
    expect(renderHook(() => useAuth()).result.current.tenant).toBeUndefined()
})

it('survives a missing or broken token', () => {
    for (const value of [null, { profile: {}, access_token: 'broken' }]) {
        user = value
        expect(renderHook(() => useAuth()).result.current).toMatchObject({ roles: [], tenant: undefined, displayName: 'User' })
    }
})
