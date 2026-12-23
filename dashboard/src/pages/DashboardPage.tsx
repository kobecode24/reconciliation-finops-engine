import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { createDemo, getStats, listRuns } from '@/api/finops'
import { ReconciliationPieChart } from '@/components/charts/ReconciliationPieChart'
import { RoleGuard } from '@/components/layout/RoleGuard'
import { Button, Card, DataTable, Dialog, ErrorNote, Field, Loading, PageHeader, StatusBadge } from '@/components/ui'
import { MAKERS } from '@/lib/constants'
import { formatTime } from '@/lib/format'
import { buttonClass, inputClass } from '@/lib/styles'

const FORMATS = {
    MT940: 'SWIFT MT940', CAMT053: 'ISO 20022 camt.053', BAI2: 'BAI2 (US)', NACHA: 'NACHA (US)', ABA: 'ABA (Australia)',
    CFONB120: 'CFONB 120 (France)', CNAB: 'CNAB 240 (Brazil)', CSV: 'CSV', XLSX: 'Excel',
}

export function DashboardPage() {
    const [demo, setDemo] = useState(false)
    const stats = useQuery({ queryKey: ['stats'], queryFn: getStats, refetchInterval: 15_000 })
    const runs = useQuery({ queryKey: ['runs', 'latest'], queryFn: () => listRuns({ size: 5 }), refetchInterval: 15_000 })
    const data = stats.data

    return (
        <div className="space-y-6">
            <PageHeader title="Dashboard" subtitle="What is reconciled and what still needs you">
                <RoleGuard allowedRoles={MAKERS}>
                    <Button onClick={() => setDemo(true)}>Demo data</Button>
                    <Link to="/runs/new" className={buttonClass('primary')}>New reconciliation</Link>
                </RoleGuard>
            </PageHeader>

            <ErrorNote error={stats.error} />
            {data ? (
                <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
                    <Tile label="Match rate" value={data.matchRate === null ? '—' : `${data.matchRate}%`}
                        note={`of ${data.transactions.toLocaleString('en')} transactions`} to="/runs" />
                    <Tile label="Waiting for review" value={data.pendingReviews} note="proposed matches" to="/review" />
                    <Tile label="Open items" value={data.openItems} note={`${data.overdueItems} overdue`} alert={data.overdueItems > 0} to="/breaks" />
                    <Tile label="Failed files" value={data.failedBatches} note={`of ${data.totalBatches} files`} alert={data.failedBatches > 0} to="/files" />
                </div>
            ) : !stats.error && <Loading />}

            <div className="grid gap-6 lg:grid-cols-3">
                <Card title="Transactions">
                    <div className="h-64">
                        {data && <ReconciliationPieChart matched={data.matched} discrepancy={data.discrepancies}
                            unmatched={data.transactions - data.matched - data.discrepancies} />}
                    </div>
                </Card>
                <Card title="Latest reconciliations" className="lg:col-span-2"
                    actions={<Link to="/runs" className="text-xs text-primary hover:underline">All</Link>}>
                    <DataTable query={runs} empty="No reconciliation yet. Start one, or create demo data." columns={[
                        { header: 'Name', cell: (run) => <Link className="text-primary hover:underline" to={`/runs/${run.id}`}>{run.name}</Link> },
                        { header: 'Status', cell: (run) => <StatusBadge status={run.signedOffAt ? 'SIGNED_OFF' : run.status} /> },
                        { header: 'Matched', cell: (run) => run.matched, right: true },
                        { header: 'Open', cell: (run) => run.open, right: true },
                        { header: 'Started', cell: (run) => formatTime(run.createdAt) },
                    ]} />
                </Card>
            </div>
            {demo && <DemoDialog onClose={() => setDemo(false)} />}
        </div>
    )
}

function Tile({ label, value, note, to, alert }: { label: string; value: string | number; note: string; to: string; alert?: boolean }) {
    return (
        <Link to={to} className="rounded-xl border border-border bg-card p-5 transition-colors hover:border-primary/50">
            <p className="text-xs font-medium text-muted-foreground">{label}</p>
            <p className="mt-2 text-3xl font-bold tabular-nums text-foreground">{typeof value === 'number' ? value.toLocaleString('en') : value}</p>
            <p className={alert ? 'mt-1 text-xs text-red-700 dark:text-red-400' : 'mt-1 text-xs text-muted-foreground'}>{note}</p>
        </Link>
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
                <div className="space-y-4 text-sm">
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
                    <p className="text-sm text-muted-foreground">Invented companies and payments. No real data is used.</p>
                    <Field label="Format of the bank file">
                        {(id) => (
                            <select id={id} className={inputClass} value={format} onChange={(event) => setFormat(event.target.value)}>
                                {Object.entries(FORMATS).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
                            </select>
                        )}
                    </Field>
                    <label className="flex items-center gap-2 text-sm">
                        <input type="checkbox" className="h-4 w-4 accent-primary" checked={broken} onChange={(event) => setBroken(event.target.checked)} />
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
