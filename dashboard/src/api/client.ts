import axios from 'axios'
import { API_BASE_URL } from '@/lib/constants'

const client = axios.create({ baseURL: API_BASE_URL })

// oidc-client-ts keeps the user in localStorage, see oidc-config.ts
client.interceptors.request.use((config) => {
    const key = Object.keys(localStorage).find((name) => name.startsWith('oidc.user:'))
    const token = key && JSON.parse(localStorage.getItem(key) ?? '{}').access_token
    if (token) {
        config.headers.Authorization = `Bearer ${token}`
    }
    return config
})

export default client

/** The message for the user: `detail` from the worker, `message` from the gateway. */
export function errorMessage(error: unknown): string {
    if (axios.isAxiosError(error)) {
        const body = error.response?.data
        if (typeof body?.detail === 'string') return body.detail
        if (typeof body?.message === 'string') return body.message
        switch (error.response?.status) {
            case 401: return 'Your session has expired. Sign in again.'
            case 403: return 'You are not allowed to do this.'
            case 429: return 'Too many requests. Wait a minute and try again.'
            case undefined: return 'The server cannot be reached.'
        }
    }
    return error instanceof Error ? error.message : 'Something went wrong.'
}
