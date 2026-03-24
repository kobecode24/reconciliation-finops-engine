/**
 * Diagnostic: dump exactly what the browser sees when auth storageState is loaded
 * Run: npx playwright test e2e/debug-auth.ts --project=chromium-admin --reporter=line
 */
import { test } from '@playwright/test'

test('DEBUG: what does the browser see with admin storageState?', async ({ page }) => {
    // Before navigation — dump localStorage
    await page.goto('/')

    // Give react-oidc-context time to hydrate (it's async)
    await page.waitForTimeout(3000)

    const pageTitle = await page.title()
    const pageContent = await page.textContent('body')
    const lsKeys = await page.evaluate(() => Object.keys(localStorage))
    const oidcKey = await page.evaluate(() => {
        const key = Object.keys(localStorage).find(k => k.startsWith('oidc.user'))
        if (!key) return 'NO OIDC KEY FOUND'
        try {
            const val = JSON.parse(localStorage.getItem(key)!)
            return {
                key,
                expires_at: val.expires_at,
                now: Math.floor(Date.now() / 1000),
                expired: val.expires_at < Math.floor(Date.now() / 1000),
                has_access_token: !!val.access_token,
                has_profile: !!val.profile,
                profile_sub: val.profile?.sub,
                realm_access: val.profile?.realm_access,
            }
        } catch { return 'PARSE ERROR' }
    })

    console.log('=== PAGE TITLE ===', pageTitle)
    console.log('=== PAGE TEXT (first 300 chars) ===', pageContent?.slice(0, 300))
    console.log('=== LOCALSTORAGE KEYS ===', lsKeys)
    console.log('=== OIDC KEY DEBUG ===', JSON.stringify(oidcKey, null, 2))

    // What is rendered at the root?
    const hasSignIn = await page.locator('text=/sign in/i').count()
    const hasDashboard = await page.locator('text=/dashboard/i').count()
    console.log('Has "Sign in" text:', hasSignIn)
    console.log('Has "Dashboard" text:', hasDashboard)
})
