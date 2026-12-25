#!/usr/bin/env node
/**
 * The guided tour: uses the running cluster like the people it is made for, breaks things in it, and records
 * everything as a video. Nothing is staged: the numbers come from the cluster, and the scenes about load, releases
 * and failures are the proofs of k8s/prove.py and chaos/run.py.
 *
 *     make tour                               everything, about 45 minutes
 *     node tour/tour.mjs load failure         only some scenes. Each one is a video of its own in tour/scenes, and in the
 *                                             end all of them are joined, so one that failed can be repeated alone
 *     node tour/tour.mjs --watch              in a visible browser, without a video
 */
import { execFile, spawn } from 'node:child_process'
import { copyFileSync, existsSync, mkdirSync, readFileSync, rmSync } from 'node:fs'
import { createRequire } from 'node:module'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { promisify } from 'node:util'
import * as film from './film.mjs'

const HERE = dirname(fileURLToPath(import.meta.url)), ROOT = dirname(HERE)
const playwright = createRequire(join(ROOT, 'dashboard/package.json'))('@playwright/test')
// Everything shares one computer, so some answers take a while
const PATIENCE = 60_000
const expect = playwright.expect.configure({ timeout: PATIENCE })
const URL = 'https://finops.localhost:8443', LOGIN = 'https://login.finops.localhost:8443/realms/finops'
const watch = process.argv.includes('--watch'), wanted = process.argv.slice(2).filter(name => !name.startsWith('--'))
const sleep = seconds => new Promise(done => setTimeout(done, seconds * 1000))
const number = value => Number(value).toLocaleString('en-US')

const browser = await playwright.chromium.launch({ headless: !watch, executablePath: process.env.CHROMIUM_PATH })
let page, take, words, step, picture, data

// How real the data of a scene is, in the words of samples/README.md. A scene without data of its own has no level
const REAL = { both: ['Level 1', 'both sides are real'], bank: ['Level 1', 'real bank rows, only this side is used'] }
const LEVELS = { books: 'both', review: 'both', audit: 'both', real: 'both', load: 'bank', failure: 'bank' }

// ── What one sees ────────────────────────────────────────────────────

/** The line at the bottom, and a dot where the mouse is. */
function subtitle([title, text, step, speed, data]) {
    let bar = document.getElementById('tour')
    if (!bar) {
        bar = Object.assign(document.createElement('div'), { id: 'tour' })
        bar.style.cssText = 'position:fixed;inset:auto 0 0 0;height:88px;z-index:2147483647;background:#0b1220;color:#fff;border-top:2px solid #257de0;'
            + 'display:flex;align-items:center;gap:22px;padding:0 28px;font-family:system-ui,"Segoe UI",Roboto,sans-serif;pointer-events:none'
        const mouse = document.createElement('div')
        mouse.style.cssText = 'position:fixed;width:22px;height:22px;margin:-11px;border-radius:50%;background:#257de066;border:2px solid #257de0;'
            + 'z-index:2147483647;pointer-events:none;left:-50px'
        document.addEventListener('mousemove', e => { mouse.style.left = `${e.clientX}px`; mouse.style.top = `${e.clientY}px` }, true)
        document.documentElement.append(bar, mouse)
        // So that nothing of the application hides behind the line
        document.body.style.paddingBottom = '88px'
    }
    const part = (text, style) => Object.assign(document.createElement('div'), { textContent: text, style })
    const group = style => Object.assign(document.createElement('div'), { style })
    bar.replaceChildren(part(step, 'color:#7db4ff;font-size:15px;white-space:nowrap'), group('flex:1'),
        part(speed, 'color:#ffcf70;font-size:16px;font-weight:650;white-space:nowrap'), group('white-space:nowrap;text-align:right'))
    if (data) bar.children[3].append(part(data[0], 'font-size:15px;font-weight:650;color:#9be7c4'), part(data[1], 'font-size:13px;color:#c4d1e5'))
    bar.children[1].append(part(title, 'font-size:20px;font-weight:650;line-height:1.3'), part(text, 'font-size:15.5px;color:#c4d1e5;line-height:1.35'))
}

let speed = 1
const draw = () => page?.evaluate(subtitle, [...words, step, speed > 1 && speed < Infinity ? `▶▶ ${speed} × faster` : '', data]).catch(() => { /* loading */ })

