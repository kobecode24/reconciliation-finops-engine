import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import axios from 'axios'
import client from '@/api/client'
import { answer, pageOf, renderPage } from '@/test/render'
import { openItem, proposal, run } from '@/test/data'
import App from '../../App'
import { AuditPage } from '../AuditPage'
import { BreaksPage } from '../BreaksPage'
import { DashboardPage } from '../DashboardPage'
import { FilesPage } from '../FilesPage'
import { NewRunPage } from '../NewRunPage'
import { ReviewPage } from '../ReviewPage'

let roles: string[]
vi.mock('@/hooks/useAuth', () => ({ useAuth: () => ({ roles, tenant: 'acme', accessToken: 't', displayName: 'Jane', isLoading: false, user: { profile: { sub: 'u1' } } }) }))
vi.mock('@/hooks/useWebSocket', () => ({ useNotifications: () => true }))
const oidc = vi.hoisted(() => ({ state: {} as Record<string, unknown> }))
vi.mock('react-oidc-context', () => ({ AuthProvider: ({ children }: { children: React.ReactNode }) => children, useAuth: () => oidc.state }))

const stats = {
    totalBatches: 4, importedBatches: 3, processingBatches: 0, failedBatches: 0, transactions: 0, matched: 0, discrepancies: 0,
    matchRate: null, openItems: 0, overdueItems: 0, pendingReviews: 0,
}
const file = {
    id: 'b1', fileName: 'bank.sta', fileType: 'MT940', fileSizeBytes: 1, accountId: 'a1', side: 'BANK', status: 'IMPORTED', totalRecords: 1,
    openingBalance: null, closingBalance: null, uploadedBy: 'u1', synthetic: false, errorMessage: null, createdAt: '2026-04-01T08:00:00Z', completedAt: null,
}
const audit = {
    id: 'e1', eventType: 'RULES_CHANGED', entityType: 'RuleSet', entityId: 'x', action: 'UPDATE', actor: 'u1',
    previousState: { version: 1 }, newState: { version: 2 }, ipAddress: '10.0.0.1', createdAt: '2026-04-01T08:00:00Z',
}

const serve = (changes: Record<string, unknown> = {}) => answer({
    '/users': [{ id: 'u1', name: 'Jane Maker' }, { id: 'u2', name: 'John Checker' }],
    '/accounts': [{ id: 'a1', name: 'Main', number: null, currency: 'EUR' }, { id: 'a2', name: 'New one', number: '7', currency: 'USD' }],
    '/batches/stats': stats, '/batches': pageOf(file, { ...file, id: 'b2', fileName: 'ledger.csv', side: 'ERP' }), '/runs': pageOf(run),
    '/breaks': pageOf(openItem('1', 'BANK', 'Alpha')), '/breaks/1/comments': [{ author: 'u2', text: 'Asked the bank', createdAt: '2026-04-01T08:00:00Z' }],
    '/review/pending': pageOf(proposal), '/audit': pageOf(audit), ...changes,
})

beforeEach(() => { roles = ['finops-maker'] })

describe('the application', () => {
    it('waits for the login', () => {
        oidc.state = { isLoading: true }
        render(<App />)
        expect(screen.getByText('Authenticating...')).toBeVisible()
    })

    it('offers another try after a failed login', async () => {
        const signinRedirect = vi.fn()
        oidc.state = { error: new Error('Keycloak is down'), signinRedirect }
        render(<App />)
        expect(screen.getByText('Keycloak is down')).toBeVisible()
        await userEvent.click(screen.getByRole('button', { name: 'Retry Login' }))
        expect(signinRedirect).toHaveBeenCalled()
    })

    it('shows nothing before the login', async () => {
        const signinRedirect = vi.fn()
        oidc.state = { isAuthenticated: false, signinRedirect }
        render(<App />)
        await userEvent.click(screen.getByRole('button', { name: 'Sign in with Keycloak' }))
        expect(signinRedirect).toHaveBeenCalled()
    })

    it('goes from page to page', async () => {
        serve()
        oidc.state = { isAuthenticated: true }
        window.history.pushState({}, '', '/nowhere')
        render(<App />)
        await userEvent.click(await screen.findByRole('link', { name: 'To the dashboard' }))
        expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeVisible()
        await userEvent.click(within(screen.getAllByRole('navigation')[0]).getByRole('link', { name: 'Files' }))
        expect(await screen.findByText('ledger.csv')).toBeVisible()
    })
})

