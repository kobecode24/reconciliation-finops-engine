import axios from 'axios'
import { API_BASE_URL } from '@/lib/constants'

const api = axios.create({
    baseURL: API_BASE_URL,
    headers: {
        'Content-Type': 'application/json',
    },
})

// JWT interceptor — attaches Bearer token to every request.
// CRITICAL: oidc-client-ts WebStorageStateStore defaults to localStorage.
// auth.setup.ts storageState ALSO injects into localStorage.
// Reading from sessionStorage here meant NO token was ever found → 401 on all API calls.
api.interceptors.request.use((config) => {
    const storageKey = Object.keys(localStorage).find((key) =>
        key.startsWith('oidc.user:')
    )
    if (storageKey) {
        try {
            const userData = JSON.parse(localStorage.getItem(storageKey) || '{}')
            if (userData.access_token) {
                config.headers.Authorization = `Bearer ${userData.access_token}`
            }
        } catch {
            // Silent fail — unauthenticated request
        }
    }
    return config
})

// Response interceptor for 401
api.interceptors.response.use(
    (response) => response,
    (error) => {
        if (error.response?.status === 401) {
            // Token expired — trigger re-login
            window.location.href = '/'
        }
        return Promise.reject(error)
    }
)

export default api
