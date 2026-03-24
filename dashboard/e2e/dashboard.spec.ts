/**
 * Dashboard E2E — Full Flow Tests (chromium-admin)
 *
 * AUTH HYDRATION PATTERN:
 *   1. page.goto('/') — oidc-client-ts reads storageState from localStorage
 *   2. waitForAuth() — waits for login screen to disappear AND sidebar to appear
 *   3. In-app navigation via getByRole('link') — preserves React + auth context
 *
 * WAIT-FOR-AUTH NOTE:
 *   DO NOT use getByText('Dashboard') — the login screen subtitle contains
 *   "access the dashboard" which causes a false positive match.
 *   Instead wait for 'Sign in with Keycloak' to become HIDDEN (login screen gone)
 *   THEN confirm the authenticated shell: sidebar <aside> becomes visible.
 */
import { test, expect } from './fixtures'

/**
 * Click a sidebar NavLink using regex — resilient to SVG accessible-name injection.
 * Using / pattern / i avoids exact: true failures when Lucide icons add aria text.
 */
async function clickSidebarLink(page: import('@playwright/test').Page, href: string) {
    // Scope to <aside> to avoid matching hero CTAs in <main> with the same link text.
    // Use exact href matching for 100% resilience against collapsed-icon text-squashing issues.
    const link = page.locator(`aside a[href="${href}"]`)
    await link.waitFor({ state: 'visible', timeout: 15_000 })
    await link.click({ force: true }) // Bypass SVG pointer interception
}

test.describe('Dashboard Flow', () => {
    test('dashboard page loads with KPI stats', async ({ hydratedPage: page }) => {
        // KPI cards are fetched via /api proxy → API Gateway :8080
        // Bearer token is now read from localStorage (api.ts fix)
        await expect(page.getByText(/total batches/i)).toBeVisible({ timeout: 15_000 })
        await expect(page.getByText(/match rate/i)).toBeVisible({ timeout: 15_000 })
    })

    test('sidebar navigation to upload page', async ({ hydratedPage: page }) => {
        await clickSidebarLink(page, '/upload')
        await expect(page.getByRole('heading', { name: /upload batch/i })).toBeVisible({ timeout: 10_000 })
    })

    test('sidebar navigation to reconciliation page', async ({ hydratedPage: page }) => {
        await clickSidebarLink(page, '/reconciliation')
        // Use exact heading text — /reconciliation/i also matches app title 'FinOps Reconciliation Engine'
        await expect(page.getByRole('heading', { name: 'Reconciliation Results' })).toBeVisible({ timeout: 10_000 })
    })

    test('sidebar navigation to audit log page', async ({ hydratedPage: page }) => {
        await clickSidebarLink(page, '/audit')
        // AuditLogPage h1: "Audit Log" (admin has access via RoleGuard)
        await expect(page.getByRole('heading', { name: /audit log/i })).toBeVisible({ timeout: 10_000 })
    })
})

test.describe('STOMP WebSocket Connection', () => {
    test('establishes STOMP connection via SockJS', async ({ workerContext, request }) => {
        // Soft pre-check: skip gracefully if notification-service is not running
        const serviceUp = await request
            .get('http://localhost:8082/actuator/health', { timeout: 3_000 })
            .then((r) => r.ok())
            .catch(() => false)
        test.skip(!serviceUp, 'notification-service not running on :8082 — start with: mvn spring-boot:run -pl notification-service')

        const page = await workerContext.newPage()
        const wsConnected = new Promise<boolean>((resolve) => {
            page.on('websocket', (ws) => {
                if (ws.url().includes('/ws')) {
                    ws.on('framereceived', (frame) => {
                        const payload =
                            typeof frame.payload === 'string'
                                ? frame.payload
                                : frame.payload.toString()
                        if (payload.includes('CONNECTED')) resolve(true)
                    })
                }
            })
        })

        // STOMP WebSocket requires event listeners active BEFORE hydration initializes routing
        await page.goto('/')
        await page.waitForSelector('body[data-hydration-state="complete"]', {
            state: 'attached',
            timeout: 15_000
        })

        // Use standard Playwright polling to read the exposed connection boolean from the React app.
        // This is immune to both SockJS HTTP fallback protocol hiding and Vite reverse-proxy stripping.
        try {
            const connected = await page.waitForFunction('window.__STOMP_CONNECTED__ === true', {
                timeout: 20_000,
                polling: 500
            })
            expect(connected).toBeTruthy()
        } catch (e) {
            const status = await page.evaluate('window.__STOMP_CONNECTED__');
            throw new Error(`STOMP connection timed out after 20s. __STOMP_CONNECTED__ is ${status}`);
        }
    })
})
