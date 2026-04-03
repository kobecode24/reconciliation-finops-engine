/**
 * Reconciliation Flow E2E — Full Reconciliation Results Pipeline
 *
 * Tests the end-user reconciliation analysis workflow:
 *   Navigate to Reconciliation → Select batch → View table → Click row →
 *   Open discrepancy panel → Export CSV
 *
 * PREREQUISITES:
 *   - At least one COMPLETED batch must exist (upload-flow.spec.ts creates one)
 *   - Full stack running via docker-compose
 *
 * NAVIGATION: Uses in-app sidebar links — never page.goto() for authenticated routes.
 * SELECTORS: User-facing text/roles only — no CSS selectors or data-testid.
 */
import { test, expect } from './fixtures'

async function clickSidebarLink(page: import('@playwright/test').Page, href: string) {
    const link = page.locator(`aside a[href="${href}"]`)
    await link.waitFor({ state: 'visible', timeout: 15_000 })
    await link.click({ force: true })
}

test.describe('Reconciliation Flow', () => {
    test.beforeEach(async ({ hydratedPage: page }) => {
        // Navigate to Reconciliation page via sidebar
        await clickSidebarLink(page, '/reconciliation')
        await expect(
            page.getByRole('heading', { name: 'Reconciliation Results' })
        ).toBeVisible({ timeout: 10_000 })
    })

    test('displays batch selector and empty state initially', async ({ hydratedPage: page }) => {
        // Batch dropdown should be visible
        await expect(page.locator('select')).toBeVisible()

        // Empty state message when no batch is selected
        await expect(page.getByText(/select a completed batch/i)).toBeVisible()
    })

    test('loads transaction table after selecting a batch', async ({ hydratedPage: page }) => {
        // Extend timeout for API fetch
        test.setTimeout(45_000)

        const select = page.locator('select')
        await expect(select).toBeVisible()

        // Wait for batch options to load from API
        await page.waitForFunction(
            () => document.querySelectorAll('select option').length > 1,
            { timeout: 15_000 }
        )

        // Select the first available batch
        const options = await select.locator('option').all()
        if (options.length <= 1) {
            test.skip(true, 'No completed batches available — run upload-flow.spec.ts first')
            return
        }
        const firstBatchValue = await options[1].getAttribute('value')
        if (!firstBatchValue) return

        // Select batch and wait for transaction data
        const txResponse = page.waitForResponse(
            (r) => r.url().includes('/transactions') && r.status() === 200
        )
        await select.selectOption(firstBatchValue)
        await txResponse

        // Table should render with transaction rows
        await expect(page.locator('table')).toBeVisible({ timeout: 10_000 })
    })

    test('opens discrepancy panel when clicking a DISCREPANCY row', async ({ hydratedPage: page }) => {
        test.setTimeout(45_000)

        const select = page.locator('select')
        await page.waitForFunction(
            () => document.querySelectorAll('select option').length > 1,
            { timeout: 15_000 }
        )
        const options = await select.locator('option').all()
        if (options.length <= 1) {
            test.skip(true, 'No completed batches available')
            return
        }
        const firstBatchValue = await options[1].getAttribute('value')
        if (!firstBatchValue) return

        await select.selectOption(firstBatchValue)
        await page.waitForResponse((r) => r.url().includes('/transactions') && r.status() === 200)

        // Look for a DISCREPANCY status badge in the table
        const discrepancyBadge = page.getByText('DISCREPANCY').first()
        const hasDiscrepancy = await discrepancyBadge.isVisible({ timeout: 5_000 }).catch(() => false)

        if (!hasDiscrepancy) {
            test.skip(true, 'No discrepancy rows in current batch data')
            return
        }

        // Click the row containing the discrepancy
        await discrepancyBadge.locator('..').locator('..').click()

        // Discrepancy panel should appear with source/matched comparison
        await expect(page.getByText(/source record/i)).toBeVisible({ timeout: 5_000 })
    })

    test('exports CSV when Export button is clicked', async ({ hydratedPage: page }) => {
        test.setTimeout(45_000)

        const select = page.locator('select')
        await page.waitForFunction(
            () => document.querySelectorAll('select option').length > 1,
            { timeout: 15_000 }
        )
        const options = await select.locator('option').all()
        if (options.length <= 1) {
            test.skip(true, 'No completed batches available')
            return
        }
        await select.selectOption(await options[1].getAttribute('value') ?? '')

        await page.waitForResponse((r) => r.url().includes('/transactions') && r.status() === 200)

        // Click Export CSV button
        const exportBtn = page.getByRole('button', { name: /export csv/i })
        await expect(exportBtn).toBeVisible({ timeout: 10_000 })

        // Intercept download event
        const downloadPromise = page.waitForEvent('download', { timeout: 15_000 })
        await exportBtn.click()

        const download = await downloadPromise
        expect(download.suggestedFilename()).toMatch(/\.csv$/i)
    })
})