async function say(title, text = '', seconds = 0) {
    words = [title, text]
    await draw()
    await sleep(seconds)
}

async function at(newSpeed) {
    speed = newSpeed
    await draw()
    take.speed(newSpeed)
}

async function show(other) {
    take.speed(Infinity)
    page = other
    await page.bringToFront()
    await draw()
    if (!watch) await take.follow(page)
    await sleep(0.4)
    await at(1)
}

async function click(target, pause = 0.6) {
    const element = typeof target === 'string' ? page.getByRole('button', { name: target, exact: true }) : target
    await element.scrollIntoViewIfNeeded()
    const box = await element.boundingBox()
    await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2, { steps: 18 })
    await sleep(0.25)
    await element.click()
    await sleep(pause)
}

const type = (label, text) => page.getByLabel(label, { exact: true }).pressSequentially(text, { delay: 25 })
const menu = name => click(page.getByRole('navigation').getByRole('link', { name, exact: true }))
const look = async (target, seconds) => { await target.scrollIntoViewIfNeeded(); await target.hover(); await sleep(seconds) }

async function open(address, state) {
    const context = await browser.newContext({ ignoreHTTPSErrors: true, bypassCSP: true, viewport: { width: film.WIDTH, height: film.HEIGHT }, storageState: state })
    context.setDefaultTimeout(PATIENCE)
    const opened = await context.newPage()
    opened.on('load', () => { if (opened === page) void draw() })
    await opened.goto(address)
    return opened
}

const people = {}

/** Signs in through Keycloak once per person. */
async function person(name) {
    if (people[name]) return people[name]
    const opened = people[name] = await open(URL)
    await opened.getByRole('button', { name: 'Sign in with Keycloak' }).click()
    await opened.locator('#username').fill(name)
    await opened.locator('#kc-login').click()
    await opened.locator('#password').fill(`${name}123`)
    await opened.locator('#kc-login').click()
    await expect(opened.getByRole('heading', { name: 'Dashboard' })).toBeVisible()
    return opened
}

const screen = await open(`file://${join(HERE, 'cluster.html')}`)

async function card(title, text, rows, seconds) {
    await screen.evaluate(all => window.showCard(...all), [title, text, rows])
    if (page !== screen) await show(screen)
    await sleep(seconds)
}

// ── The cluster ──────────────────────────────────────────────────────

const run = promisify(execFile)
const kubectl = async (...args) => (await run('kubectl', ['--context', 'kind-finops', '-n', 'finops', ...args], { maxBuffer: 1e8 })).stdout.trim()
const sql = async query => kubectl('exec', await kubectl('get', 'cluster', 'postgres', '-o', 'jsonpath={.status.currentPrimary}'), '-c', 'postgres', '--', 'psql', 'finops', '-tAc', query)

const NAMES = { 'reconciliation-api': 'API', 'api-gateway': 'gateway', 'audit-service': 'audit', 'notification-service': 'notifications' }

function group(name) {
    if (name.startsWith('reconcilia-')) return 'worker'
    if (/^(postgres-\d|finops-broker|minio-\d|redis)/.test(name)) return 'data'
    return /^(api-gateway|reconciliation-api|audit|notification|dashboard)/.test(name) ? 'service' : 'rest'
}

