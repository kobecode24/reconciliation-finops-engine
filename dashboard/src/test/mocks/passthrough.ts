/**
 * MSW Passthrough Utility — Gradual Backend Migration
 *
 * Document 6 Q1: Use req.passthrough() to forward specific endpoints
 * to the real backend while keeping others mocked.
 *
 * Usage:
 * 1. Set VITE_PASSTHROUGH_ENDPOINTS=batches,audit in .env
 * 2. Import passthroughHandlers into server.ts
 * 3. Requests to those endpoints bypass MSW and hit the real backend
 *
 * This enables incremental transition from MSW → real backend
 * without disabling MSW globally (which would break other services).
 */
import { http, passthrough } from 'msw'

const PASSTHROUGH_ENV = import.meta.env?.VITE_PASSTHROUGH_ENDPOINTS ?? ''
const passthroughEndpoints: string[] = PASSTHROUGH_ENV
    .split(',')
    .map((s: string) => s.trim())
    .filter(Boolean)

/**
 * Generates MSW handlers that forward requests to the real backend.
 * Place these BEFORE the mock handlers in setupServer() to take priority.
 *
 * Example: VITE_PASSTHROUGH_ENDPOINTS=batches
 * → All requests to /api/v1/batches/* bypass MSW
 */
export const passthroughHandlers = passthroughEndpoints.map((endpoint) =>
    http.all(`/api/v1/${endpoint}/*`, () => passthrough()),
)
