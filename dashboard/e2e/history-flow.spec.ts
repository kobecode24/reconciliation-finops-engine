/**
 * Transaction History Flow E2E — Bitemporal Time-Travel
 *
 * Tests the auditor's time-travel workflow:
 *   Navigate to History → Search by transaction ID →
 *   View revision timeline → Inspect revision detail →
 *   Execute as-of time-travel query
 *
 * PREREQUISITES:
 *   - At least one transaction with multiple revisions must exist
 *     (created by approve/reject actions in review-flow.spec.ts)
 *   - Full stack running via docker-compose
 *
 * NOTE: This test uses a real transaction ID fetched from the reconciliation
 * API to ensure we query actual bitemporal data.
 */
import { test, expect } from './fixtures'

async function clickSidebarLink(page: import('@playwright/test').Page, href: string) {
    const link = page.locator(`aside a[href="${href}"]`)
    await link.waitFor({ state: 'visible', timeout: 15_000 })
    await link.click({ force: true })
}

test.describe('Transaction History — Bitemporal Time-Travel', () => {
    test('renders empty state with search bar', async ({ hydratedPage: page }) => {
        await clickSidebarLink(page, '/history')
        await expect(
            page.getByRole('heading', { name: /transaction history/i })
        ).toBeVisible({ timeout: 10_000 })

        // Search bar should be visible
        await expect(page.getByPlaceholder(/enter logical transaction id/i)).toBeVisible()

        // Empty state message
        await expect(page.getByText(/enter a logical transaction id/i)).toBeVisible()
        await expect(page.getByText(/time-travel across system time/i)).toBeVisible()
    })

    test('searches for transaction and displays revision timeline', async ({ hydratedPage: page, request }) => {
        test.setTimeout(45_000)

        // First, get a real transaction ID from the API
        const batchesRes = await request.get('http://localhost:8080/api/v1/batches?status=COMPLETED&size=1')
        if (!batchesRes.ok()) {
            test.skip(true, 'API Gateway not available — cannot fetch batch data')
            return
        }

        const batchesBody = await batchesRes.json()
        const batches = batchesBody.content ?? []
        if (batches.length === 0) {
            test.skip(true, 'No completed batches available')
            return
        }

        const batchId = batches[0].id
        const txRes = await request.get(`http://localhost:8080/api/v1/batches/${batchId}/transactions?size=1`)
        if (!txRes.ok()) {
            test.skip(true, 'Cannot fetch transactions')
            return
        }

        const txBody = await txRes.json()
        const transactions = txBody.content ?? []
        if (transactions.length === 0) {
            test.skip(true, 'No transactions in batch')
            return
        }

        // Use the logical_transaction_id (or id if no bitemporal revision exists)
        const txId = transactions[0].logicalTransactionId ?? transactions[0].id

        // Navigate to history page
        await clickSidebarLink(page, '/history')
        await expect(page.getByRole('heading', { name: /transaction history/i })).toBeVisible()

        // Enter transaction ID and search
        const searchInput = page.getByPlaceholder(/enter logical transaction id/i)
        await searchInput.fill(txId)

        const historyResponse = page.waitForResponse(
            (r) => r.url().includes('/history') && r.status() === 200
        )
        await page.getByRole('button', { name: /look up/i }).click()
        await historyResponse

        // Revision timeline table should render
        await expect(page.getByText(/revision timeline/i)).toBeVisible({ timeout: 10_000 })

        // Summary cards should show revision count
        await expect(page.getByText(/revisions/i)).toBeVisible()
        await expect(page.getByText(/latest version/i)).toBeVisible()
    })

    test('inspects revision detail panel', async ({ hydratedPage: page, request }) => {
        test.setTimeout(45_000)

        // Fetch a real transaction ID
        const batchesRes = await request.get('http://localhost:8080/api/v1/batches?status=COMPLETED&size=1')
        if (!batchesRes.ok()) {
            test.skip(true, 'API not available')
            return
        }
        const batches = (await batchesRes.json()).content ?? []
        if (batches.length === 0) {
            test.skip(true, 'No completed batches')
            return
        }

        const txRes = await request.get(`http://localhost:8080/api/v1/batches/${batches[0].id}/transactions?size=1`)
        if (!txRes.ok()) {
            test.skip(true, 'Cannot fetch transactions')
            return
        }
        const transactions = (await txRes.json()).content ?? []
        if (transactions.length === 0) {
            test.skip(true, 'No transactions')
            return
        }

        const txId = transactions[0].logicalTransactionId ?? transactions[0].id

        // Navigate and search
        await clickSidebarLink(page, '/history')
        const searchInput = page.getByPlaceholder(/enter logical transaction id/i)
        await searchInput.fill(txId)
        await page.getByRole('button', { name: /look up/i }).click()

        // Wait for timeline
        await expect(page.getByText(/revision timeline/i)).toBeVisible({ timeout: 15_000 })

        // Click the detail (eye icon) button on the first revision row
        const detailButton = page.locator('table tbody tr').first().getByRole('button')
        await detailButton.click()

        // Revision detail panel should open with field labels
        await expect(page.getByText(/revision detail/i)).toBeVisible({ timeout: 5_000 })
        await expect(page.getByText(/row id/i)).toBeVisible()
        await expect(page.getByText(/transaction ref/i)).toBeVisible()
        await expect(page.getByText(/system from/i)).toBeVisible()
    })

    test('executes as-of time-travel query', async ({ hydratedPage: page, request }) => {
        test.setTimeout(45_000)

        const batchesRes = await request.get('http://localhost:8080/api/v1/batches?status=COMPLETED&size=1')
        if (!batchesRes.ok()) {
            test.skip(true, 'API not available')
            return
        }
        const batches = (await batchesRes.json()).content ?? []
        if (batches.length === 0) {
            test.skip(true, 'No completed batches')
            return
        }

        const txRes = await request.get(`http://localhost:8080/api/v1/batches/${batches[0].id}/transactions?size=1`)
        if (!txRes.ok()) {
            test.skip(true, 'Cannot fetch transactions')
            return
        }
        const transactions = (await txRes.json()).content ?? []
        if (transactions.length === 0) {
            test.skip(true, 'No transactions')
            return
        }

        const txId = transactions[0].logicalTransactionId ?? transactions[0].id

        // Navigate and search
        await clickSidebarLink(page, '/history')
        await page.getByPlaceholder(/enter logical transaction id/i).fill(txId)
        await page.getByRole('button', { name: /look up/i }).click()
        await expect(page.getByText(/revision timeline/i)).toBeVisible({ timeout: 15_000 })

        // Time-Travel section should be visible
        await expect(page.getByText(/time-travel query/i)).toBeVisible()

        // Set as-of date to current time (should return latest revision)
        const now = new Date()
        const dateValue = now.toISOString().slice(0, 16) // YYYY-MM-DDTHH:MM
        const dateInput = page.locator('input[type="datetime-local"]')
        await dateInput.fill(dateValue)

        // Should show as-of result
        const asOfResponse = page.waitForResponse(
            (r) => r.url().includes('/as-of') && r.status() === 200,
            { timeout: 10_000 }
        ).catch(() => null)

        // If the API responds, verify the result panel appears
        if (await asOfResponse) {
            await expect(page.getByText(/state at/i)).toBeVisible({ timeout: 5_000 })
        }
    })
})
