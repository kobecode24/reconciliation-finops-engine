/**
 * MSW v2 WebSocket Handlers
 *
 * Uses MSW's native ws.link() API for WebSocket interception.
 * Exported `realtimeLink` allows tests to programmatically emit events.
 *
 * ── MSW WebSocket API Semantics (Document 4 §5) ──
 *
 * | Goal                  | API                                    | Pattern     |
 * |-----------------------|----------------------------------------|-------------|
 * | Send to ONE client    | client.send(payload)                   | Unicast     |
 * | Send to ALL clients   | realtimeLink.broadcast(payload)        | Broadcast   |
 * | Track MSW internals   | server.events.on(...)                  | Internal    |
 *
 * IMPORTANT: Use event.stopPropagation() in per-test overrides to
 * prevent duplicate messages from the global handler.
 */
import { ws } from 'msw'

// WebSocket link matching the backend notification service endpoint
export const realtimeLink = ws.link('ws://localhost:8082/ws')

export const wsHandlers = [
    realtimeLink.addEventListener('connection', ({ client }) => {
        // Handle client → server messages (e.g., PING heartbeats)
        client.addEventListener('message', (event) => {
            try {
                const data = JSON.parse(event.data as string)
                if (data.type === 'PING') {
                    client.send('PONG')
                }
            } catch {
                // Non-JSON message, ignore
            }
        })
    }),
]
