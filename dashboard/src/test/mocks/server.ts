/**
 * MSW Server — Node.js environment (Vitest)
 *
 * Combines REST + WebSocket handlers into a single mock server.
 * Started/stopped in vitest.setup.ts with onUnhandledRequest: 'error'.
 */
import { setupServer } from 'msw/node'
import { restHandlers } from './handlers'
import { wsHandlers } from './ws-handlers'

export const server = setupServer(...restHandlers, ...wsHandlers)
