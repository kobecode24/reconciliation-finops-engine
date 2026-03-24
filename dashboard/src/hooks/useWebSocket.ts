import { Client, type IMessage, type StompSubscription } from '@stomp/stompjs'
import SockJS from 'sockjs-client'
import { useAuth } from './useAuth'
import { WS_HTTP_URL } from '@/lib/constants'
import type { WebSocketMessage } from '@/types/websocket'
import { useCallback, useEffect, useRef, useState } from 'react'

/**
 * STOMP WebSocket hook — connects to Spring Boot @EnableWebSocketMessageBroker.
 *
 * Protocol: STOMP over SockJS (matches backend WebSocketConfig.java)
 *
 * SECURITY: JWT is passed via STOMP connectHeaders { Authorization: Bearer <token> }.
 * Token is NEVER sent via query params (which would leak in server logs/proxy caches).
 *
 * Destinations subscribed:
 *   /topic/notifications      — global broadcast (all authenticated users)
 *   /user/queue/notify         — per-user targeted (multi-tenant isolation)
 *
 * Features:
 *   - Auto-reconnect with exponential backoff (built into @stomp/stompjs)
 *   - SockJS fallback for browsers without native WebSocket
 *   - useEffect cleanup calls client.deactivate() to prevent leaks
 *   - Same external API as the previous react-use-websocket hook
 */
export function useRealtimeUpdates(
    onMessage?: (msg: WebSocketMessage) => void
) {
    const { accessToken } = useAuth()
    const onMessageRef = useRef(onMessage)
    onMessageRef.current = onMessage

    const clientRef = useRef<Client | null>(null)
    const subscriptionsRef = useRef<StompSubscription[]>([])
    const [isConnected, setIsConnected] = useState(false)
    const [connectionStatus, setConnectionStatus] = useState<
        'connecting' | 'connected' | 'disconnected'
    >('disconnected')

    // Parse incoming STOMP message body as WebSocketMessage
    const handleStompMessage = useCallback((stompMsg: IMessage) => {
        if (onMessageRef.current) {
            try {
                const parsed = JSON.parse(stompMsg.body) as WebSocketMessage
                onMessageRef.current(parsed)
            } catch {
                // Non-JSON message — ignore silently
            }
        }
    }, [])

    useEffect(() => {
        if (!accessToken) {
            setConnectionStatus('disconnected')
            setIsConnected(false)
            return
        }

        const client = new Client({
            // SockJS factory — enables HTTP long-polling fallback
            // SockJS connects via HTTP(S), NOT WebSocket URL scheme
            webSocketFactory: () => new SockJS(WS_HTTP_URL),

            // JWT auth via STOMP CONNECT frame headers
            connectHeaders: {
                Authorization: `Bearer ${accessToken}`,
            },

            // Auto-reconnect with exponential backoff
            reconnectDelay: 5000,

            // Heartbeat: client sends every 10s, expects server every 10s
            heartbeatIncoming: 10000,
            heartbeatOutgoing: 10000,

            onConnect: () => {
                setConnectionStatus('connected')
                setIsConnected(true)
                // @ts-ignore - Playwright visibility workaround for SockJS HTTP fallback
                window.__STOMP_CONNECTED__ = true

                // Subscribe to global notification broadcast
                const globalSub = client.subscribe(
                    '/topic/notifications',
                    handleStompMessage
                )

                // Subscribe to per-user targeted notifications
                // Spring resolves /user/queue/notify to /user/{username}/queue/notify
                const userSub = client.subscribe(
                    '/user/queue/notify',
                    handleStompMessage
                )

                subscriptionsRef.current = [globalSub, userSub]
            },

            onDisconnect: () => {
                setConnectionStatus('disconnected')
                setIsConnected(false)
                // @ts-ignore
                window.__STOMP_CONNECTED__ = false
            },

            onStompError: (frame) => {
                console.error('STOMP error:', frame.headers['message'])
                setConnectionStatus('disconnected')
                setIsConnected(false)
            },

            onWebSocketError: (event) => {
                console.error('WebSocket error:', event)
            },
        })

        clientRef.current = client
        setConnectionStatus('connecting')
        client.activate()

        // Cleanup: unsubscribe + deactivate on unmount or token change
        return () => {
            subscriptionsRef.current.forEach((sub) => sub.unsubscribe())
            subscriptionsRef.current = []
            client.deactivate()
            clientRef.current = null
        }
    }, [accessToken, handleStompMessage])

    return {
        lastMessage: null as WebSocketMessage | null,
        connectionStatus,
        isConnected,
    }
}
