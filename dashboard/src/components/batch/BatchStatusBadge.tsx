import { cn } from '@/lib/utils'
import type { BatchStatus } from '@/types/batch'

const statusConfig: Record<
    BatchStatus,
    { label: string; className: string; dotClass: string }
> = {
    PENDING: {
        label: 'Pending',
        className: 'bg-muted text-muted-foreground',
        dotClass: 'bg-muted-foreground',
    },
    PROCESSING: {
        label: 'Processing',
        className: 'bg-warning/15 text-warning',
        dotClass: 'bg-warning animate-pulse',
    },
    VALIDATING: {
        label: 'Validating',
        className: 'bg-warning/15 text-warning',
        dotClass: 'bg-warning animate-pulse',
    },
    MATCHED: {
        label: 'Matching',
        className: 'bg-warning/15 text-warning',
        dotClass: 'bg-warning animate-pulse',
    },
    AWAITING_REVIEW: {
        label: 'Awaiting review',
        className: 'bg-primary/15 text-primary',
        dotClass: 'bg-primary',
    },
    COMPLETED: {
        label: 'Completed',
        className: 'bg-success/15 text-success',
        dotClass: 'bg-success',
    },
    FAILED: {
        label: 'Failed',
        className: 'bg-destructive/15 text-destructive',
        dotClass: 'bg-destructive',
    },
}

export function BatchStatusBadge({ status }: { status: BatchStatus }) {
    const config = statusConfig[status] ?? statusConfig.PENDING

    return (
        <span
            className={cn(
                'inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-xs font-semibold',
                config.className
            )}
        >
            <span className={cn('h-1.5 w-1.5 rounded-full', config.dotClass)} />
            {config.label}
        </span>
    )
}
