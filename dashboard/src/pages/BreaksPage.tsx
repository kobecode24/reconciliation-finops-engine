import { useState } from 'react'
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router-dom'
import { addComment, assignBreak, closeBreak, correctTransaction, listBreaks, listComments, listUsers } from '@/api/finops'
import { BREAK_REASONS, type Break } from '@/api/types'
import { Amount, TextDialog } from '@/components/finops/shared'
import { useAuth } from '@/hooks/useAuth'
import { Badge, Button, Card, DataTable, Dialog, Empty, ErrorNote, Field, PageHeader, StatusBadge } from '@/components/ui'
import { AUDITORS, CHECKERS, MAKERS } from '@/lib/constants'
import { useAccounts, useUserName } from '@/hooks/useLookups'
import { formatDay, formatTime, reasonOf, runName } from '@/lib/format'
import { inputClass } from '@/lib/styles'
import { cn } from '@/lib/utils'

const EMPTY = { status: 'OPEN', accountId: '', assignee: '', reason: '', overdue: false }

export function BreaksPage() {
    const [params] = useSearchParams()
    const [filter, setFilter] = useState({ ...EMPTY, overdue: params.has('overdue') })
    const [page, setPage] = useState(0)
    const [openId, setOpenId] = useState<string>()
    const { user } = useAuth()
    const accounts = useAccounts()
    const userName = useUserName()
    const query = useQuery({
        queryKey: ['breaks', filter, page], queryFn: () => listBreaks({ ...filter, page, size: 25 }), placeholderData: keepPreviousData,
    })
    const change = (part: Partial<typeof EMPTY>) => { setFilter({ ...filter, ...part }); setPage(0) }
    const open = query.data?.content.find((item) => item.id === openId)
    const today = new Date().toISOString().slice(0, 10)

    return (
        <div className="space-y-6">
            <PageHeader title="Open items" subtitle="Transactions without a match. Each one has a reason, a due date and somebody who takes care." />
            <Card sheet>
                <div className="flex flex-wrap items-center gap-2 border-b border-border p-3 md:px-5 max-md:[&>select]:min-w-0 max-md:[&>select]:max-w-none max-md:[&>select]:flex-1 max-md:[&>select]:basis-36">
                    <select aria-label="Status" className={cn(inputClass, 'w-auto')} value={filter.status} onChange={(event) => change({ status: event.target.value })}>
                        <option value="OPEN">Open</option><option value="MATCHED">Matched later</option><option value="CLOSED">Settled</option>
                    </select>
                    <select aria-label="Account" className={cn(inputClass, 'w-auto max-w-60')} value={filter.accountId} onChange={(event) => change({ accountId: event.target.value })}>
                        <option value="">All accounts</option>
                        {accounts.data?.map((account) => <option key={account.id} value={account.id}>{account.name}</option>)}
                    </select>
                    <select aria-label="Reason" className={cn(inputClass, 'w-auto')} value={filter.reason} onChange={(event) => change({ reason: event.target.value })}>
                        <option value="">All reasons</option>
                        {Object.entries(BREAK_REASONS).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
                    </select>
                    <label className="flex items-center gap-2 min-h-10 px-2">
                        <input type="checkbox" className="h-5 w-5" checked={!!filter.assignee} onChange={(event) => change({ assignee: event.target.checked ? user?.profile.sub ?? '' : '' })} />
                        Mine
                    </label>
                    <label className="flex items-center gap-2 min-h-10 px-2">
                        <input type="checkbox" className="h-5 w-5" checked={filter.overdue} onChange={(event) => change({ overdue: event.target.checked })} />
                        Overdue
                    </label>
                </div>
                <DataTable label="Open items" query={query} onPage={setPage} empty={<Empty title="No items">Nothing fits the filter. What a reconciliation cannot match appears here.</Empty>} columns={[
                    { header: 'Counterparty', phone: 'lead', cell: (item) => (
                        <button type="button" aria-haspopup="dialog" className="min-h-6 text-left font-semibold text-primary underline-offset-3 hover:underline" onClick={() => setOpenId(item.id)}>
                            {item.counterparty ?? item.reference ?? 'Show'}
                        </button>
                    ) },
                    { header: 'Side', cell: (item) => (item.side === 'BANK' ? 'Bank' : 'Ledger') },
                    { header: 'Reason', cell: reasonOf },
                    { header: 'Age', phone: 'hide', cell: (item) => <span className="whitespace-nowrap">{item.ageDays} {item.ageDays === 1 ? 'day' : 'days'}</span>, right: true },
                    { header: 'Due', phone: 'label', cell: (item) => (item.status === 'OPEN' && item.dueDate < today ? <Badge tone="warn">{formatDay(item.dueDate)}, overdue</Badge> : <span className="whitespace-nowrap">{formatDay(item.dueDate)}</span>) },
                    { header: 'Assignee', cell: (item) => (item.assignee ? userName(item.assignee) : <span className="text-muted-foreground">Nobody</span>) },
                    { header: 'Amount', phone: 'amount', cell: (item) => <Amount value={item.amount} currency={item.currency} />, right: true },
                ]} />
            </Card>
            {open && <BreakDialog item={open} onClose={() => setOpenId(undefined)} />}
        </div>
    )
}

function BreakDialog({ item, onClose }: { item: Break; onClose: () => void }) {
    const queryClient = useQueryClient()
    const userName = useUserName()
    const { roles } = useAuth()
    const allowed = (group: readonly string[]) => group.some((role) => roles.includes(role))
    const [action, setAction] = useState<'settle' | 'correct'>()
    const users = useQuery({ queryKey: ['users'], queryFn: listUsers })
    const comments = useQuery({ queryKey: ['comments', item.id], queryFn: () => listComments(item.id) })
    const [comment, setComment] = useState('')
    const assign = useMutation({
        mutationFn: (change: { assignee?: string; dueDate?: string }) =>
            assignBreak(item.id, (change.assignee ?? item.assignee) || null, change.dueDate ?? item.dueDate),
        onSuccess: () => queryClient.invalidateQueries({ queryKey: ['breaks'] }),
    })
    const send = useMutation({
        mutationFn: () => addComment(item.id, comment.trim()),
        onSuccess: () => {
            setComment('')
            void queryClient.invalidateQueries({ queryKey: ['comments', item.id] })
        },
    })
    const isOpen = item.status === 'OPEN'
    const canWork = isOpen && allowed([...MAKERS, ...CHECKERS])

    if (action === 'settle') {
        return (
            <TextDialog title="Settle without a match" label="How was it settled?" confirm="Settle" onConfirm={(text) => closeBreak(item.id, text)} onClose={onClose}>
                <p className="text-muted-foreground">For example a bank fee that was booked by hand. The item is not offered to later runs any more.</p>
            </TextDialog>
        )
    }
    if (action === 'correct') return <CorrectionDialog item={item} onClose={onClose} />

    return (
        <Dialog wide title={item.counterparty ?? item.reference ?? 'Open item'} onClose={onClose}>
            <div className="space-y-5">
                <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
                    {([
                        ['Amount', <Amount key="a" value={item.amount} currency={item.currency} />], ['Date', `${formatDay(item.date)} (${item.ageDays} days ago)`],
                        ['Side', item.side === 'BANK' ? 'Bank' : 'Ledger'], ['Reference', item.reference ?? '—'],
                        ['Reason', reasonOf(item)], ['Status', <StatusBadge key="s" status={item.status} />],
                        ['Reconciliation', <Link key="r" to={`/runs/${item.runId}`} className="font-semibold text-primary underline-offset-3 hover:underline">{runName(item.runName)}</Link>],
                        ['History', allowed(AUDITORS) ? <Link key="h" to={`/history?id=${item.logicalTransactionId}`} className="font-semibold text-primary underline-offset-3 hover:underline">All versions</Link> : '—'],
                    ] as const).map(([name, value]) => (
                        <div key={name}><dt className="text-sm text-muted-foreground">{name}</dt><dd className="break-words">{value}</dd></div>
                    ))}
                </dl>
                {item.description && <p className="rounded-lg bg-muted p-3 text-sm break-words">{item.description}</p>}
                {item.reason === 'SURPLUS' && <p className="text-muted-foreground">The other side has the same payment, but it already belongs to another item.</p>}
                {item.closeNote && <p>Settled by {userName(item.closedBy)}: {item.closeNote}</p>}

                {canWork && (
                    <div className="grid grid-cols-2 gap-3">
                        <Field label="Assignee">
                            {(id) => (
                                <select id={id} className={inputClass} value={item.assignee ?? ''} disabled={assign.isPending} onChange={(event) => assign.mutate({ assignee: event.target.value })}>
                                    <option value="">Nobody</option>
                                    {users.data?.map((user) => <option key={user.id} value={user.id}>{user.name}</option>)}
                                </select>
                            )}
                        </Field>
                        <Field label="Due">
                            {(id) => <input id={id} type="date" required className={inputClass} value={item.dueDate} disabled={assign.isPending}
                                onChange={(event) => event.target.value && assign.mutate({ dueDate: event.target.value })} />}
                        </Field>
                    </div>
                )}
                <ErrorNote error={assign.error} />

                <div>
                    <h3 className="mb-2 font-semibold">Comments</h3>
                    <ErrorNote error={comments.error} />
                    <ul className="space-y-2">
                        {comments.data?.map((entry, index) => (
                            <li key={index} className="rounded-lg bg-muted p-3">
                                <p className="text-sm text-muted-foreground">{userName(entry.author)}, {formatTime(entry.createdAt)}</p>
                                <p className="whitespace-pre-wrap">{entry.text}</p>
                            </li>
                        ))}
                        {comments.data?.length === 0 && <li className="text-muted-foreground">No comments.</li>}
                    </ul>
                    {canWork && (
                        <form className="mt-3 flex gap-2" onSubmit={(event) => { event.preventDefault(); send.mutate() }}>
                            <input aria-label="New comment" maxLength={2000} className={inputClass} value={comment} onChange={(event) => setComment(event.target.value)} />
                            <Button type="submit" busy={send.isPending} disabled={!comment.trim()}>Add</Button>
                        </form>
                    )}
                    <ErrorNote error={send.error} />
                </div>

                {isOpen && !item.locked && item.matchStatus === 'UNMATCHED' && (
                    <div className="flex justify-end gap-2">
                        {allowed(MAKERS) && <Button onClick={() => setAction('correct')}>Correct transaction</Button>}
                        {allowed(CHECKERS) && <Button onClick={() => setAction('settle')}>Settle without match</Button>}
                    </div>
                )}
            </div>
        </Dialog>
    )
}

function CorrectionDialog({ item, onClose }: { item: Break; onClose: () => void }) {
    const queryClient = useQueryClient()
    const original = { amount: item.amount.replace(/(\.\d\d)0+$/, '$1'), date: item.date, reference: item.reference ?? '', counterparty: item.counterparty ?? '' }
    const [form, setForm] = useState({ ...original, reason: '' })
    const mutation = useMutation({
        mutationFn: () => {
            const changed = Object.entries(form).filter(([key, value]) => key === 'reason' || value !== original[key as keyof typeof original])
            return correctTransaction(item.logicalTransactionId, Object.fromEntries(changed) as { reason: string })
        },
        onSuccess: () => { void queryClient.invalidateQueries(); onClose() },
    })
    const changed = (Object.keys(original) as (keyof typeof original)[]).some((key) => form[key] !== original[key])
    const input = (key: keyof typeof form, props: React.InputHTMLAttributes<HTMLInputElement> = {}) => (id: string) =>
        <input id={id} className={inputClass} value={form[key]} onChange={(event) => setForm({ ...form, [key]: event.target.value })} {...props} />
    return (
        <Dialog title="Correct transaction" onClose={onClose}>
            <form className="space-y-4" onSubmit={(event) => { event.preventDefault(); mutation.mutate() }}>
                <p className="text-muted-foreground">The imported version stays in the history.</p>
                <div className="grid grid-cols-2 gap-3">
                    <Field label={`Amount (${item.currency})`}>{input('amount', { required: true, inputMode: 'decimal', pattern: '-?\\d+(\\.\\d{1,4})?', title: 'For example -1250.00' })}</Field>
                    <Field label="Date">{input('date', { type: 'date', required: true })}</Field>
                    <Field label="Reference">{input('reference', { maxLength: 255 })}</Field>
                    <Field label="Counterparty">{input('counterparty', { maxLength: 255 })}</Field>
                </div>
                <Field label="Reason">{input('reason', { required: true, maxLength: 2000 })}</Field>
                <ErrorNote error={mutation.error} />
                <div className="flex justify-end gap-2">
                    <Button onClick={onClose}>Cancel</Button>
                    <Button type="submit" variant="primary" busy={mutation.isPending} disabled={!changed || !form.reason.trim()}>Save correction</Button>
                </div>
            </form>
        </Dialog>
    )
}
