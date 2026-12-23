import { useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { listBatches } from '@/api/finops'
import { FileUpload } from '@/components/finops/FileUpload'
import { RoleGuard } from '@/components/layout/RoleGuard'
import { Badge, Card, DataTable, PageHeader, StatusBadge } from '@/components/ui'
import { MAKERS } from '@/lib/constants'
import { useAccounts, useUserName } from '@/hooks/useLookups'
import { formatTime } from '@/lib/format'
import { inputClass } from '@/lib/styles'
import { cn } from '@/lib/utils'

export function FilesPage() {
    const [filter, setFilter] = useState({ search: '', status: '', accountId: '', from: '', to: '' })
    const [page, setPage] = useState(0)
    const accounts = useAccounts()
    const userName = useUserName()
    const query = useQuery({
        queryKey: ['batches', filter, page], queryFn: () => listBatches({ ...filter, page }), placeholderData: keepPreviousData, refetchInterval: 5_000,
    })
    const change = (part: Partial<typeof filter>) => { setFilter({ ...filter, ...part }); setPage(0) }
    return (
        <div className="space-y-6">
            <PageHeader title="Files" subtitle="Everything that was uploaded or picked up" />
            <RoleGuard allowedRoles={MAKERS}>
                <Card title="Upload one file with both sides">
                    <p className="mb-3 text-sm text-muted-foreground">
                        A CSV or Excel file with a column <code>source_type</code> (BANK or ERP) is reconciled right away.
                        For separate bank and ledger files, start a <Link to="/runs/new" className="text-primary hover:underline">new reconciliation</Link>.
                    </p>
                    <FileUpload target={{}} />
                </Card>
            </RoleGuard>
            <Card>
                <div className="mb-4 flex flex-wrap gap-2">
                    <input aria-label="Search by name" type="search" placeholder="Search by name" className={cn(inputClass, 'w-auto')} value={filter.search} onChange={(event) => change({ search: event.target.value })} />
                    <select aria-label="Status" className={cn(inputClass, 'w-auto')} value={filter.status} onChange={(event) => change({ status: event.target.value })}>
                        <option value="">All states</option><option value="IMPORTED">Imported</option><option value="FAILED">Failed</option>
                        <option value="NEEDS_REVIEW">Check rows</option><option value="PROCESSING">Importing</option><option value="PENDING">Waiting</option>
                    </select>
                    <select aria-label="Account" className={cn(inputClass, 'w-auto max-w-60')} value={filter.accountId} onChange={(event) => change({ accountId: event.target.value })}>
                        <option value="">All accounts</option>
                        {accounts.data?.map((account) => <option key={account.id} value={account.id}>{account.name}</option>)}
                    </select>
                    <input aria-label="Uploaded from" type="date" className={cn(inputClass, 'w-auto')} value={filter.from} onChange={(event) => change({ from: event.target.value })} />
                    <input aria-label="Uploaded until" type="date" className={cn(inputClass, 'w-auto')} value={filter.to} onChange={(event) => change({ to: event.target.value })} />
                </div>
                <DataTable query={query} onPage={setPage} empty="No files." columns={[
                    { header: 'File', cell: (batch) => (
                        <span className="flex items-center gap-2">
                            <Link className="font-medium text-primary hover:underline" to={`/batch/${batch.id}`}>{batch.fileName}</Link>
                            {batch.synthetic && <Badge>Demo</Badge>}
                        </span>
                    ) },
                    { header: 'Account', cell: (batch) => accounts.data?.find((account) => account.id === batch.accountId)?.name ?? '—' },
                    { header: 'Side', cell: (batch) => (batch.side === 'BANK' ? 'Bank' : batch.side === 'ERP' ? 'Ledger' : 'Both') },
                    { header: 'Format', cell: (batch) => batch.fileType },
                    { header: 'Status', cell: (batch) => <StatusBadge status={batch.status} /> },
                    { header: 'Rows', cell: (batch) => batch.totalRecords?.toLocaleString('en') ?? '—', right: true },
                    { header: 'Uploaded', cell: (batch) => `${formatTime(batch.createdAt)}, ${userName(batch.uploadedBy)}` },
                ]} />
            </Card>
        </div>
    )
}
