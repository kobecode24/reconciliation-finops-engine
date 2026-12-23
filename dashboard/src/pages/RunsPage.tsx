import { useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { listRuns } from '@/api/finops'
import { RoleGuard } from '@/components/layout/RoleGuard'
import { Card, DataTable, PageHeader, StatusBadge } from '@/components/ui'
import { MAKERS } from '@/lib/constants'
import { useAccounts, useUserName } from '@/hooks/useLookups'
import { formatTime } from '@/lib/format'
import { buttonClass, inputClass } from '@/lib/styles'
import { cn } from '@/lib/utils'

export function RunsPage() {
    const [page, setPage] = useState(0)
    const [accountId, setAccountId] = useState('')
    const accounts = useAccounts()
    const userName = useUserName()
    const runs = useQuery({
        queryKey: ['runs', accountId, page], queryFn: () => listRuns({ accountId, page }),
        placeholderData: keepPreviousData, refetchInterval: 10_000,
    })

    return (
        <div className="space-y-6">
            <PageHeader title="Reconciliations" subtitle="Bank statements compared with the ledger">
                <RoleGuard allowedRoles={MAKERS}>
                    <Link to="/runs/new" className={buttonClass('primary')}>New reconciliation</Link>
                </RoleGuard>
            </PageHeader>
            <Card actions={
                <select aria-label="Account" className={cn(inputClass, 'max-w-60')} value={accountId}
                    onChange={(event) => { setAccountId(event.target.value); setPage(0) }}>
                    <option value="">All accounts</option>
                    {accounts.data?.map((account) => <option key={account.id} value={account.id}>{account.name}</option>)}
                </select>
            }>
                <DataTable query={runs} onPage={setPage} empty="No reconciliation yet." columns={[
                    { header: 'Name', cell: (run) => <Link className="font-medium text-primary hover:underline" to={`/runs/${run.id}`}>{run.name}</Link> },
                    { header: 'Status', cell: (run) => <StatusBadge status={run.signedOffAt ? 'SIGNED_OFF' : run.status} /> },
                    { header: 'Matched', cell: (run) => run.matched, right: true },
                    { header: 'Differences', cell: (run) => run.discrepancies, right: true },
                    { header: 'To decide', cell: (run) => run.pending, right: true },
                    { header: 'Open', cell: (run) => run.open, right: true },
                    { header: 'Started', cell: (run) => `${formatTime(run.createdAt)}, ${userName(run.createdBy)}` },
                ]} />
            </Card>
        </div>
    )
}
