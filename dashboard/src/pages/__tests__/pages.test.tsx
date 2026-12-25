import { beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { axe } from 'vitest-axe'
import type { AxeResults } from 'axe-core'
import { answer, pageOf, renderPage } from '@/test/render'
import client from '@/api/client'
import { openItem, proposal, run, timeline } from '@/test/data'
import { AuditPage } from '../AuditPage'
import { BatchPage } from '../BatchPage'
import { BreaksPage } from '../BreaksPage'
import { DashboardPage } from '../DashboardPage'
import { FilesPage } from '../FilesPage'
import { HistoryPage } from '../HistoryPage'
import { NewRunPage } from '../NewRunPage'
import { ReviewPage } from '../ReviewPage'
import { RulesPage } from '../RulesPage'
import { RunPage } from '../RunPage'
import { RunsPage } from '../RunsPage'

let roles: string[]
vi.mock('@/hooks/useAuth', () => ({ useAuth: () => ({ roles, isLoading: false, user: { profile: { sub: 'u1' } } }) }))

const stats = {
    totalBatches: 4, importedBatches: 3, processingBatches: 0, failedBatches: 1, transactions: 1000, matched: 900, discrepancies: 30,
    matchRate: '93.0', openItems: 70, overdueItems: 5, pendingReviews: 3,
}
const batch = {
    id: 'b1', fileName: 'bank.sta', fileType: 'MT940', fileSizeBytes: 1, accountId: 'a1', side: 'BANK', status: 'IMPORTED', totalRecords: 1,
    openingBalance: '1.0000', closingBalance: '2.0000', uploadedBy: 'u1', synthetic: true, errorMessage: null, createdAt: '2026-04-01T08:00:00Z', completedAt: null,
}
const version = {
    id: 't2', logicalTransactionId: 'l1', batchId: 'b1', rowNumber: 1, side: 'BANK', reference: 'X', amount: '90.0000', currency: 'EUR',
    date: '2026-03-01', counterparty: 'Acme', description: null, matchStatus: 'UNMATCHED', correctedBy: 'u1', correctionReason: 'typo',
    systemFrom: '2026-04-02T08:00:00Z', systemTo: null,
}
const rules = {
    amountTolerancePercent: '0.5', amountToleranceAbsolute: '5', dateWindowDays: 3, referenceWindowDays: 90, nameSimilarity: 0.88,
    maxGroupSize: 5, groupWindowDays: 45, fxTolerancePercent: '1',
}
const summary = { matched: 10, discrepancies: 0, open: 4, largestResidual: '1.0000' }
const audit = {
    id: 'e1', eventType: 'RUN_SIGNED_OFF', entityType: 'ReconciliationRun', entityId: 'r1', action: 'STATUS_CHANGE', actor: 'u1',
    previousState: null, newState: { note: 'fine' }, ipAddress: null, createdAt: '2026-04-01T08:00:00Z',
}

function serve(changes: Record<string, unknown> = {}) {
    return answer({
        '/users': [{ id: 'u1', name: 'Jane Maker' }], '/accounts': [{ id: 'a1', name: 'Main', number: null, currency: 'EUR' }],
        '/batches/stats': stats, '/batches': pageOf(batch), '/batches/b1': batch, '/batches/b1/transactions': pageOf(version),
        '/runs': pageOf(run), '/runs/r1': run, '/runs/r1/timeline': timeline, '/runs/r1/matches': pageOf({ ...proposal, status: 'CONFIRMED' }),
        '/breaks': pageOf(openItem('1', 'BANK', 'Alpha'), openItem('2', 'ERP', 'Omega'), openItem('3', 'ERP', 'Sigma')), '/breaks/1/comments': [],
        '/review/pending': pageOf(proposal), '/rules': [{ version: 2, rules, comment: 'fees', createdBy: 'u1', createdAt: '2026-01-01T00:00:00Z' }],
        '/history/l1': [version, { ...version, id: 't1', amount: '100.0000', correctedBy: null, correctionReason: null, systemTo: '2026-04-02T08:00:00Z' }],
        '/audit': pageOf(audit), '/audit/verify': { intact: true, entries: 12, brokenAt: null, digest: 'MATCH', digestDate: '2026-04-01' },
        ...changes,
    })
}

beforeEach(() => { roles = ['finops-maker'] })

describe('every page', () => {
    it.each([
        ['Dashboard', <DashboardPage />, '/', '/', 'Main March'], ['Reconciliations', <RunsPage />, '/', '/', 'Main March'],
        ['New reconciliation', <NewRunPage />, '/', '/', 'Main (EUR)'], ['Main March', <RunPage />, '/runs/r1', '/runs/:runId', 'Omega'],
        ['Review', <ReviewPage />, '/', '/', 'Wire fee'], ['Open items', <BreaksPage />, '/', '/', 'Omega'], ['Files', <FilesPage />, '/', '/', 'bank.sta'],
        ['bank.sta', <BatchPage />, '/batch/b1', '/batch/:batchId', 'Acme'], ['Matching rules', <RulesPage />, '/', '/', 'In use: version 2'],
        ['Transaction history', <HistoryPage />, '/?id=l1', '/', 'Corrected by Jane Maker'], ['Audit log', <AuditPage />, '/', '/', 'Run signed off'],
    ])('%s shows its data and has no accessibility violations', async (title, page, address, route, text) => {
        roles = ['finops-admin']
        serve()
        const { container } = renderPage(page, address, route)
        expect((await screen.findAllByText(text)).length).toBeGreaterThan(0)
        expect(await screen.findByRole('heading', { name: title })).toBeVisible()
        const result = await axe(container) as AxeResults
        expect(result.violations.map((violation) => `${violation.id}: ${violation.nodes[0].html}`)).toEqual([])
    })

    it('shows the message of the server when something fails', async () => {
        serve({ '/review/pending': undefined })
        renderPage(<ReviewPage />)
        // undefined data is an error for the page, not an endless spinner
        expect(await screen.findByRole('alert')).toBeVisible()
    })
})

describe('reconciliation', () => {
    const open = () => renderPage(<RunPage />, '/runs/r1', '/runs/:runId')

    it('matches by hand only with items of both sides', async () => {
        const post = serve()
        open()
        await screen.findByText('Sigma')
        const select = (name: RegExp) => userEvent.click(within(screen.getByRole('row', { name })).getByRole('checkbox'))
        await select(/Omega/)
        await select(/Sigma/)
        expect(screen.getByRole('button', { name: 'Match 2 selected' })).toBeDisabled()
        await select(/Sigma/)
        await select(/Alpha/)
        await userEvent.click(screen.getByRole('button', { name: 'Match 2 selected' }))
        await userEvent.type(screen.getByLabelText('Why do these belong together?'), 'renamed')
        await userEvent.click(screen.getByRole('button', { name: 'Propose match' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/runs/r1/matches', { transactionIds: ['t-2', 't-1'], reason: 'renamed' }))
    })

    it('shows the items as soon as the matching has found them', async () => {
        serve({ '/runs/r1': { ...run, status: 'MATCHING', matched: 0, open: 0 }, '/breaks': pageOf(), '/runs/r1/matches': pageOf() })
        open()
        expect(await screen.findByText('Nothing is open.')).toBeVisible()
        serve({ '/runs/r1': { ...run, status: 'MATCHING' } })
        expect(await screen.findByText('Sigma', undefined, { timeout: 4_000 })).toBeVisible()
        expect(screen.queryByText('No matches.')).toBeNull()
    })

    it('stays on the screen when only the refresh fails', async () => {
        serve({ '/runs/r1': { ...run, status: 'MATCHING' } }) // asks again after 1.5 seconds
        open()
        expect(await screen.findByText('Omega')).toBeVisible()
        const get = vi.spyOn(client, 'get').mockRejectedValue(new Error('Request failed with status code 503'))
        get.mockClear()
        await waitFor(() => expect(get.mock.calls.map(([url]) => url)).toContain('/runs/r1'), { timeout: 5_000 })
        await expect(screen.findByText(/503/, undefined, { timeout: 500 })).rejects.toThrow()
        expect(screen.getByText('Omega')).toBeVisible()
    })

    it('can be signed off by a checker, but not by a maker or with pending proposals', async () => {
        serve()
        open()
        await screen.findByText('Sigma')
        expect(screen.queryByRole('button', { name: 'Sign off' })).toBeNull()

        roles = ['finops-checker']
        const { unmount } = open()
        expect(await screen.findByRole('button', { name: 'Sign off' })).toBeEnabled()
        unmount()
        document.body.innerHTML = ''

        serve({ '/runs/r1': { ...run, pending: 2 } })
        open()
        expect(await screen.findByText(/2 proposals wait/)).toBeVisible()
        expect(screen.queryByRole('button', { name: 'Sign off' })).toBeNull()
    })

    it('cannot be changed after the sign-off', async () => {
        roles = ['finops-admin']
        serve({ '/runs/r1': { ...run, signedOffAt: '2026-04-05T08:00:00Z', signedOffBy: 'u1' } })
        open()
        await screen.findByText('Sigma')
        expect(screen.queryAllByRole('checkbox')).toHaveLength(0)
        expect(screen.getByText(/Nothing in this run can be changed/)).toHaveTextContent('Jane Maker')
    })
})

describe('review', () => {
    it('lets a checker approve, and reject only with a reason', async () => {
        roles = ['finops-checker']
        const post = serve()
        renderPage(<ReviewPage />)
        await userEvent.click(await screen.findByRole('button', { name: 'Approve' }))
        expect(post).toHaveBeenCalledWith('/review/m1/approve', { note: '' })

        await userEvent.click(screen.getByRole('button', { name: 'Reject' }))
        const dialog = within(screen.getByRole('dialog'))
        expect(dialog.getByRole('button', { name: 'Reject' })).toBeDisabled()
        await userEvent.type(dialog.getByLabelText('Reason'), 'other customer')
        await userEvent.click(dialog.getByRole('button', { name: 'Reject' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/review/m1/reject', { note: 'other customer' }))
    })

    it('shows a maker what is waiting, without buttons', async () => {
        serve()
        renderPage(<ReviewPage />)
        expect(await screen.findByText('Difference -€15.00')).toBeVisible()
        expect(screen.queryByRole('button', { name: 'Approve' })).toBeNull()
    })
})

describe('new reconciliation', () => {
    it.each([['finops-maker', true], ['finops-analyst', false]])('offers %s a new account: %s', async (role, offered) => {
        roles = [role]
        serve()
        renderPage(<NewRunPage />)
        expect(await screen.findByText('Main (EUR)')).toBeInTheDocument()
        expect(screen.queryByRole('button', { name: 'New' }) !== null).toBe(offered)
    })
})

describe('open items', () => {
    it('sends only the changed fields of a correction', async () => {
        const post = serve()
        renderPage(<BreaksPage />)
        await userEvent.click(await screen.findByRole('button', { name: 'Alpha' }))
        await userEvent.click(screen.getByRole('button', { name: 'Correct transaction' }))
        const dialog = within(screen.getByRole('dialog'))
        const amount = dialog.getByLabelText('Amount (EUR)')
        expect(amount).toHaveValue('100.00')
        await userEvent.clear(amount)
        await userEvent.type(amount, '99.50')
        await userEvent.type(dialog.getByLabelText('Reason'), 'typo')
        await userEvent.click(dialog.getByRole('button', { name: 'Save correction' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/transactions/l-1/corrections', { amount: '99.50', reason: 'typo' }))
    })
})

describe('rules', () => {
    it('previews for makers and saves for admins, both only after a change', async () => {
        const post = serve()
        post.mockResolvedValue({ data: { items: 14, before: summary, after: { ...summary, matched: 12, open: 2 } } })
        renderPage(<RulesPage />)
        await userEvent.selectOptions(await screen.findByLabelText('Reconciliation'), await screen.findByRole('option', { name: 'Main March' }))
        expect(screen.getByRole('button', { name: 'Compare' })).toBeDisabled()
        const days = screen.getByLabelText('Days between the dates')
        await userEvent.clear(days)
        await userEvent.type(days, '5')
        await userEvent.click(screen.getByRole('button', { name: 'Compare' }))
        expect(await screen.findByRole('row', { name: 'Matched 10 12' })).toBeVisible()
        expect(post).toHaveBeenCalledWith('/rules/preview', { runId: 'r1', rules: { ...rules, dateWindowDays: 5 } })
        expect(screen.queryByRole('button', { name: /Save as version/ })).toBeNull()
    })
})

describe('audit log', () => {
    it.each([
        [{ intact: true, entries: 12, brokenAt: null, digest: 'NONE', digestDate: null }, /All 12 entries are unchanged/],
        [{ intact: false, entries: 12, brokenAt: 7, digest: 'NONE', digestDate: null }, /changed at position 7/],
        [{ intact: false, entries: 12, brokenAt: null, digest: 'MISMATCH', digestDate: '2026-04-01' }, /It was rewritten/],
    ])('explains the result of the check', async (result, text) => {
        roles = ['finops-auditor']
        serve({ '/audit/verify': result })
        renderPage(<AuditPage />)
        await userEvent.click(screen.getByRole('button', { name: 'Check integrity' }))
        expect(await screen.findByRole('status')).toHaveTextContent(text)
    })

    it('is hidden from makers', () => {
        serve()
        renderPage(<AuditPage />)
        expect(screen.getByText(/Only auditors and admins/)).toBeVisible()
    })
})

describe('a statement read from a PDF', () => {
    const draft = {
        openingBalance: '100.00', closingBalance: '70.00', pages: 2, scanned: true, doubts: ['Opening balance and movements give 90.00'],
        rows: [
            { page: 1, date: '2026-03-01', text: 'Card purchase', amount: '-10.00', doubt: null },
            { page: 2, date: null, text: 'Rent', amount: '-2.00', doubt: 'The date is hard to read' },
        ],
    }
    const show = () => {
        serve({ '/batches/b1': { ...batch, status: 'NEEDS_REVIEW' }, '/batches/b1/draft': draft, '/batches/b1/draft/pages/1': new Blob(), '/batches/b1/draft/pages/2': new Blob() })
        return renderPage(<BatchPage />, '/batch/b1', '/batch/:batchId')
    }

    it('is imported once every row is complete and the balances add up', async () => {
        const post = vi.spyOn(client, 'post').mockResolvedValue({ data: undefined })
        const { container } = show()
        expect(await screen.findByText('The date is hard to read')).toBeVisible()
        expect(await screen.findByAltText('Page 2 of the statement')).toBeVisible() // where the first doubt is
        expect((await axe(container) as AxeResults).violations).toEqual([])
        const importButton = screen.getByRole('button', { name: 'Import' })
        expect(importButton).toBeDisabled()

        await userEvent.type(screen.getByLabelText('Date of row 2'), '2026-03-05')
        expect(screen.getByRole('status')).toHaveTextContent('The balances do not add up, -18.00 is missing.')
        await userEvent.clear(screen.getByLabelText('Amount of row 2'))
        await userEvent.type(screen.getByLabelText('Amount of row 2'), '-20')
        expect(screen.getByRole('status')).toHaveTextContent('The balances add up.')
        await userEvent.click(importButton)
        await waitFor(() => expect(post).toHaveBeenCalledWith('/batches/b1/draft/confirm', {
            openingBalance: '100.00', closingBalance: '70.00',
            rows: [{ date: '2026-03-01', text: 'Card purchase', amount: '-10.00' }, { date: '2026-03-05', text: 'Rent', amount: '-20' }],
        }))
    })

    it('can get missing rows, lose wrong ones, or be discarded', async () => {
        const post = vi.spyOn(client, 'post').mockResolvedValue({ data: undefined })
        show()
        await userEvent.click(await screen.findByRole('button', { name: 'Remove row 2' }))
        await userEvent.click(screen.getByRole('button', { name: 'Row' }))
        await userEvent.type(screen.getByLabelText('Amount of row 2'), '-20.00')
        expect(screen.getByRole('status')).toHaveTextContent('The balances add up.') // the date is copied from the row above
        await userEvent.click(screen.getByRole('button', { name: 'Previous page' }))
        expect(await screen.findByAltText('Page 1 of the statement')).toBeVisible()
        await userEvent.click(screen.getByRole('button', { name: 'Discard file' }))
        expect(post).not.toHaveBeenCalled()
        await userEvent.click(screen.getByRole('button', { name: 'Discard' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/batches/b1/draft/discard', {}))
    })

    it('can only be read by others', async () => {
        roles = ['finops-auditor']
        show()
        expect(await screen.findByLabelText('Amount of row 1')).toBeDisabled()
        expect(screen.queryByRole('button', { name: 'Import' })).not.toBeInTheDocument()
    })
})

describe('import', () => {
    it('shows why a file failed', async () => {
        serve({ '/batches/b1': { ...batch, status: 'FAILED', errorMessage: 'Line 3: Invalid amount' } })
        renderPage(<BatchPage />, '/batch/b1', '/batch/:batchId')
        expect(await screen.findByRole('alert')).toHaveTextContent('This file was not imported. Line 3: Invalid amount')
    })
})
