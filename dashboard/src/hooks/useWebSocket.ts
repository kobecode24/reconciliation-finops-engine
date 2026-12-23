import { Client } from '@stomp/stompjs'
import SockJS from 'sockjs-client'
import { useEffect, useRef, useState } from 'react'
import type { NotificationMessage } from '@/api/types'
import { WS_HTTP_URL } from '@/lib/constants'
import { useAuth } from './useAuth'

/**
 * Receives the notifications of the user's organization. The token is sent in the CONNECT frame,
 * because browsers cannot add headers to a WebSocket, and a token in the URL would end up in logs.
 *
 * Used once, in the header, which is on every page.
 */
export function useNotifications(onMessage: (message: NotificationMessage) => void) {
    const { accessToken, tenant } = useAuth()
    const handler = useRef(onMessage)
    useEffect(() => { handler.current = onMessage })
    const [isConnected, setIsConnected] = useState(false)

    useEffect(() => {
        if (!accessToken || !tenant) return
        const client = new Client({
            webSocketFactory: () => new SockJS(WS_HTTP_URL),
            connectHeaders: { Authorization: `Bearer ${accessToken}` },
            reconnectDelay: 5_000,
            onConnect: () => {
                setIsConnected(true)
                client.subscribe(`/topic/tenants/${tenant}`, (frame) =>
                    handler.current(JSON.parse(frame.body) as NotificationMessage))
            },
            onWebSocketClose: () => setIsConnected(false),
        })
        client.activate()
        return () => { void client.deactivate() }
    }, [accessToken, tenant])

    return isConnected
}
