import { Link } from 'react-router-dom'
import { BatchStatusBadge } from './BatchStatusBadge'
import { formatDistanceToNow } from 'date-fns'
import { FileSpreadsheet, ArrowRight } from 'lucide-react'
import type { Batch } from '@/types/batch'

export function BatchCard({ batch }: { batch: Batch }) {
    const matchRate =
        batch.totalRecords > 0
            ? ((batch.matchedRecords / batch.totalRecords) * 100).toFixed(1)
            : '0.0'

    return (
        <Link
            to={`/batch/${batch.id}`}
            className="group flex items-center justify-between rounded-lg border border-border bg-card p-4 transition-all duration-200 hover:border-primary/30 hover:shadow-md"
        >
            <div className="flex items-center gap-4">
                <div className="flex h-10 w-10 items-center justify-center rounded-lg bg-primary/10 text-primary">
                    <FileSpreadsheet className="h-5 w-5" />
                </div>
                <div>
                    <p className="text-sm font-semibold text-foreground group-hover:text-primary transition-colors">
                        {batch.fileName}
                    </p>
                    <p className="text-xs text-muted-foreground">
                        {(batch.totalRecords ?? 0).toLocaleString()} records •{' '}
                        {formatDistanceToNow(new Date(batch.createdAt), { addSuffix: true })}
                    </p>
                </div>
            </div>

            <div className="flex items-center gap-4">
                {batch.status === 'COMPLETED' && (
                    <span className="font-mono text-sm font-semibold text-success">
                        {matchRate}%
                    </span>
                )}
                <BatchStatusBadge status={batch.status} />
                <ArrowRight className="h-4 w-4 text-muted-foreground opacity-0 transition-opacity group-hover:opacity-100" />
            </div>
        </Link>
    )
}
