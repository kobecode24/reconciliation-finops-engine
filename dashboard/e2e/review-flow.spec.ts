/**
 * AI Review Flow E2E — Human-in-the-Loop Approval Pipeline
 *
 * Tests the SOX 404 compliance review workflow:
 *   Navigate to Review → View pending items → Open review modal →
 *   Approve transaction → Reject with rationale → Bulk approve
 *
 * PREREQUISITES:
 *   - AI-suggested matches must exist (requires a completed reconciliation batch)
 *   - Full stack running via docker-compose
 *
 * CRITICAL: Review mutations are REAL — they modify database state.
 * Each test run approves/rejects real transactions.
 */
import { test, expect } from './fixtures'

async function clickSidebarLink(page: import('@playwright/test').Page, href: string) {
    const link = page.locator(`aside a[href="${href}"]`)
    await link.waitFor({ state: 'visible', timeout: 15_000 })
    await link.click({ force: true })
}

test.describe('AI Review Flow — HITL Compliance', () => {
    test.beforeEach(async ({ hydratedPage: page }) => {
        await clickSidebarLink(page, '/review')
        await expect(
            page.getByRole('heading', { name: /ai review queue/i })
        ).toBeVisible({ timeout: 10_000 })
    })

    test('displays review queue with stats cards', async ({ hydratedPage: page }) => {
        // Stats cards should be visible
        await expect(page.getByText(/pending review/i)).toBeVisible()
        await expect(page.getByText(/high confidence/i)).toBeVisible()
        await expect(page.getByText(/low confidence/i)).toBeVisible()
    })

    test('opens review modal when clicking a transaction row', async ({ hydratedPage: page }) => {
        test.setTimeout(30_000)

        // Wait for review items to load
        const table = page.locator('table')
        const hasItems = await table.isVisible({ timeout: 10_000 }).catch(() => false)

        if (!hasItems) {
            // Check for empty state
            const emptyState = page.getByText(/no transactions pending review/i)
            const isEmpty = await emptyState.isVisible({ timeout: 3_000 }).catch(() => false)
            test.skip(isEmpty, 'No pending reviews — queue is empty')
            return
        }

        // Click the first transaction row
        const firstRow = table.locator('tbody tr').first()
        await firstRow.click()

        // Review modal should open with transaction details
        await expect(
            page.getByRole('heading', { name: /review transaction/i })
        ).toBeVisible({ timeout: 5_000 })

        // Rationale textarea should be visible
        await expect(page.getByPlaceholder(/explain your decision/i)).toBeVisible()

        // Approve and Reject buttons should be present
        await expect(page.getByRole('button', { name: /approve/i })).toBeVisible()
        await expect(page.getByRole('button', { name: /reject/i })).toBeVisible()
    })

    test('approves a transaction with default rationale', async ({ hydratedPage: page }) => {
        test.setTimeout(30_000)

        const table = page.locator('table')
        const hasItems = await table.isVisible({ timeout: 10_000 }).catch(() => false)
        if (!hasItems) {
            test.skip(true, 'No pending reviews')
            return
        }

        // Count items before
        const countBefore = await table.locator('tbody tr').count()
        if (countBefore === 0) {
            test.skip(true, 'No pending reviews')
            return
        }

        // Click first row to open modal
        await table.locator('tbody tr').first().click()
        await expect(page.getByRole('heading', { name: /review transaction/i })).toBeVisible()

        // Click Approve (uses default rationale)
        const approveResponse = page.waitForResponse(
            (r) => r.url().includes('/review/approve') && [200, 201, 204].includes(r.status())
        )
        await page.getByRole('button', { name: /approve/i }).click()
        await approveResponse

        // Modal should close after successful approval
        await expect(page.getByRole('heading', { name: /review transaction/i })).not.toBeVisible({
            timeout: 5_000,
        })
    })

    test('rejects a transaction requiring rationale', async ({ hydratedPage: page }) => {
        test.setTimeout(30_000)

        const table = page.locator('table')
        const hasItems = await table.isVisible({ timeout: 10_000 }).catch(() => false)
        if (!hasItems) {
            test.skip(true, 'No pending reviews')
            return
        }
        if ((await table.locator('tbody tr').count()) === 0) {
            test.skip(true, 'No pending reviews')
            return
        }

        // Click first row to open modal
        await table.locator('tbody tr').first().click()
        await expect(page.getByRole('heading', { name: /review transaction/i })).toBeVisible()

        // Attempt reject WITHOUT rationale — should show alert
        page.once('dialog', (dialog) => dialog.accept())
        await page.getByRole('button', { name: /reject/i }).click()

        // Fill rationale and reject
        const rationaleInput = page.getByPlaceholder(/explain your decision/i)
        await rationaleInput.fill('E2E test rejection — insufficient documentation for counterparty match')

        const rejectResponse = page.waitForResponse(
            (r) => r.url().includes('/review/reject') && [200, 201, 204].includes(r.status())
        )
        await page.getByRole('button', { name: /reject/i }).click()
        await rejectResponse

        // Modal should close
        await expect(page.getByRole('heading', { name: /review transaction/i })).not.toBeVisible({
            timeout: 5_000,
        })
    })

    test('opens bulk approve modal and submits', async ({ hydratedPage: page }) => {
        test.setTimeout(30_000)

        // Click Bulk Approve button
        const bulkBtn = page.getByRole('button', { name: /bulk approve/i })
        const isEnabled = await bulkBtn.isEnabled({ timeout: 5_000 }).catch(() => false)
        if (!isEnabled) {
            test.skip(true, 'Bulk approve button disabled — no pending reviews')
            return
        }

        await bulkBtn.click()

        // Bulk modal should open
        await expect(page.getByRole('heading', { name: /bulk approve/i })).toBeVisible()

        // Slider for confidence threshold should be visible
        await expect(page.getByText(/minimum confidence/i)).toBeVisible()

        // Fill rationale and submit
        const bulkRationale = page.getByPlaceholder(/high-confidence/i)
        await bulkRationale.fill('E2E bulk approval — AI confidence ≥95% verified')

        // Accept the confirmation alert
        page.once('dialog', (dialog) => dialog.accept())

        await page.getByRole('button', { name: /bulk approve/i }).last().click()

        // Modal should close after bulk operation
        await expect(page.getByRole('heading', { name: /bulk approve/i })).not.toBeVisible({
            timeout: 10_000,
        })
    })
})
