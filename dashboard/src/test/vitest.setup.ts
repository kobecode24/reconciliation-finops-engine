/**
 * Vitest Global Setup
 *
 * - Extends matchers with @testing-library/jest-dom (toBeInTheDocument, etc.)
 * - Starts MSW server with onUnhandledRequest: 'error'
 *   → Any unmocked HTTP/WS request INSTANTLY fails the test (Document 4 §2)
 * - Resets handlers between tests for isolation
 */
import '@testing-library/jest-dom/vitest'
import { server } from './mocks/server'
import { beforeAll, afterEach, afterAll } from 'vitest'

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())
