import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { createDemo, getStats, listBreaks, listPending, listRuns } from '@/api/finops'
import type { Break, Match, Stats } from '@/api/types'
import { RunItem } from '@/components/finops/Reconciliations'
import { OpenRow, PairRow, Sides } from '@/components/finops/Sides'
import { RoleGuard } from '@/components/layout/RoleGuard'
import { Button, Card, Dialog, Empty, ErrorNote, Field, Loading, PageHeader, type ListQuery } from '@/components/ui'
import { MAKERS } from '@/lib/constants'
import { buttonClass, inputClass, linkClass } from '@/lib/styles'

const FORMATS = {
    MT940: 'SWIFT MT940', CAMT053: 'ISO 20022 camt.053', BAI2: 'BAI2 (US)', NACHA: 'NACHA (US)', ABA: 'ABA (Australia)',
    CFONB120: 'CFONB 120 (France)', CNAB: 'CNAB 240 (Brazil)', CSV: 'CSV', XLSX: 'Excel',
}
const count = (value: number, one: string, many: string) => `${value.toLocaleString('en')} ${value === 1 ? one : many}`

/** The state of everything in two sentences */
function summary(stats: Stats): string {
    if (stats.transactions === 0) return 'What is reconciled and what still needs you.'
    const waiting = stats.pendingReviews || stats.openItems
        ? `${count(stats.pendingReviews, 'proposal waits', 'proposals wait')} for a second person, ${count(stats.openItems, 'item is', 'items are')} open.`
        : 'Nothing waits for a person.'
    return `${waiting} ${stats.matchRate}% of ${count(stats.transactions, 'row is', 'rows are')} matched.`
}

export function DashboardPage() {
    const [demo, setDemo] = useState(false)
    const stats = useQuery({ queryKey: ['stats'], queryFn: getStats, refetchInterval: 15_000 })
    const runs = useQuery({ queryKey: ['runs', 'latest'], queryFn: () => listRuns({ size: 5 }), refetchInterval: 15_000 })
    const pending = useQuery({ queryKey: ['review', 'first'], queryFn: () => listPending('', 0, 3), refetchInterval: 15_000 })
    const open = useQuery({ queryKey: ['breaks', 'first'], queryFn: () => listBreaks({ status: 'OPEN', size: 12 }), refetchInterval: 15_000 })
    // Shown together, otherwise each part pushes the next one down while somebody wants to click on it
    const waiting = [stats, runs, pending, open].some((query) => query.isPending)
    return (
        <div className="space-y-7">
            <PageHeader title="Dashboard" subtitle={!waiting && stats.data ? summary(stats.data) : 'What is reconciled and what still needs you.'}>
                <RoleGuard allowedRoles={MAKERS}>
                    <Button onClick={() => setDemo(true)}>Demo data</Button>
                    <Link to="/runs/new" className={buttonClass('primary')}>New reconciliation</Link>
                </RoleGuard>
            </PageHeader>
            <ErrorNote error={stats.error} retry={stats.refetch} />
            {!waiting && stats.data && (stats.data.overdueItems > 0 || stats.data.failedBatches > 0) && (
                <p className="rounded-lg bg-todo-soft px-4 py-3">
                    {stats.data.overdueItems > 0 && <><Link to="/breaks?overdue=1" className="font-semibold underline">{count(stats.data.overdueItems, 'open item is', 'open items are')} overdue</Link>. </>}
                    {stats.data.failedBatches > 0 && <><Link to="/files?status=FAILED" className="font-semibold underline">{count(stats.data.failedBatches, 'file was', 'files were')} not imported</Link>.</>}
                </p>
            )}
            {waiting ? <Card sheet><Loading rows={8} /></Card> : <div className="grid items-start gap-7 xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
                <NeedsAPerson pending={pending} open={open} />
                <Card sheet title="Latest reconciliations" actions={<Link to="/runs" className={linkClass}>All</Link>}>
                    {runs.data ? runs.data.content.length
                        ? <ul className="divide-y divide-border">{runs.data.content.map((run) => <RunItem key={run.id} run={run} />)}</ul>
                        : <Empty title="No reconciliation yet. Start one, or create demo data." />
                        : runs.error ? <div className="p-4"><ErrorNote error={runs.error} retry={runs.refetch} /></div> : <Loading rows={3} />}
                </Card>
            </div>}
            {demo && <DemoDialog onClose={() => setDemo(false)} />}
        </div>
    )
}

/** First what only needs a yes or no, then the items that wait the longest */
function NeedsAPerson({ pending, open }: { pending: ListQuery<Match>; open: ListQuery<Break> }) {
    const proposals = pending.data?.content ?? []
    const items = (open.data?.content ?? []).filter((item) => item.matchStatus !== 'PROPOSED').slice(0, 6 - proposals.length)
    const error = pending.error ?? open.error
    const loaded = pending.data && open.data
    return (
        <Card sheet title="Needs a person" actions={loaded && (
            <span className="flex gap-4">
                <Link to="/review" className={linkClass}>All proposals</Link><Link to="/breaks" className={linkClass}>All open items</Link>
            </span>
        )}>
            {!loaded ? error ? <div className="p-4"><ErrorNote error={error} retry={() => { void pending.refetch?.(); void open.refetch?.() }} /></div> : <Loading />
                : proposals.length + items.length === 0 ? <Empty title="Nothing waits for you">New proposals and open items appear here after a reconciliation.</Empty> : (
                    <Sides label="Needs a person">
                        {proposals.map((match) => <PairRow key={match.id} match={match} />)}
                        {items.map((item) => <OpenRow key={item.id} item={item} />)}
                    </Sides>
                )}
        </Card>
    )
}

function DemoDialog({ onClose }: { onClose: () => void }) {
    const queryClient = useQueryClient()
    const [format, setFormat] = useState('MT940')
    const [broken, setBroken] = useState(false)
    const mutation = useMutation({
        mutationFn: () => createDemo(format, broken),
        onSuccess: () => queryClient.invalidateQueries(),
    })
    return (
        <Dialog title="Create demo data" onClose={onClose}>
            {mutation.data ? (
                <div className="space-y-4">
                    <p>
                        The account <strong>{mutation.data.accountName}</strong> with a bank statement and a ledger export is on its way.
                        {broken ? ' The import of the bank file will fail, see Files.' : ' The reconciliation starts by itself.'}
                    </p>
                    <div className="flex justify-end gap-2">
                        <Link to={broken ? '/files' : '/runs'} className={buttonClass('primary')}>{broken ? 'To the files' : 'To the reconciliations'}</Link>
                    </div>
                </div>
            ) : (
                <form className="space-y-4" onSubmit={(event) => { event.preventDefault(); mutation.mutate() }}>
                    <p className="text-muted-foreground">Invented companies and payments. No real data is used.</p>
                    <Field label="Format of the bank file">
                        {(id) => (
                            <select id={id} className={inputClass} value={format} onChange={(event) => setFormat(event.target.value)}>
                                {Object.entries(FORMATS).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
                            </select>
                        )}
                    </Field>
                    <label className="flex min-h-10 items-center gap-2.5">
                        <input type="checkbox" className="h-5 w-5 shrink-0" checked={broken} onChange={(event) => setBroken(event.target.checked)} />
                        Damage the bank file, to see how errors are reported
                    </label>
                    <ErrorNote error={mutation.error} />
                    <div className="flex justify-end gap-2">
                        <Button onClick={onClose}>Cancel</Button>
                        <Button type="submit" variant="primary" busy={mutation.isPending}>Create</Button>
                    </div>
                </form>
            )}
        </Dialog>
    )
}
