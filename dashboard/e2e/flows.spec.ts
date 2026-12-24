import { expect, test, type Browser, type Page } from '@playwright/test'

/** Logs in through Keycloak like a person does, in a browser session of its own. */
async function login(browser: Browser, name: string): Promise<Page> {
    const page = await (await browser.newContext()).newPage()
    await page.goto('/')
    await page.getByRole('button', { name: 'Sign in with Keycloak' }).click()
    await page.locator('#username').fill(name)
    await page.locator('#kc-login').click()
    await page.locator('#password').fill(`${name}123`)
    await page.locator('#kc-login').click()
    await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible()
    return page
}

const file = (name: string, content: string) => ({ name, mimeType: 'application/octet-stream', buffer: Buffer.from(content) })

const menu = (page: Page, name: string) => page.getByRole('navigation').getByRole('link', { name, exact: true }).click()

test('from two files to a signed report, with two people', async ({ browser }) => {
    const account = `Browser test ${Date.now()}`
    const maker = await login(browser, 'maker')
    await expect(maker.getByText('Live', { exact: true })).toBeVisible()

    await maker.getByRole('link', { name: 'New reconciliation' }).click()
    await maker.getByRole('button', { name: 'New', exact: true }).click()
    await maker.getByLabel('Name').fill(account)
    await maker.getByRole('button', { name: 'Create' }).click()
    const inputs = maker.locator('input[type=file]')
    await expect(inputs).toHaveCount(2)
    await inputs.nth(0).setInputFiles(file('bank.sta', [
        ':20:X', `:25:${account}`, ':28C:1/1', ':60F:C260228EUR1000,00',
        ':61:260302C100,00NTRFINV-1001', ':86:/NAME/Acme/',
        ':61:260306C90,00NTRFINV-1003', ':86:/NAME/Fee Co/',
        ':61:260308C500,00NTRFNONREF', ':86:/NAME/Alpha/',
        ':62F:C260308EUR1690,00', ''].join('\n')))
    await inputs.nth(1).setInputFiles(file('ledger.csv', [
        'reference,date,amount,counterparty', 'INV-1001,2026-03-01,100.00,Acme GmbH',
        'INV-1003,2026-03-05,99.00,Fee Co', `Z${account},2026-01-06,480.00,Omega`, ''].join('\n')))
    await expect(maker.getByText('Imported', { exact: true })).toHaveCount(2)
    await maker.getByLabel('From').fill('2026-03-01')
    await maker.getByLabel('To', { exact: true }).fill('2026-03-31')
    await maker.getByRole('button', { name: 'Start reconciliation' }).click()
    // With a language model on the same machine it takes a while until it has answered
    await expect(maker.getByText('Needs review')).toBeVisible({ timeout: 60_000 })
    const run = maker.url()

    // The rules cannot know that Alpha and Omega are the same company
    for (const name of [/Alpha/, /Omega/]) await maker.getByRole('row', { name }).getByRole('checkbox').check()
    await maker.getByRole('button', { name: 'Match 2 selected' }).click()
    await maker.getByLabel('Why do these belong together?').fill('Alpha was renamed')
    await maker.getByRole('button', { name: 'Propose match' }).click()
    await expect(maker.getByText('2 proposals wait for a second person')).toBeVisible()

    const checker = await login(browser, 'checker')
    await checker.goto(run)
    await checker.getByRole('main').getByRole('link', { name: 'Review', exact: true }).click()
    await checker.getByRole('article', { name: 'By hand' }).getByRole('button', { name: 'Approve' }).click()
    await expect(checker.getByRole('article')).toHaveCount(1)
    await checker.getByRole('button', { name: 'Approve', exact: true }).click()
    await expect(checker.getByText('Nothing is waiting.')).toBeVisible()

    await checker.goto(run)
    await checker.getByRole('button', { name: 'Sign off' }).click()
    await checker.getByRole('dialog').getByRole('button', { name: 'Sign off' }).click()
    await expect(checker.getByText(/Nothing in this run can be changed/)).toBeVisible()
    const download = checker.waitForEvent('download')
    await checker.getByRole('button', { name: 'PDF' }).click()
    expect((await download).suggestedFilename()).toMatch(/^reconciliation-.*\.pdf$/)

    await maker.getByRole('button', { name: 'Notifications' }).click()
    await expect(maker.getByRole('link', { name: /Reconciliation completed/ }).first()).toBeVisible()

    const other = await login(browser, 'globex-maker')
    await other.goto(run)
    await expect(other.getByText('Run not found')).toBeVisible()
})