async function machines() {
    const [on, nodes, pods, main] = await Promise.all([
        run('docker', ['ps', '--format', '{{.Names}}']).then(result => result.stdout.split('\n')), // Kubernetes notices it 40 seconds later
        kubectl('get', 'nodes', '-l', 'topology.kubernetes.io/zone', '-o', 'json').then(JSON.parse), kubectl('get', 'pods', '-o', 'json').then(JSON.parse),
        kubectl('get', 'cluster', 'postgres', '-o', 'jsonpath={.status.currentPrimary}')])
    const alive = pods.items.filter(pod => !['Succeeded', 'Failed'].includes(pod.status.phase) && pod.spec.nodeName)
    // The newest version of a program that has two at the moment
    const hash = pod => pod.metadata.labels['rollouts-pod-template-hash']
    const old = await kubectl('get', 'rollout', 'api-gateway', '-o', 'jsonpath={.status.stableRS}')
    return nodes.items.map((node, i) => {
        const running = on.includes(node.metadata.name)
        return {
            name: `Machine ${'ABC'[i]}`, on: running,
            pods: alive.filter(pod => pod.spec.nodeName === node.metadata.name).map(pod => {
                const name = pod.metadata.name, ready = pod.status.conditions?.some(state => state.type === 'Ready' && state.status === 'True')
                const app = pod.metadata.labels.app
                return {
                    name: name.startsWith('reconcilia-') ? 'worker' : /^(postgres|finops-broker|minio)-\d$/.test(name)
                        ? name.replace('finops-broker', 'kafka') + (name === main ? ' (main)' : '') : NAMES[app] ?? app ?? name.replace(/-[a-z0-9]+-[a-z0-9]+$/, ''),
                    group: group(name), main: name === main, fresh: hash(pod) && hash(pod) !== old,
                    state: !running || pod.metadata.deletionTimestamp ? 'lost' : ready ? '' : 'starting',
                }
            }).sort((a, b) => a.name.localeCompare(b.name)),
        }
    })
}

