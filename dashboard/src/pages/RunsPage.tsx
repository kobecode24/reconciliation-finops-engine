import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { listRuns } from '@/api/finops'
import { RunItem } from '@/components/finops/Reconciliations'
import { RoleGuard } from '@/components/layout/RoleGuard'
import { Card, Empty, ErrorNote, Loading, PageHeader, Paging } from '@/components/ui'
import { useFilter } from '@/hooks/useFilter'
import { useAccounts, useUserName } from '@/hooks/useLookups'
import { MAKERS } from '@/lib/constants'
import { buttonClass, inputClass } from '@/lib/styles'
import { cn } from '@/lib/utils'

const USUAL = { accountId: '' }

export function RunsPage() {
    const { filter: { accountId }, page, change, setPage } = useFilter(USUAL)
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
            <select aria-label="Account" className={cn(inputClass, 'max-w-80')} value={accountId}
                onChange={(event) => change({ accountId: event.target.value })}>
                <option value="">All accounts</option>
                {accounts.data?.map((account) => <option key={account.id} value={account.id}>{account.name}</option>)}
            </select>
            <Card sheet>
                {runs.data ? runs.data.content.length ? (
                    <>
                        <ul className="divide-y divide-border">{runs.data.content.map((run) => <RunItem key={run.id} run={run} by={userName(run.createdBy)} />)}</ul>
                        <Paging page={runs.data.page} onPage={setPage} />
                    </>
                ) : <Empty title="No reconciliation yet">Upload a bank statement and an export of the ledger, then start the first one.</Empty>
                    : runs.error ? <div className="p-4"><ErrorNote error={runs.error} retry={runs.refetch} /></div> : <Loading />}
            </Card>
        </div>
    )
}
