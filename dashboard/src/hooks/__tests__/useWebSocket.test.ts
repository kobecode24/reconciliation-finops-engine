/**
 * useWebSocket (useRealtimeUpdates) Hook Tests
 *
 * Approach: Mock @stomp/stompjs Client and sockjs-client to test:
 * - No connection attempt when accessToken is absent
 * - Connection initiated with correct STOMP headers when authenticated
 * - Cleanup: client.deactivate() called on unmount
 *
 * MSW cannot intercept STOMP/SockJS (non-WHATWG WebSocket).
 * Full network WS testing is covered by Playwright E2E.
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { renderHook } from '@testing-library/react'

// Track Client constructor calls
const mockActivate = vi.fn()
const mockDeactivate = vi.fn().mockResolvedValue(undefined)
const mockSubscribe = vi.fn(() => ({ unsubscribe: vi.fn() }))

let capturedClientConfig: Record<string, unknown> = {}

// Vitest 4.x: mocks used with `new` MUST use `function` or `class` syntax
vi.mock('@stomp/stompjs', () => {
    return {
        Client: class MockClient {
            activate: typeof mockActivate
            deactivate: typeof mockDeactivate
            subscribe: typeof mockSubscribe

            constructor(config: Record<string, unknown>) {
                capturedClientConfig = config
                this.activate = mockActivate
                this.deactivate = mockDeactivate
                this.subscribe = mockSubscribe
            }
        },
    }
})

vi.mock('sockjs-client', () => {
    return {
        default: class MockSockJS {
            constructor() {
                // no-op
            }
        },
    }
})

// Mock useAuth to control accessToken
const mockAccessToken = { value: undefined as string | undefined }
vi.mock('../useAuth', () => ({
    useAuth: () => ({
        accessToken: mockAccessToken.value,
    }),
}))

import { useRealtimeUpdates } from '../useWebSocket'

beforeEach(() => {
    mockActivate.mockClear()
    mockDeactivate.mockClear()
    mockSubscribe.mockClear()
    capturedClientConfig = {}
    mockAccessToken.value = undefined
})

describe('useRealtimeUpdates', () => {
    it('does not connect when accessToken is absent', () => {
        mockAccessToken.value = undefined

        const { result } = renderHook(() => useRealtimeUpdates())

        expect(mockActivate).not.toHaveBeenCalled()
        expect(result.current.connectionStatus).toBe('disconnected')
        expect(result.current.isConnected).toBe(false)
    })

    it('initiates STOMP connection with JWT Bearer header when authenticated', () => {
        mockAccessToken.value = 'test-jwt-token-123'

        renderHook(() => useRealtimeUpdates())

        expect(mockActivate).toHaveBeenCalledTimes(1)
        // Verify JWT is sent in STOMP CONNECT headers (not query params)
        expect(capturedClientConfig.connectHeaders).toEqual({
            Authorization: 'Bearer test-jwt-token-123',
        })
    })

    it('calls client.deactivate() on unmount to prevent connection leaks', () => {
        mockAccessToken.value = 'test-jwt-token-123'

        const { unmount } = renderHook(() => useRealtimeUpdates())

        expect(mockActivate).toHaveBeenCalledTimes(1)

        unmount()

        expect(mockDeactivate).toHaveBeenCalledTimes(1)
    })
})
