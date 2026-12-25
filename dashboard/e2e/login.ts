import { expect, type Browser, type BrowserContextOptions, type Page } from '@playwright/test'

/** Logs in through Keycloak like a person does, in a browser session of its own. */
export async function login(browser: Browser, name: string, options: BrowserContextOptions = {}): Promise<Page> {
    const page = await (await browser.newContext(options)).newPage()
    await page.goto('/')
    await page.getByRole('button', { name: 'Sign in with Keycloak' }).click()
    await page.locator('#username').fill(name)
    await page.locator('#kc-login').click()
    await page.locator('#password').fill(`${name}123`)
    await page.locator('#kc-login').click()
    await expect(page.getByRole('heading', { name: name === 'operator' ? 'System' : 'Dashboard', exact: true })).toBeVisible()
    return page
}
