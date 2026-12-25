import axios from 'axios'
import client from './client'
import type {
    Account, AuditEntry, AuditVerification, Batch, Break, Comment, DemoJob, GroupStatus, Match, Page, Preview,
    RuleSet, RuleVersion, Run, RunDetail, Side, StatementDraft, Stats, SystemView, PlatformView, Timeline, Transaction, User,
} from './types'

type Query = Record<string, string | number | boolean | undefined>

async function get<T>(url: string, params?: Query): Promise<T> {
    // Empty filters are left out
    const used = Object.fromEntries(Object.entries(params ?? {}).filter(([, value]) => value !== undefined && value !== ''))
    return (await client.get<T>(url, { params: used })).data
}

async function post<T = void>(url: string, body: unknown = {}): Promise<T> {
    return (await client.post<T>(url, body)).data
}

// ── Accounts and users ────────────────────────────────────────────
export const listAccounts = () => get<Account[]>('/accounts')
export const createAccount = (account: { name: string; number?: string; currency: string }) => post<Account>('/accounts', account)
export const listUsers = () => get<User[]>('/users')

// ── Files ─────────────────────────────────────────────────────────
export const getStats = () => get<Stats>('/batches/stats')
export const listBatches = (filter: Query) => get<Page<Batch>>('/batches', filter)
export const getBatch = (id: string) => get<Batch>(`/batches/${id}`)
export const listTransactions = (batchId: string, page: number) =>
    get<Page<Transaction>>(`/batches/${batchId}/transactions`, { page, size: 50 })

export const getDraft = (batchId: string) => get<StatementDraft>(`/batches/${batchId}/draft`)
/** The picture as a data URL, because an <img> cannot send the token. */
export async function getDraftPage(batchId: string, page: number): Promise<string> {
    const picture = (await client.get<Blob>(`/batches/${batchId}/draft/pages/${page}`, { responseType: 'blob' })).data
    return new Promise((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => resolve(reader.result as string)
        reader.onerror = () => reject(reader.error ?? new Error('The page cannot be shown'))
        reader.readAsDataURL(picture)
    })
}
export const confirmDraft = (batchId: string, statement: {
    openingBalance: string; closingBalance: string; rows: { date: string; text: string; amount: string }[]
}) => post(`/batches/${batchId}/draft/confirm`, statement)
export const discardDraft = (batchId: string) => post(`/batches/${batchId}/draft/discard`)

export interface UploadTarget {
    accountId?: string
    side?: Side
    openingBalance?: string
    closingBalance?: string
}

/** The file goes straight to the object storage; the gateway only signs the address and passes the news on. */
export async function uploadFile(file: File, target: UploadTarget, onProgress: (percent: number) => void): Promise<string> {
    const ticket = await post<{ batchId: string; presignedUrl: string }>('/batches/initiate', {
        filename: file.name, sizeBytes: file.size, ...target,
    })
    await axios.put(ticket.presignedUrl, file, {
        onUploadProgress: (event) => onProgress(event.total ? Math.round((event.loaded / event.total) * 100) : 0),
    })
    await post(`/batches/${ticket.batchId}/confirm`)
    return ticket.batchId
}

export const createDemo = (format: string, broken: boolean) => post<DemoJob>('/synthesize', { format, broken })

// ── Runs and matches ──────────────────────────────────────────────
export const listRuns = (filter: Query) => get<Page<Run>>('/runs', filter)
export const getRun = (id: string) => get<RunDetail>(`/runs/${id}`)
export const startRun = (accountId: string, from: string, to: string) => post<Run>('/runs', { accountId, from, to })
export const listMatches = (runId: string, page: number, status?: GroupStatus[]) =>
    get<Page<Match>>(`/runs/${runId}/matches`, { page, size: 20, status: status?.join(',') })
export const proposeMatch = (runId: string, transactionIds: string[], reason: string) =>
    post<Match>(`/runs/${runId}/matches`, { transactionIds, reason })
export const proposeUnmatch = (match: Match, reason: string) =>
    post<Match>(`/runs/${match.runId}/matches/${match.id}/unmatch`, { reason })
export const signOff = (runId: string, note: string) => post<Run>(`/runs/${runId}/sign-off`, { note })

// ── Review ────────────────────────────────────────────────────────
export const listPending = (runId: string, page: number, size = 20) => get<Page<Match>>('/review/pending', { runId, page, size })
export const decide = (id: string, approve: boolean, note: string) =>
    post<Match>(`/review/${id}/${approve ? 'approve' : 'reject'}`, { note })
export const bulkApprove = (minConfidence: number, note: string) =>
    post<{ approved: number; skipped: number }>('/review/bulk-approve', { minConfidence, note })

// ── Open items ────────────────────────────────────────────────────
export const listBreaks = (filter: Query) => get<Page<Break>>('/breaks', filter)
export const assignBreak = (id: string, assignee: string | null, dueDate: string) => post(`/breaks/${id}/assign`, { assignee, dueDate })
export const listComments = (id: string) => get<Comment[]>(`/breaks/${id}/comments`)
export const addComment = (id: string, text: string) => post(`/breaks/${id}/comments`, { text })
export const closeBreak = (id: string, text: string) => post(`/breaks/${id}/close`, { text })

export interface Correction {
    amount?: string
    date?: string
    reference?: string
    counterparty?: string
    reason: string
}
export const correctTransaction = (logicalId: string, correction: Correction) =>
    post<Transaction>(`/transactions/${logicalId}/corrections`, correction)
export const getHistory = (logicalId: string) => get<Transaction[]>(`/history/${logicalId}`)

// ── Rules ─────────────────────────────────────────────────────────
export const listRules = () => get<RuleVersion[]>('/rules')
export const changeRules = (rules: RuleSet, comment: string, basedOn: number) => post<RuleVersion>('/rules', { rules, comment, basedOn })
export const previewRules = (runId: string, rules: RuleSet) => post<Preview>('/rules/preview', { runId, rules })

// ── Audit ─────────────────────────────────────────────────────────
export const listAudit = (filter: Query) => get<Page<AuditEntry>>('/audit', filter)
export const verifyAudit = () => get<AuditVerification>('/audit/verify')

// ── What happens in the background ────────────────────────────────
export const getSystem = () => get<SystemView>('/system')
export const getPlatform = () => get<PlatformView>('/platform')
export const getTimeline = (runId: string) => get<Timeline>(`/runs/${runId}/timeline`)

// ── Downloads ─────────────────────────────────────────────────────
/** A plain link cannot send the token, so the file is loaded first and then handed to the browser. */
export async function download(path: string): Promise<void> {
    const response = await client.get<Blob>(path, { responseType: 'blob' })
    const name = /filename="?([^";]+)/.exec(String(response.headers['content-disposition'] ?? ''))?.[1]
    const url = URL.createObjectURL(response.data)
    const link = document.createElement('a')
    link.href = url
    link.download = name ?? 'download'
    link.click()
    URL.revokeObjectURL(url)
}
