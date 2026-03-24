/**
 * MSW Browser Worker — Only imported when VITE_ENABLE_MSW=true
 *
 * This file is dynamically imported by main.tsx ONLY in development
 * with mocking enabled. It is NEVER loaded during:
 * - Playwright E2E tests (real Docker backend)
 * - Production builds (tree-shaken by Vite)
 */
import { setupWorker } from 'msw/browser'
import { restHandlers } from './handlers'

export const worker = setupWorker(...restHandlers)