/** Somebody of another organization who opens a page five times a second, and counts what does not work. */
async function visitor() {
    const tab = await open(URL)
    await tab.evaluate(login => {
        const count = window.count = { good: 0, bad: 0, longest: 0 }
        let token, until = 0, broken
        const ask = async () => {
            if (Date.now() > until) {
                const form = new URLSearchParams({ grant_type: 'password', client_id: 'finops-dashboard', username: 'globex-maker', password: 'globex-maker123', scope: 'openid' })
                token = (await (await fetch(`${login}/protocol/openid-connect/token`, { method: 'POST', body: form })).json()).access_token
                until = Date.now() + 200_000
            }
            const good = (await fetch('/api/v1/runs', { headers: { Authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(5000) })).ok
            if (!good) throw new Error()
        }
        const next = async () => {
            const start = Date.now()
            await ask().then(() => { count.good++; broken = undefined }, () => {
                count.bad++
                broken ??= start
                count.longest = Math.max(count.longest, (Date.now() - broken) / 1000)
            })
            setTimeout(next, Math.max(0, 200 - (Date.now() - start)))
        }
        void next()
    }, LOGIN)
    return { count: () => tab.evaluate(() => window.count), leave: () => tab.context().close() }
}

/** Runs one of the proofs, shows the machines meanwhile, and returns its result. */
async function proof(script, name, facts, onTick = async () => { /* nothing */ }) {
    const program = spawn('python3', [join(ROOT, script), name], { cwd: ROOT })
    let output = '', code
    program.stdout.on('data', data => { output += data })
    program.stderr.on('data', data => { output += data })
    program.on('exit', result => { code = result ?? 1 })
    let last
    while (code === undefined) {
        try {
            last = await machines()
            await screen.evaluate(all => window.showCluster(...all), [last, await facts(last)])
            if (page !== screen) await show(screen)
        } catch (error) { if (!last) throw error } // for a moment nothing answers while a machine disappears
        await onTick()
        await sleep(1)
    }
    console.log(output)
    if (code) throw new Error(`${script} ${name} did not pass`)
    return JSON.parse(output.slice(output.indexOf('{')))
}

// ── The scenes ───────────────────────────────────────────────────────

const day = ago => new Date(Date.now() - ago * 86_400_000).toISOString().slice(0, 10)
const file = (name, lines) => ({ name, mimeType: 'text/plain', buffer: Buffer.from(lines.join('\n') + '\n') })
// Days ago, amount, name and reference on the bank statement, and what belongs to it in the ledger
const MONTH = [
    [27, '5240.00', 'NORTHWIND TRADERS', 'INV-20118', ['5240.00', 'Northwind Traders', 'INV-20118']],
    [26, '-1310.00', 'HANSEN SHIPPING', 'RE-7731', ['-1310.00', 'Hansen Shipping', 'RE-7731']],
    [25, '1884.30', 'SILVERLINE GLASS', 'INV-20119', ['1884.30', 'Silverline Glass', 'INV-20119']],
    [21, '912.60', 'OSPREY AVIATION', 'INV-20122', ['912.60', 'Osprey Aviation', 'INV-20122']],
    [18, '8450.00', 'KINGSWAY MOTORS', '', ['3100.00', 'Kingsway Motors', 'INV-20123'], ['2850.00', 'Kingsway Motors', 'INV-20124'], ['2500.00', 'Kingsway Motors', 'INV-20125']],
    [6, '2040.00', 'VOSS PUMPEN', '', ['2400.00', 'Voss Pumpen', 'INV-20131']],
]
// Only the model can tell who they are, for the rules these names are too different (NameSimilarity below 0.88).
// After a decision the system remembers them, so every tour needs a new one
const RIDDLES = [['VW LEASING', 'Volkswagen Financial Services'], ['MTRPLTN OFC SPLY', 'Metropolitan Office Supply'], ['BKR MCHNBAU', 'Becker Maschinenbau'],
    ['STDTWRKE MUC', 'Stadtwerke München'], ['NTL GRID GAS', 'National Grid'], ['GNRL ELCTRC', 'General Electric'], ['DT BAHN FERNV', 'Deutsche Bahn'],
    ['MSFT IRELAND', 'Microsoft Ireland Operations'], ['LUFTHANSA CGO', 'Deutsche Lufthansa']]
// The largest organizations of the year, as many as fit into a scene
const ORGANIZATIONS = 300
let reconciliation, riddle

const scenes = {
    async start() {
        await card('Does the bank agree with the books?', 'A tour through a system that compares bank statements with the ledger, explains every difference, '
            + 'and keeps working when parts of it break. Everything runs live, on one machine that plays four.', [], 6)
        picture = Date.now() / 1000 - 1
    },

    async books() {
        await show(await person('maker'))
        await say('Two files, one question', 'Maker, an accountant, uploads the statement of the bank and the ledger.', 2)
        await click(page.getByRole('link', { name: 'New reconciliation' }))
        await click('New')
        await type('Name', `Operating account ${new Date().toISOString().slice(11, 16)}`)
        await click('Create')
        const inputs = page.locator('input[type=file]')
        await expect(inputs).toHaveCount(2)
        const known = (await sql("SELECT DISTINCT counterparty FROM transactions")).split('\n')
        riddle = RIDDLES.find(([name]) => !known.includes(name))
        if (!riddle) throw new Error('Add another name to RIDDLES: the system knows all of them by now')
        const month = [...MONTH, [13, '-486.20', riddle[0], '', ['-486.20', riddle[1], 'RE-7740']]]
        const bank = month.map(([ago, amount, name, reference]) => `${day(ago)},${amount},${name},${reference}`)
        const books = month.flatMap(([ago, , , , ...items]) => items.map(([amount, name, reference]) => `${day(ago + 1)},${amount},${name},${reference}`))
        await inputs.nth(0).setInputFiles(file('bank.csv', ['date,amount,counterparty,reference', ...bank]))
        await inputs.nth(1).setInputFiles(file('ledger.csv', ['date,amount,counterparty,reference', ...books]))
        await say('Two files, one question', 'SWIFT MT940, camt.053, BAI2, NACHA, ABA, CFONB, CNAB, Excel, CSV and scanned PDF are read.')
        await expect(page.getByText('Imported', { exact: true })).toHaveCount(2)
        await page.getByLabel('From').fill(day(30))
        await page.getByLabel('To', { exact: true }).fill(day(1))
        await sleep(1.5)
        await click('Start reconciliation')
        await say('First the rules, then the AI', 'Rules match what is certain. Only what is left goes to a language model, here on the same machine.')
        await at(6)
        await expect(page.getByText('Needs review').first()).toBeVisible({ timeout: 600_000 })
        await at(1)
        reconciliation = page.url()
        await say('Matched, and every rest has a reason', 'One payment of 8,450.00 settles three invoices. A customer paid 360.00 too little. That stays open.', 2)
        await look(page.getByText('VOSS PUMPEN').first(), 2)
        await look(page.getByText('KINGSWAY MOTORS').first(), 3.5)
    },

    async review() {
        const checker = await person('checker')
        await checker.goto(reconciliation.replace('/runs/', '/review?run='))
        await expect(checker.getByRole('article').first()).toBeVisible()
        await show(checker)
        const ai = page.getByRole('article', { name: 'AI' })
        if (!(await ai.first().innerText()).includes('gemma')) throw new Error('This suggestion is not from the model')
        await say('The AI suggests, a second person decides', `The model found that ${riddle[0]} is ${riddle[1]}. Its answer is checked before it gets here.`)
        await look(ai.first(), 5)
        const waiting = page.getByRole('article')
        for (let left = await waiting.count(); left > 0; left--) {
            await click((await ai.count() ? ai : waiting).first().getByRole('button', { name: 'Approve' }), 0)
            await expect(waiting).toHaveCount(left - 1)
        }
        await expect(page.getByText('Nothing is waiting.')).toBeVisible()
        await page.goto(reconciliation)
        await expect(page.getByRole('button', { name: 'Sign off' })).toBeVisible()
        await say('Signed off', 'From now on this reconciliation cannot be changed. The report is stored with its check sum.', 1)
        await click('Sign off')
        await click(page.getByRole('dialog').getByRole('button', { name: 'Sign off' }))
        await expect(page.getByText(/Nothing in this run can be changed/)).toBeVisible()
        await sleep(3)
    },

    async audit() {
        await show(await person('auditor'))
        await menu('Audit log')
        await say('Who did what, provable for years', 'Every entry contains the check sum of the one before. Changing one breaks the chain.', 2)
        await click('Check integrity', 0.5)
        await expect(page.getByRole('status')).toContainText('unchanged')
        await sleep(3.5)
    },

    async real() {
        const folder = 'samples/real-volume/tse/out/2023'
        if (!existsSync(join(ROOT, folder, 'cases.json'))) await run('python3', [join(ROOT, 'samples/real-volume/tse/cases.py')], { cwd: ROOT, maxBuffer: 1e8 })
        const chosen = JSON.parse(readFileSync(join(ROOT, folder, 'cases.json'))).cases.slice(0, ORGANIZATIONS)
        const [bank, ledger] = ['bankRows', 'ledgerRows'].map(side => chosen.reduce((sum, one) => sum + one[side], 0))
        await say('Now a whole country', `${number(chosen.length)} party organizations in Brazil in 2023: ${number(bank)} rows from their banks, and ${number(ledger)} payments that they declared themselves. `
            + 'The electoral court publishes both. The AI is off: this is only for the rules.')
        // samples/check.py, but with the addresses and the certificate of this cluster
        const program = 'import runpy, ssl, sys; sys.path.insert(0, "chaos"); import cluster; ssl._create_default_https_context = lambda: cluster.UNTRUSTED;'
            + `sys.argv = ["check", "${folder}", "--cases", "${chosen.length}"]; runpy.run_path("samples/check.py", run_name="__main__")`
        const start = Date.now()
        let done, wrong
        const work = run('python3', ['-c', program], { cwd: ROOT, env: { ...process.env, GATEWAY: URL, KEYCLOAK: LOGIN.replace('/realms/finops', '') } })
            .then(result => { done = result.stdout }, error => { wrong = error })
        let first = true
        while (done === undefined && !wrong) {
            try {
                const since = `created_at > to_timestamp(${start / 1000})`
                const [rows, finished] = (await sql(`SELECT (SELECT coalesce(sum(total_records), 0) FROM reconciliation_batches WHERE ${since}), `
                    + `(SELECT count(*) FROM reconciliation_runs WHERE ${since} AND status IN ('AWAITING_REVIEW', 'COMPLETED'))`)).split('|')
                await screen.evaluate(all => window.showCluster(...all), [await machines(), [
                    ['From the banks', `${number(bank)} rows`], ['Declared by the parties', `${number(ledger)} rows`], ['Imported', `${number(rows)} rows`],
                    ['Reconciled', `${finished} of ${chosen.length} accounts`], ['Since the start', `${Math.round((Date.now() - start) / 1000)} s`]]])
            } catch (error) { if (first) throw error } // one question without an answer must not cost the scene
            if (first) { await show(screen); await sleep(5); await at(16); first = false }
            await sleep(1)
        }
        await work
        if (wrong) throw wrong
        console.log(done)
        await at(1)
        const { count, seconds } = JSON.parse(readFileSync(join(ROOT, 'samples/out/check.json')))
        const right = count['proven right'], percent = (part, whole) => `${(100 * part / whole).toFixed(1)} %`
        await say('Checked against answers that the system does not see', 'The same document number and the same registration number of the company on both sides: these two belong together.')
        await card(`${number(bank + ledger)} real rows in ${Math.floor(seconds / 60)} min ${seconds % 60} s`,
            'Source: Tribunal Superior Eleitoral (TSE), dadosabertos.tse.jus.br, Creative Commons Attribution. Changed: only payments between organizations.', [
            [percent(right, count.proven), `of ${number(count.proven)} proven payments are matched rightly`], [number(count['proven wrong'] ?? 0), 'of them are matched with another one'],
            [percent(count['same company'], count['same company'] + count['other company']), `of all matches are the same company`],
            [percent(count['BANK open'], count['BANK rows']), 'of the bank rows stay open, and a person sees why']], 7)
    },

    async load() {
        await say('More work brings more workers', '40 files with 800,000 real rows from bank statements are uploaded, then all of them start at once. While tasks wait, new workers start. Later they go away again.')
        let account, first = true
        const result = await proof('k8s/prove.py', 'scale', async () => {
            account ||= await sql("SELECT id FROM accounts WHERE name LIKE 'Scale %' AND created_at > now() - interval '30 seconds'")
            const [started, finished] = account ? (await sql(`SELECT count(*), count(*) FILTER (WHERE status = 'IMPORTED') FROM reconciliation_batches WHERE account_id = '${account}'`)).split('|') : [0, 0]
            return [['Files started', `${started} of 40`], ['Files finished', `${finished} of 40`], ['Workers', (await kubectl('get', 'pods', '-l', 'app=reconciliation-worker', '--field-selector=status.phase=Running', '-o', 'name')).split('\n').length]]
        }, async () => { if (first) { first = false; await sleep(3); await at(16) } })
        await at(1)
        await say(`${number(result.rows)} rows in ${result.seconds} seconds`, `From ${result['workers before']} to ${result['most workers']} workers on ${result['on machines']} machines. `
            + 'Four processor cores have to do for everything here.', 5)
    },

    async release() {
        const guest = await visitor()
        await say('Somebody merges a bad version', 'A merge is all it takes to release. The new version (orange) first gets a fifth of the visitors, and is measured.')
        let share = 0, step = 'merged'
        const result = await proof('k8s/prove.py', 'canary', async () => {
            const { good, bad } = await guest.count()
            share = Number(await kubectl('get', 'rollout', 'api-gateway', '-o', 'jsonpath={.status.canary.weights.canary.weight}'))
            return [['Visitors on the new version', `${share} %`], ['Answers', number(good)], ['Errors', number(bad), '', bad ? 'bad' : '']]
        }, async () => {
            if (step === 'merged') { step = 'starting'; await sleep(2); await at(16) }
            if (step === 'starting' && share) {
                step = 'measured'
                await at(4)
                await say('The new version cannot reach the other services', 'Nobody has to look: the measurement notices the errors, stops the release and sends everybody back.')
            }
            if (step === 'measured' && !share) { step = 'gone'; await at(1); await sleep(1.5); await at(Infinity) }
        })
        await guest.leave()
        await say('Taken back by itself', `After ${result['taken back after seconds']} seconds, before more than ${result['highest share of the traffic in percent']} % of the visitors had seen it. `
            + `Errors after that: ${result['failed calls after the rollback']}.`)
        await at(1)
        await sleep(5.5)
    },

    async failure() {
        const guest = await visitor()
        await say('Now we switch off a machine', 'Not just any: the one with the main copy of the database, while it imports 140,000 real rows from bank statements.')
        let step = 'working', off = false
        const result = await proof('chaos/run.py', 'machine', async nodes => {
            const { good, bad, longest } = await guest.count()
            off = nodes.some(node => !node.on)
            const main = nodes.flatMap(node => node.pods).find(pod => pod.main)
            return [['Main database', main ? main.name.replace(' (main)', '') : 'moving'], ['Answers for a visitor', number(good)],
                ['Errors', number(bad), '', bad ? 'bad' : ''], ['Longest interruption', `${Math.round(longest)} s`]]
        }, async () => {
            if (step === 'working') { step = 'importing'; await sleep(3); await at(6) }
            if (step === 'importing' && off) {
                step = 'off'
                await at(1)
                await say('A third of everything is gone', 'Another copy of the database takes over, Kafka goes on with two of three, and the programs start again elsewhere.', 4)
                picture = Date.now() / 1000 - 1
                await at(10)
            }
            // How the machine is switched on again is another story
            if (step === 'off' && !off) { step = 'repaired'; await at(Infinity) }
        })
        const { longest } = await guest.count()
        await guest.leave()
        await say('Nothing lost, nothing doubled', `${number(result.rows)} of ${number(result['rows expected'])} rows, ${result['files imported']} of ${result.files} files. `
            + `The main database moved from ${result['database moved'].replace('->', 'to')}. Longest interruption for a visitor: ${Math.round(longest)} s.`)
        await at(1)
        await sleep(7)
    },

    async end() {
        await card('Everything you saw is in the repository', 'One command starts it on your own machine:  make demo  for the application,  make cluster  for the four machines,  make tour  for this film.',
            [['Java, Python, React', 'services, workers and dashboard'], ['Temporal, Kafka, PostgreSQL', 'nothing gets lost'], ['Istio, OPA, Kyverno, Argo CD', 'encrypted, authorized, signed, from Git'], ['Terraform', 'prepared for AWS, not yet used in a real account']], 7)
    },
}

// These use the whole computer or break something. What is still recovering from the scene before would spoil them
const HEAVY = ['books', 'real', 'load', 'release', 'failure']
const recover = () => run('python3', ['-c', 'import sys; sys.path.insert(0, "chaos"); import cluster; cluster.wait_until_healed()'], { cwd: ROOT })

// "review" decides about the reconciliation of "books", so there are only both together
if (wanted.includes('books') || wanted.includes('review')) wanted.push('books', 'review')
const all = Object.keys(scenes), chosen = all.filter(name => !wanted.length || wanted.includes(name))
const folder = join(HERE, 'scenes'), video = name => join(folder, `${name}.mp4`), still = name => join(folder, `${name}.png`)
mkdirSync(folder, { recursive: true })
const began = Date.now(), failed = []
for (const name of chosen) {
    console.log(`${Math.round((Date.now() - began) / 1000)} s: ${name}`)
    page = undefined
    words = ['', '']
    speed = 1
    step = `${all.indexOf(name) + 1} / ${all.length}`
    picture = undefined
    data = REAL[LEVELS[name]]
    take = new film.Film(join(tmpdir(), `finops-tour-${name}`))
    try {
        if (name === 'review' && failed.includes('books')) throw new Error('it needs the scene "books"')
        // The language model takes 3 GB, which the heavy scenes need. Without it the rules work alone
        if (name !== 'review') await run('docker', ['stop', 'finops-ollama'])
        if (HEAVY.includes(name)) await recover()
        if (name === 'books') {
            await run('docker', ['start', 'finops-ollama'])
            await run('docker', ['exec', 'finops-ollama', 'ollama', 'run', '--keepalive', '30m', 'gemma4:e2b-it-qat', '']) // loads it
            await sleep(30) // to load it is hard work for a small computer
        }
        await scenes[name]()
        if (!watch) console.log(`   ${Math.round(await take.save(video(name), still(name), picture ?? Date.now() / 1000))} s of video`)
    } catch (error) {
        failed.push(name)
        rmSync(video(name), { force: true })
        await page?.screenshot({ path: join(tmpdir(), `finops-tour-${name}.png`) }).catch(() => { /* it is gone */ })
        console.error(`   failed, see ${join(tmpdir(), `finops-tour-${name}.png`)}: ${error.message}`)
    }
}
await browser.close()
await run('docker', ['start', 'finops-ollama'])

const missing = all.filter(name => !existsSync(video(name)))
if (missing.length && !watch) console.log(`Not joined yet, these scenes are missing: node tour/tour.mjs ${missing.join(' ')}`)
else if (!watch) {
    const length = film.join(all.map(video), join(HERE, 'finops-tour.mp4'))
    copyFileSync(still('failure'), join(HERE, 'poster.png'))
    film.preview(join(HERE, 'finops-tour.mp4'), join(HERE, 'preview.gif'))
    console.log(`tour/finops-tour.mp4: ${Math.floor(length / 60)} min ${Math.round(length % 60)} s`)
}
process.exit(failed.length)
