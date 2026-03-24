/**
 * RBAC E2E — Role-Based Access Control (chromium-analyst only)
 *
 * NAVIGATION PATTERN:
 *   - Routes in analyst sidebar (Dashboard, Upload Batch, Reconciliation):
 *     Use getByRole('link') click for in-app navigation
 *   - Routes NOT in analyst sidebar (/audit requires ADMIN or AUDITOR):
 *     Use page.goto() with re-hydration wait (RoleGuard shows fallback after isLoading)
 *
 * waitForAuth REQUIRES 'Sign in with Keycloak' to be HIDDEN — not just 'Dashboard'
 * text present. The login page subtitle contains "dashboard" (lowercase) which was
 * causing a false positive when using getByText('Dashboard').
 */
import { test, expect } from './fixtures'

test.describe('RBAC — Analyst Restrictions', () => {
    test('analyst can access the dashboard', async ({ hydratedPage: page }) => {
        // DashboardPage heading visible — analyst has access to /
        await expect(page.getByRole('heading').first()).toBeVisible()
    })

    test('analyst can access batch upload page', async ({ hydratedPage: page }) => {
        // Scope to aside — strict mode: dashboard main also has 'Upload Batch' hero link
        await page.locator('aside').getByRole('link', { name: /upload batch/i }).click()
        await expect(page.getByRole('heading', { name: /upload batch/i })).toBeVisible({ timeout: 10_000 })
        await expect(page.getByText(/drag & drop/i)).toBeVisible({ timeout: 10_000 })
    })

    test('analyst cannot access admin audit log content', async ({ workerContext }) => {
        // Need to test raw URL access to /audit, avoiding the hydrated application shell routing
        const page = await workerContext.newPage()
        await page.goto('/audit')

        // deterministic marker establishes login sequence concluded
        await page.waitForSelector('body[data-hydration-state="complete"]', {
            state: 'attached', timeout: 15_000
        })

        // AuditLogPage RoleGuard fallback: <h2>Access Denied</h2>
        await expect(
            page.getByRole('heading', { name: /access denied/i })
        ).toBeVisible({ timeout: 10_000 })
    })
})
