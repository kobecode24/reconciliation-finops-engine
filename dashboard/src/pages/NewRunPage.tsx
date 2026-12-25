import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate } from 'react-router-dom'
import { createAccount, listBatches, startRun } from '@/api/finops'
import type { Side } from '@/api/types'
import { FileUpload } from '@/components/finops/FileUpload'
import { RoleGuard } from '@/components/layout/RoleGuard'
import { Button, Card, Dialog, ErrorNote, Field, PageHeader, StatusBadge } from '@/components/ui'
import { useAccounts } from '@/hooks/useLookups'
import { ROLES } from '@/lib/constants'
import { inputClass } from '@/lib/styles'

/** First and last day of the previous month, the usual period to reconcile. */
function lastMonth(): [string, string] {
    const now = new Date()
    const day = (date: Date) => date.toISOString().slice(0, 10)
    return [day(new Date(Date.UTC(now.getFullYear(), now.getMonth() - 1, 1))), day(new Date(Date.UTC(now.getFullYear(), now.getMonth(), 0)))]
}

export function NewRunPage() {
    const navigate = useNavigate()
    const accounts = useAccounts()
    const [accountId, setAccountId] = useState('')
    const [[from, to], setPeriod] = useState(lastMonth)
    const [creating, setCreating] = useState(false)
    const start = useMutation({
        mutationFn: () => startRun(accountId, from, to),
        onSuccess: (run) => navigate(`/runs/${run.id}`),
    })

    return (
        <div className="mx-auto max-w-4xl space-y-6">
            <PageHeader title="New reconciliation" subtitle="Compares everything that is open on the account until the end of the period. Items left over from earlier periods are included." />

            <Card title="1. Account and period">
                <div className="grid gap-4 sm:grid-cols-[2fr_1fr_1fr]">
                    <Field label="Account">
                        {(id) => (
                            <div className="flex gap-2">
                                <select id={id} className={inputClass} value={accountId} onChange={(event) => setAccountId(event.target.value)}>
                                    <option value="">Choose an account</option>
                                    {accounts.data?.map((account) => <option key={account.id} value={account.id}>{account.name} ({account.currency})</option>)}
                                </select>
                                <RoleGuard allowedRoles={[ROLES.MAKER, ROLES.ADMIN]}>
                                    <Button onClick={() => setCreating(true)}>New</Button>
                                </RoleGuard>
                            </div>
                        )}
                    </Field>
                    <Field label="From">{(id) => <input id={id} type="date" className={inputClass} value={from} max={to} onChange={(event) => setPeriod([event.target.value, to])} />}</Field>
                    <Field label="To">{(id) => <input id={id} type="date" className={inputClass} value={to} min={from} onChange={(event) => setPeriod([from, event.target.value])} />}</Field>
                </div>
                <ErrorNote error={accounts.error} retry={accounts.refetch} />
            </Card>

            <Card title="2. Files">
                {accountId ? (
                    <div className="grid gap-6 sm:grid-cols-2">
                        <SideFiles key={`${accountId}-bank`} accountId={accountId} side="BANK" title="Bank statements" />
                        <SideFiles key={`${accountId}-erp`} accountId={accountId} side="ERP" title="Ledger exports" />
                    </div>
                ) : <p className="text-muted-foreground">Choose an account first.</p>}
            </Card>

            <ErrorNote error={start.error} />
            <div className="flex justify-end">
                <Button variant="primary" busy={start.isPending} disabled={!accountId || !from || !to} onClick={() => start.mutate()}>Start reconciliation</Button>
            </div>
            {creating && <NewAccountDialog onClose={() => setCreating(false)} onCreated={(id) => { setAccountId(id); setCreating(false) }} />}
        </div>
    )
}

function SideFiles({ accountId, side, title }: { accountId: string; side: Side; title: string }) {
    const [balances, setBalances] = useState({ openingBalance: '', closingBalance: '' })
    const files = useQuery({
        queryKey: ['batches', 'account', accountId], queryFn: () => listBatches({ accountId, size: 100 }), refetchInterval: 3_000,
    })
    const mine = files.data?.content.filter((batch) => batch.side === side) ?? []
    const complete = balances.openingBalance && balances.closingBalance
    const incomplete = !complete && (balances.openingBalance || balances.closingBalance)
    return (
        <div className="space-y-3">
            <h3 className="font-semibold">{title}</h3>
            <FileUpload target={{ accountId, side, ...(complete ? balances : {}) }} label={`Drop ${title.toLowerCase()} here or click`} disabled={!!incomplete} />
            <details>
                <summary className="py-1 text-muted-foreground">Check balances of a CSV or Excel file (optional)</summary>
                <div className="mt-2 grid grid-cols-2 gap-2">
                    {([['openingBalance', 'Opening balance'], ['closingBalance', 'Closing balance']] as const).map(([key, label]) => (
                        <Field key={key} label={label}>
                            {(id) => <input id={id} inputMode="decimal" pattern="-?\d+(\.\d{1,4})?" placeholder="0.00" className={inputClass} value={balances[key]}
                                onChange={(event) => setBalances({ ...balances, [key]: event.target.value })} />}
                        </Field>
                    ))}
                </div>
                {incomplete && <p className="mt-1 text-todo">Enter both balances or none.</p>}
            </details>
            <ErrorNote error={files.error} retry={files.refetch} />
            <ul className="space-y-1">
                {mine.map((batch) => (
                    <li key={batch.id} className="flex items-center justify-between gap-3">
                        <Link to={`/batch/${batch.id}`} className="min-w-0 break-all font-semibold text-primary underline-offset-3 hover:underline">{batch.fileName}</Link>
                        <StatusBadge status={batch.status} />
                    </li>
                ))}
            </ul>
        </div>
    )
}

function NewAccountDialog({ onClose, onCreated }: { onClose: () => void; onCreated: (id: string) => void }) {
    const queryClient = useQueryClient()
    const [form, setForm] = useState({ name: '', number: '', currency: 'EUR' })
    const mutation = useMutation({
        mutationFn: () => createAccount({ ...form, number: form.number || undefined }),
        onSuccess: async (account) => {
            await queryClient.invalidateQueries({ queryKey: ['accounts'] })
            onCreated(account.id)
        },
    })
    const set = (key: keyof typeof form) => (event: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [key]: event.target.value })
    return (
        <Dialog title="New account" onClose={onClose}>
            <form className="space-y-4" onSubmit={(event) => { event.preventDefault(); mutation.mutate() }}>
                <Field label="Name">{(id) => <input id={id} required maxLength={100} className={inputClass} value={form.name} onChange={set('name')} autoFocus />}</Field>
                <Field label="Account number (optional)">{(id) => <input id={id} maxLength={50} className={inputClass} value={form.number} onChange={set('number')} />}</Field>
                <Field label="Currency" hint="Used for files that do not name one">
                    {(id) => <input id={id} required pattern="[A-Z]{3}" title="Three capital letters, for example EUR" className={inputClass} value={form.currency} onChange={set('currency')} />}
                </Field>
                <ErrorNote error={mutation.error} />
                <div className="flex justify-end gap-2">
                    <Button onClick={onClose}>Cancel</Button>
                    <Button type="submit" variant="primary" busy={mutation.isPending}>Create</Button>
                </div>
            </form>
        </Dialog>
    )
}
