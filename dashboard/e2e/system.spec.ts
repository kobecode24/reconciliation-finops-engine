import axe from 'axe-core'
import { expect, test, type Page } from '@playwright/test'
import { login } from './login'

/** Asks the API with the token of the page, through the entry like every browser. */
const ask = (page: Page, path: string) => page.evaluate(async (address) => {
    const key = Object.keys(localStorage).find((name) => name.startsWith('oidc.user:'))!
    const response = await fetch(address, { headers: { Authorization: `Bearer ${JSON.parse(localStorage.getItem(key)!).access_token}` } })
    return { status: response.status, body: await response.text() }
}, `/api/v1${path}`)

/** A new system is empty, like the one of the pipeline. Then the demo data of the dashboard is what these tests look at. */
test.beforeAll(async ({ browser }) => {
    const page = await login(browser, 'maker')
    const newest = async () => JSON.parse((await ask(page, '/runs')).body).content[0]?.status
    if (!await newest()) {
        await page.getByRole('button', { name: 'Demo data' }).click()
        await page.getByRole('button', { name: 'Create' }).click()
    }
    await expect.poll(newest, { timeout: 60_000 }).toMatch(/COMPLETED|AWAITING_REVIEW|SIGNED_OFF/)
    await page.context().close()
})

test('one organization sees nothing of another one, and only the operator sees totals', async ({ browser }) => {
    // One after the other: the public demo limits the requests of one address
    const acme = await login(browser, 'maker')
    const globex = await login(browser, 'globex-maker')
    const operator = await login(browser, 'operator')
    const admin = await login(browser, 'admin')
    const run = JSON.parse((await ask(acme, '/runs')).body).content[0].id
    expect((await ask(acme, `/runs/${run}/timeline`)).status).toBe(200)
    expect((await ask(globex, `/runs/${run}/timeline`)).status).toBe(404)

    const files = async (page: Page) => JSON.parse((await ask(page, '/system')).body).path.find((step: { step: string }) => step.step === 'STORAGE').total.value
    const own = async (page: Page) => JSON.parse((await ask(page, '/batches?size=1')).body).page.totalElements
    expect(await files(acme)).toBe(await own(acme))
    expect(await files(globex)).toBe(await own(globex))

    for (const member of [acme, globex, admin]) expect((await ask(member, '/platform')).status).toBe(403)
    expect((await ask(operator, '/platform')).status).toBe(200)
    for (const path of ['/system', '/runs', '/breaks', `/runs/${run}/timeline`]) expect((await ask(operator, path)).status, path).toBe(403)
    // The menu offers nothing that would only answer with an error
    await expect(operator.getByRole('navigation').getByRole('link')).toHaveText(['System'])
})

test('a reconciliation shows its timeline', async ({ browser }) => {
    const page = await login(browser, 'maker')
    await page.getByRole('navigation').getByRole('link', { name: 'Reconciliations' }).click()
    await page.getByRole('main').getByRole('listitem').last().getByRole('link').click()
    const timeline = page.getByRole('region', { name: /Timeline/ })
    await expect(timeline.getByText('Matching with the rules')).toBeVisible()
    await expect(timeline.getByText(/^Took/).first()).toBeVisible()
})

for (const colorScheme of ['light', 'dark'] as const) {
    test(`every page can be used on a phone and has no accessibility errors, ${colorScheme}`, async ({ browser }) => {
        const page = await login(browser, 'admin', { viewport: { width: 360, height: 740 }, colorScheme })
        const run = JSON.parse((await ask(page, '/runs')).body).content[0].id
        for (const path of ['/', '/runs', '/runs/new', `/runs/${run}`, '/review', '/breaks', '/files', '/rules', '/history', '/audit', '/system']) {
            await page.goto(path)
            await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
            await expect(page.getByRole('status', { name: 'Loading' })).toHaveCount(0)
            // The page scrolls inside of main, so main has to be asked and not the window
            const tooWide = await page.getByRole('main').evaluate((main) => Math.max(main.scrollWidth - main.clientWidth, main.getBoundingClientRect().right - innerWidth))
            expect(tooWide, path).toBeLessThanOrEqual(0)
            await page.evaluate(axe.source)
            const errors = await page.evaluate(async () => (await (window as unknown as { axe: typeof axe }).axe.run(document)).violations.map((error) => `${error.id} ${error.nodes[0].target}`))
            expect(errors, path).toEqual([])
        }
    })
}

test('works with the keyboard alone', async ({ browser }) => {
    const page = await login(browser, 'maker')
    await page.reload()
    await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible()
    await page.keyboard.press('Tab')
    await expect(page.getByRole('link', { name: 'Skip to the content' })).toBeFocused()
    await page.getByRole('button', { name: 'Notifications' }).focus()
    await page.keyboard.press('Enter')
    await expect(page.getByRole('heading', { name: 'Notifications' })).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(page.getByRole('heading', { name: 'Notifications' })).toBeHidden()
    await expect(page.getByRole('button', { name: 'Notifications' })).toBeFocused()

    await page.getByRole('button', { name: 'Demo data' }).focus()
    await page.keyboard.press('Enter')
    await expect(page.getByRole('dialog')).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(page.getByRole('dialog')).toBeHidden()
    await expect(page.getByRole('button', { name: 'Demo data' })).toBeFocused()
})

test('after a release a page whose file is gone loads everything again, once', async ({ browser }) => {
    const page = await login(browser, 'maker')
    const link = (name: string) => page.getByRole('navigation').getByRole('link', { name, exact: true })
    let asked = 0
    // The web server has only the files of the new version
    const missing = await page.request.get('/assets/RunsPage-old.js')
    expect(missing.status()).toBe(404)
    await page.route('**/assets/RunsPage-*.js', (route) => (asked++ ? route.continue() : route.fulfill({ status: 404 })))
    await link('Reconciliations').click()
    await expect(page.getByRole('heading', { name: 'Reconciliations', level: 1 })).toBeVisible()
    expect(asked).toBe(2)

    // It does not go round for ever if that does not help
    await page.route('**/assets/FilesPage-*.js', (route) => route.fulfill({ status: 429 }))
    await link('Files').click()
    await expect(page.getByRole('heading', { name: 'This page could not be loaded' })).toBeVisible()
    await page.unroute('**/assets/FilesPage-*.js')
    await page.getByRole('button', { name: 'Load again' }).click()
    await expect(page.getByRole('heading', { name: 'Files', level: 1 })).toBeVisible()
})
