import { useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useParams } from 'react-router-dom'
import { getBatch, listTransactions } from '@/api/finops'
import { Amount, DownloadButton } from '@/components/finops/shared'
import { StatementReview } from '@/components/finops/StatementReview'
import { Badge, Card, DataTable, ErrorNote, Loading, PageHeader, StatusBadge } from '@/components/ui'
import { formatCurrency } from '@/lib/currency'
import { useAuth } from '@/hooks/useAuth'
import { useUserName } from '@/hooks/useLookups'
import { MAKERS } from '@/lib/constants'
import { formatDay, formatTime } from '@/lib/format'

export function BatchPage() {
    const { batchId = '' } = useParams()
    const [page, setPage] = useState(0)
    const userName = useUserName()
    const { roles } = useAuth()
    const canUpload = MAKERS.some((role) => roles.includes(role))
    const query = useQuery({
        queryKey: ['batch', batchId], queryFn: () => getBatch(batchId),
        refetchInterval: ({ state }) => (['IMPORTED', 'FAILED', 'NEEDS_REVIEW'].includes(state.data?.status ?? '') ? false : 1_500),
        // The worker may not know the file yet, a moment after the upload
        retry: 5, retryDelay: 1_000,
    })
    const batch = query.data
    const transactions = useQuery({
        queryKey: ['transactions', batchId, page], queryFn: () => listTransactions(batchId, page),
        placeholderData: keepPreviousData, enabled: batch?.status === 'IMPORTED',
    })
    if (query.error && !query.data) return <ErrorNote error={query.error} retry={query.refetch} />
    if (!batch) return <Loading />
    const currency = transactions.data?.content[0]?.currency
    return (
        <div className="space-y-6">
            <PageHeader title={batch.fileName} subtitle={
                <span className="flex flex-wrap items-center gap-2">
                    <StatusBadge status={batch.status} /> {batch.synthetic && <Badge>Demo</Badge>}
                    Uploaded {formatTime(batch.createdAt)} by {userName(batch.uploadedBy)}
                </span>
            }>
                {batch.status === 'IMPORTED' && <DownloadButton path={`/batches/${batch.id}/export.csv`}>CSV</DownloadButton>}
            </PageHeader>
            {batch.status === 'FAILED' && <ErrorNote error={`This file was not imported. ${batch.errorMessage ?? ''}`} />}
            {(batch.status === 'PENDING' || batch.status === 'PROCESSING') && <Card title={batch.status === 'PENDING' ? 'Waiting for a free worker' : 'The rows are being read'} sheet><Loading /></Card>}
            {batch.status === 'NEEDS_REVIEW' && <StatementReview batch={batch} canEdit={canUpload} />}
            {batch.status === 'IMPORTED' && (
                <Card sheet title={`${batch.totalRecords?.toLocaleString('en')} transactions`} actions={batch.closingBalance && currency && (
                    <span className="text-muted-foreground">
                        Balance checked: {batch.openingBalance && formatCurrency(batch.openingBalance, currency)} to {formatCurrency(batch.closingBalance, currency)}
                    </span>
                )}>
                    <DataTable label="Transactions" query={transactions} onPage={setPage} empty="The file has no transactions." columns={[
                        { header: 'Row', phone: 'label', cell: (row) => row.rowNumber, right: true },
                        { header: 'Date', cell: (row) => <span className="whitespace-nowrap">{formatDay(row.date)}</span> },
                        { header: 'Side', cell: (row) => (row.side === 'BANK' ? 'Bank' : 'Ledger') },
                        { header: 'Counterparty', phone: 'lead', cell: (row) => row.counterparty ?? '—' },
                        { header: 'Reference', cell: (row) => row.reference ?? '—' },
                        { header: 'Status', cell: (row) => <StatusBadge status={row.matchStatus} /> },
                        { header: 'Amount', phone: 'amount', cell: (row) => <Amount value={row.amount} currency={row.currency} />, right: true },
                    ]} />
                </Card>
            )}
        </div>
    )
}