describe('new reconciliation', () => {
    const choose = async () => userEvent.selectOptions(await screen.findByLabelText('Account'), await screen.findByRole('option', { name: 'Main (EUR)' }))

    it('uploads both sides and starts', async () => {
        const post = serve()
        post.mockImplementation((url: string) => Promise.resolve({
            data: url === '/batches/initiate' ? { batchId: 'b9', presignedUrl: 'http://storage/x' } : { id: 'r7' },
        }))
        vi.spyOn(axios, 'put').mockResolvedValue({})
        renderPage(<NewRunPage />, '/runs/new', '/runs/new')
        expect(screen.getByRole('button', { name: 'Start reconciliation' })).toBeDisabled()
        await choose()
        expect(await screen.findByRole('link', { name: 'bank.sta' })).toHaveAttribute('href', '/batch/b1')

        const bank = screen.getByLabelText('Drop bank statements here or click')
        await userEvent.upload(bank, new File(['abc'], 'march.sta'))
        expect(await screen.findByRole('link', { name: 'Uploaded, see import' })).toHaveAttribute('href', '/batch/b9')
        expect(post).toHaveBeenCalledWith('/batches/initiate', { filename: 'march.sta', sizeBytes: 3, accountId: 'a1', side: 'BANK' })

        fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-03-01' } })
        fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-03-31' } })
        await userEvent.click(screen.getByRole('button', { name: 'Start reconciliation' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/runs', { accountId: 'a1', from: '2026-03-01', to: '2026-03-31' }))
        expect(await screen.findByText('other page')).toBeVisible()
    })

    it('takes both balances or none', async () => {
        serve()
        renderPage(<NewRunPage />)
        await choose()
        const [opening] = screen.getAllByLabelText('Opening balance')
        fireEvent.change(opening, { target: { value: '100' } })
        expect(screen.getByText('Enter both balances or none.')).toBeInTheDocument()
        fireEvent.change(screen.getAllByLabelText('Closing balance')[0], { target: { value: '120' } })
        expect(screen.queryByText('Enter both balances or none.')).not.toBeInTheDocument()
    })

    it('creates an account and chooses it', async () => {
        const post = serve()
        post.mockResolvedValue({ data: { id: 'a2' } })
        renderPage(<NewRunPage />)
        await userEvent.click(screen.getByRole('button', { name: 'New' }))
        const dialog = within(screen.getByRole('dialog'))
        await userEvent.type(dialog.getByLabelText('Name'), 'New one')
        await userEvent.click(dialog.getByRole('button', { name: 'Create' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/accounts', { name: 'New one', number: undefined, currency: 'EUR' }))
        await waitFor(() => expect(screen.getByLabelText('Account')).toHaveValue('a2'))
    })
})

describe('upload', () => {
    it('explains why a file is not accepted', async () => {
        serve()
        renderPage(<FilesPage />)
        const input = await screen.findByLabelText('Drop files here or click to choose')
        const large = new File(['x'], 'large.csv')
        Object.defineProperty(large, 'size', { value: 51 * 1024 * 1024 })
        fireEvent.change(input, { target: { files: [new File(['x'], 'photo.png'), large] } })
        expect(await screen.findByRole('alert')).toHaveTextContent('photo.png: this file type is not supported. large.csv: larger than 50 MB')
    })

    it('shows an error next to the file it belongs to', async () => {
        const post = serve()
        post.mockRejectedValue(new Error('Storage is full'))
        renderPage(<FilesPage />)
        await userEvent.upload(await screen.findByLabelText('Drop files here or click to choose'), new File(['x'], 'both.csv'))
        expect(await screen.findByText('both.csv: Storage is full')).toBeVisible()
    })
})

describe('filters', () => {
    it('of the files are sent to the server', async () => {
        serve()
        renderPage(<FilesPage />)
        await userEvent.selectOptions(await screen.findByLabelText('Status'), 'FAILED')
        await userEvent.selectOptions(screen.getByLabelText('Account'), await screen.findByRole('option', { name: 'Main' }))
        fireEvent.change(screen.getByLabelText('Search by name'), { target: { value: 'bank' } })
        fireEvent.change(screen.getByLabelText('Uploaded from'), { target: { value: '2026-03-01' } })
        fireEvent.change(screen.getByLabelText('Uploaded until'), { target: { value: '2026-03-31' } })
        await waitFor(() => expect(client.get).toHaveBeenLastCalledWith('/batches', {
            params: { search: 'bank', status: 'FAILED', accountId: 'a1', from: '2026-03-01', to: '2026-03-31', page: 0 },
        }))
    })

    it('of the open items as well', async () => {
        serve()
        renderPage(<BreaksPage />)
        await userEvent.selectOptions(await screen.findByLabelText('Reason'), 'NO_CANDIDATE')
        await userEvent.click(screen.getByLabelText(/overdue/i))
        await waitFor(() => expect(client.get).toHaveBeenLastCalledWith('/breaks', {
            params: expect.objectContaining({ reason: 'NO_CANDIDATE', overdue: true, status: 'OPEN' }),
        }))
    })
})

describe('open items', () => {
    const open = async () => {
        renderPage(<BreaksPage />)
        await userEvent.click(await screen.findByRole('button', { name: 'Alpha' }))
        return within(await screen.findByRole('dialog'))
    }

    it('are assigned, scheduled and discussed', async () => {
        const post = serve()
        const dialog = await open()
        expect(await dialog.findByText('Asked the bank')).toBeVisible()
        await userEvent.selectOptions(dialog.getByLabelText('Assignee'), await dialog.findByRole('option', { name: 'John Checker' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/breaks/1/assign', { assignee: 'u2', dueDate: '2020-01-01' }))
        await waitFor(() => expect(dialog.getByLabelText('Due')).toBeEnabled())
        fireEvent.change(dialog.getByLabelText('Due'), { target: { value: '2026-05-01' } })
        await waitFor(() => expect(post).toHaveBeenCalledWith('/breaks/1/assign', { assignee: null, dueDate: '2026-05-01' }))
        await userEvent.type(dialog.getByLabelText('New comment'), 'They will call')
        await userEvent.click(dialog.getByRole('button', { name: 'Add' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/breaks/1/comments', { text: 'They will call' }))
    })

    it('are settled by a checker with a reason', async () => {
        roles = ['finops-checker']
        const post = serve()
        const dialog = await open()
        expect(dialog.queryByRole('button', { name: 'Correct transaction' })).not.toBeInTheDocument()
        await userEvent.click(dialog.getByRole('button', { name: 'Settle without match' }))
        await userEvent.type(screen.getByLabelText('How was it settled?'), 'Bank fee')
        await userEvent.click(screen.getByRole('button', { name: 'Settle' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/breaks/1/close', { text: 'Bank fee' }))
    })
})

describe('review', () => {
    it('approves suggestions of the model together', async () => {
        roles = ['finops-checker']
        const post = serve()
        post.mockResolvedValue({ data: { approved: 3, skipped: 1 } })
        renderPage(<ReviewPage />)
        await userEvent.click(await screen.findByRole('button', { name: 'Approve AI suggestions' }))
        const dialog = within(screen.getByRole('dialog'))
        fireEvent.change(dialog.getByLabelText('At least 90% confident'), { target: { value: '80' } })
        await userEvent.type(dialog.getByLabelText('Reason'), 'checked a sample')
        await userEvent.click(dialog.getByRole('button', { name: 'Approve all' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/review/bulk-approve', { minConfidence: 80, note: 'checked a sample' }))
        expect(await dialog.findByText(/3 approved, 1 skipped/)).toBeVisible()
        await userEvent.click(dialog.getByText('Close'))
        expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    })

    it('has pages, and can show one run or all', async () => {
        const page = { content: [{ ...proposal, status: 'UNMATCH_PROPOSED', proposedBy: 'u2' }], page: { size: 1, number: 0, totalElements: 2, totalPages: 2 } }
        serve({ '/review/pending': page })
        renderPage(<ReviewPage />, '/review?run=r1', '/review')
        expect(await screen.findByText('2 proposals wait for a second person')).toBeVisible()
        expect(await screen.findByText('by John Checker')).toBeVisible()
        await userEvent.click(screen.getByRole('button', { name: 'Next' }))
        await waitFor(() => expect(client.get).toHaveBeenLastCalledWith('/review/pending', { params: { runId: 'r1', page: 1, size: 20 } }))
        await userEvent.click(screen.getByRole('button', { name: 'Previous' }))
        await userEvent.click(screen.getByRole('button', { name: 'Show all reconciliations' }))
        await waitFor(() => expect(client.get).toHaveBeenLastCalledWith('/review/pending', { params: { page: 0, size: 20 } }))
    })

    it('says so if nothing is waiting', async () => {
        serve({ '/review/pending': pageOf() })
        renderPage(<ReviewPage />)
        expect(await screen.findByText('Nothing is waiting.')).toBeVisible()
    })
})

describe('dashboard', () => {
    it('is not confused by an empty system, and creates demo data', async () => {
        const post = serve({ '/runs': pageOf() })
        post.mockResolvedValue({ data: { jobId: 'j', accountName: 'Demo CSV 7' } })
        renderPage(<DashboardPage />)
        expect(await screen.findByText('No reconciliation yet. Start one, or create demo data.')).toBeVisible()
        await userEvent.click(screen.getByRole('button', { name: 'Demo data' }))
        const dialog = within(screen.getByRole('dialog'))
        await userEvent.selectOptions(dialog.getByRole('combobox'), 'CSV')
        await userEvent.click(dialog.getByRole('checkbox'))
        await userEvent.click(dialog.getByRole('button', { name: 'Create' }))
        await waitFor(() => expect(post).toHaveBeenCalledWith('/synthesize', { format: 'CSV', broken: true }))
        expect(await dialog.findByText(/Demo CSV 7/)).toBeVisible()
    })
})

describe('audit log', () => {
    beforeEach(() => { roles = ['finops-auditor'] })

    it('shows the state before and after', async () => {
        serve()
        renderPage(<AuditPage />)
        await userEvent.click(await screen.findByRole('button', { name: 'Rules changed' }))
        const dialog = within(screen.getByRole('dialog'))
        expect(dialog.getByText(/from 10.0.0.1/)).toBeVisible()
        expect(dialog.getByText(/"version": 1/)).toBeVisible()
        expect(dialog.getByText(/"version": 2/)).toBeVisible()
    })

    it.each([
        [{ intact: false, entries: 9, brokenAt: 5, digest: 'NONE', digestDate: null }, 'The log was changed at position 5.'],
        [{ intact: false, entries: 9, brokenAt: null, digest: 'MISMATCH', digestDate: '2026-04-01' }, 'The log does not fit the digest of 2026-04-01. It was rewritten.'],
        [{ intact: true, entries: 9, brokenAt: null, digest: 'NONE', digestDate: null }, 'All 9 entries are unchanged. There is no stored digest to compare with yet.'],
    ])('says what is wrong with it: %o', async (result, text) => {
        serve({ '/audit/verify': result })
        renderPage(<AuditPage />)
        await userEvent.click(await screen.findByRole('button', { name: /verify|check/i }))
        expect(await screen.findByText(text)).toBeVisible()
    })
})