test('one click creates demo data, and an open item is discussed and corrected', async ({ browser }) => {
    const maker = await login(browser, 'maker')
    await maker.getByRole('button', { name: 'Demo data' }).click()
    await maker.getByLabel('Format of the bank file').selectOption('CAMT053')
    await maker.getByRole('button', { name: 'Create' }).click()
    const account = await maker.getByRole('dialog').locator('strong').innerText()
    await maker.getByRole('link', { name: 'To the reconciliations' }).click()
    await maker.getByRole('link', { name: new RegExp(account) }).click()
    await expect(maker.getByRole('heading', { name: 'Open items' })).toBeVisible()

    await menu(maker, 'Open items')
    await maker.getByLabel('Account').selectOption(account)
    await expect(maker.getByRole('row')).not.toHaveCount(0)
    await maker.locator('tbody button').first().click()
    await maker.getByLabel('New comment').fill('asked the bank')
    await maker.getByRole('button', { name: 'Add' }).click()
    await expect(maker.getByText('asked the bank')).toBeVisible()
    await maker.getByRole('button', { name: 'Correct transaction' }).click()
    const dialog = maker.getByRole('dialog')
    await dialog.getByLabel(/^Amount/).fill('123.45')
    await dialog.getByLabel('Reason').fill('typo in the export')
    await dialog.getByRole('button', { name: 'Save correction' }).click()
    await expect(dialog).toHaveCount(0)

    const auditor = await login(browser, 'auditor')
    await menu(auditor, 'Audit log')
    await auditor.getByLabel('Action').selectOption('UPDATE')
    await auditor.getByRole('button', { name: 'Transaction corrected' }).first().click()
    await expect(auditor.getByText('typo in the export').first()).toBeVisible()
    await auditor.getByRole('button', { name: 'Close' }).click()
    await auditor.getByRole('button', { name: 'Check integrity' }).click()
    await expect(auditor.getByRole('status')).toContainText('unchanged')
})

test('a damaged file is refused with an explanation', async ({ browser }) => {
    const maker = await login(browser, 'maker')
    await maker.getByRole('button', { name: 'Demo data' }).click()
    await maker.getByLabel(/Damage the bank file/).check()
    await maker.getByRole('button', { name: 'Create' }).click()
    await maker.getByRole('link', { name: 'To the files' }).click()
    await maker.getByLabel('Status').selectOption('FAILED')
    await maker.locator('tbody a').first().click()
    await expect(maker.getByRole('alert')).toContainText('The balances do not add up')
})

test('a scanned statement is read, checked by a person and imported', async ({ browser }) => {
    const maker = await login(browser, 'maker')
    await maker.getByRole('link', { name: 'New reconciliation' }).click()
    await maker.getByRole('button', { name: 'New', exact: true }).click()
    await maker.getByLabel('Name', { exact: true }).fill(`Scans ${Date.now()}`)
    await maker.getByLabel('Currency').fill('GBP')
    await maker.getByRole('button', { name: 'Create' }).click()
    // The bank printed 38 rows; its closing balance was falsified by 10.00
    await maker.getByLabel('Drop bank statements here or click').setInputFiles('e2e/files/scanned-statement.pdf')
    await maker.getByRole('link', { name: 'Uploaded, see import' }).click()

    await expect(maker.getByText('38 rows, 0 to check')).toBeVisible({ timeout: 60_000 })
    await expect(maker.getByRole('img', { name: 'Page 1 of the statement' })).toBeVisible()
    await expect(maker.getByText('Opening balance and movements give -12480.65, but the closing balance is -12470.65.')).toBeVisible()
    await expect(maker.getByRole('button', { name: 'Import', exact: true })).toBeDisabled()
    await maker.getByLabel('Closing balance').fill('-12480.65')
    await expect(maker.getByText('The balances add up.')).toBeVisible()
    await maker.getByRole('button', { name: 'Import', exact: true }).click()
    await expect(maker.getByText('38 transactions')).toBeVisible()
    await expect(maker.getByText('Imported', { exact: true })).toBeVisible()
})

test('script text from a file or a form is shown as text and never runs', async ({ browser }) => {
    const script = '<img src=x onerror=alert(1)><script>alert(2)</script>'
    const page = await login(browser, 'maker')
    let ran = false
    page.on('dialog', dialog => { ran = true; void dialog.dismiss() })

    await page.getByRole('link', { name: 'New reconciliation' }).click()
    await page.getByRole('button', { name: 'New', exact: true }).click()
    await page.getByLabel('Name').fill(`${script} ${Date.now()}`)
    await page.getByRole('button', { name: 'Create' }).click()
    const inputs = page.locator('input[type=file]')
    await expect(inputs).toHaveCount(2)
    await inputs.nth(0).setInputFiles(file('bank.csv', `reference,date,amount,counterparty\n${script},2026-03-01,77.00,${script}\n`))
    await inputs.nth(1).setInputFiles(file('ledger.csv', `reference,date,amount,counterparty\nother,2026-03-01,12.00,${script}\n`))
    await expect(page.getByText('Imported', { exact: true })).toHaveCount(2)
    await page.getByLabel('From').fill('2026-03-01')
    await page.getByLabel('To', { exact: true }).fill('2026-03-31')
    await page.getByRole('button', { name: 'Start reconciliation' }).click()
    await expect(page.getByRole('cell', { name: script }).first()).toBeVisible()

    for (const place of ['Files', 'Reconciliations']) {
        await menu(page, place)
        await expect(page.getByRole('row').getByText('onerror=alert').first()).toBeVisible()
    }
    expect(ran).toBe(false)
})
