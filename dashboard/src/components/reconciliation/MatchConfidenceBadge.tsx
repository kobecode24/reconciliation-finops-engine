import { cn } from '@/lib/utils'
import type { MatchStatus } from '@/types/transaction'

const statusConfig: Record<
    MatchStatus,
    { label: string; className: string }
> = {
    MATCHED: {
        label: 'Matched',
        className: 'bg-success/15 text-success',
    },
    UNMATCHED: {
        label: 'Unmatched',
        className: 'bg-muted text-muted-foreground',
    },
    DISCREPANCY: {
        label: 'Discrepancy',
        className: 'bg-destructive/15 text-destructive',
    },
    MANUAL_REVIEW: {
        label: 'Manual Review',
        className: 'bg-warning/15 text-warning',
    },
    AI_SUGGESTED: {
        label: 'AI Suggested',
        className: 'bg-primary/15 text-primary',
    },
    APPROVED: {
        label: 'Approved',
        className: 'bg-success/15 text-success',
    },
    REJECTED: {
        label: 'Rejected',
        className: 'bg-destructive/15 text-destructive',
    },
    CANCELLED: {
        label: 'Cancelled',
        className: 'bg-muted text-muted-foreground',
    },
    FAILED: {
        label: 'Failed',
        className: 'bg-destructive/15 text-destructive',
    },
}

export function MatchConfidenceBadge({
    status,
    confidence,
}: {
    status: MatchStatus
    confidence?: string | null
}) {
    const config = statusConfig[status]

    return (
        <div className="flex items-center gap-2">
            <span
                className={cn(
                    'inline-flex items-center rounded-full px-2 py-0.5 text-xs font-semibold',
                    config.className
                )}
            >
                {config.label}
            </span>
            {confidence && status === 'MATCHED' && (
                <span className="font-mono text-xs text-muted-foreground">
                    {Number(confidence).toFixed(0)}%
                </span>
            )}
        </div>
    )
}
