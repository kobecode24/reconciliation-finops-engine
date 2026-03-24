import {
    Activity,
    AlertTriangle,
    CheckCircle2,
    Clock,
    Upload,
    RefreshCw,
} from 'lucide-react'
import { Link } from 'react-router-dom'
import { cn } from '@/lib/utils'
import { useBatches, useBatchStats } from '@/hooks/useBatches'
import { useRealtimeUpdates } from '@/hooks/useWebSocket'
import { useQueryClient } from '@tanstack/react-query'
import { ReconciliationPieChart } from '@/components/charts/ReconciliationPieChart'
import { BatchVolumeChart } from '@/components/charts/BatchVolumeChart'
import { BatchCard } from '@/components/batch/BatchCard'
import { useStore } from '@/store/useStore'
import type { WebSocketMessage } from '@/types/websocket'
import { useCallback } from 'react'

// Demo data for charts when API is not connected
const DEMO_VOLUME_DATA = [
    { date: 'Mon', batches: 12, records: 45 },
    { date: 'Tue', batches: 18, records: 72 },
    { date: 'Wed', batches: 15, records: 58 },
    { date: 'Thu', batches: 22, records: 91 },
    { date: 'Fri', batches: 19, records: 67 },
    { date: 'Sat', batches: 8, records: 24 },
    { date: 'Sun', batches: 5, records: 15 },
]

export function DashboardPage() {
    const queryClient = useQueryClient()
    const { incrementUnread } = useStore()
    const { data: stats, isLoading: statsLoading } = useBatchStats()
    const { data: batchesData, isLoading: batchesLoading } = useBatches({
        page: 0,
        size: 5,
    })

    // WebSocket handler — invalidate queries on real-time updates
    const handleWebSocketMessage = useCallback(
        (msg: WebSocketMessage) => {
            if (
                msg.type === 'BATCH_STATUS_UPDATE' ||
                msg.type === 'BATCH_COMPLETED' ||
                msg.type === 'BATCH_FAILED'
            ) {
                queryClient.invalidateQueries({ queryKey: ['batches'] })
                queryClient.invalidateQueries({ queryKey: ['batchStats'] })
                incrementUnread()
            }
        },
        [queryClient, incrementUnread]
    )

    useRealtimeUpdates(handleWebSocketMessage)

    const kpiCards = [
        {
            label: 'Total Batches',
            value: stats?.totalBatches?.toLocaleString() ?? '—',
            icon: Activity,
            color: 'text-primary',
            bgColor: 'bg-primary/10',
            trend: stats ? `${stats.completedBatches} completed` : undefined,
        },
        {
            label: 'Match Rate',
            value: stats?.matchRate ? `${stats.matchRate}%` : '—',
            icon: CheckCircle2,
            color: 'text-success',
            bgColor: 'bg-success/10',
            trend: stats
                ? `${stats.totalReconciled.toLocaleString()} reconciled`
                : undefined,
        },
        {
            label: 'Processing',
            value: stats?.processingBatches?.toString() ?? '—',
            icon: Clock,
            color: 'text-warning',
            bgColor: 'bg-warning/10',
            trend: 'Active batches',
        },
        {
            label: 'Discrepancies',
            value: stats?.discrepancyCount?.toLocaleString() ?? '—',
            icon: AlertTriangle,
            color: 'text-destructive',
            bgColor: 'bg-destructive/10',
            trend: 'Requires attention',
        },
    ]

    const recentBatches = batchesData?.content ?? []

    return (
        <div className="space-y-8">
            {/* Page Header */}
            <div className="flex items-center justify-between">
                <div>
                    <h1 className="text-3xl font-bold tracking-tight text-foreground">
                        Dashboard
                    </h1>
                    <p className="mt-1 text-sm text-muted-foreground">
                        Overview of your reconciliation operations
                    </p>
                </div>
                <Link
                    to="/upload"
                    className="inline-flex items-center gap-2 rounded-lg bg-primary px-4 py-2.5 text-sm font-semibold text-primary-foreground shadow-lg transition-all hover:bg-primary/90 hover:shadow-xl active:scale-[0.98]"
                >
                    <Upload className="h-4 w-4" />
                    Upload Batch
                </Link>
            </div>

            {/* KPI Cards */}
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
                {kpiCards.map((stat) => (
                    <div
                        key={stat.label}
                        className={cn(
                            'group relative overflow-hidden rounded-xl border border-border bg-card p-6 shadow-sm transition-all duration-300 hover:shadow-md hover:border-primary/30',
                            statsLoading && 'animate-pulse'
                        )}
                    >
                        <div className="absolute inset-x-0 top-0 h-0.5 bg-gradient-to-r from-transparent via-primary to-transparent opacity-0 transition-opacity group-hover:opacity-100" />

                        <div className="flex items-start justify-between">
                            <div>
                                <p className="text-sm font-medium text-muted-foreground">
                                    {stat.label}
                                </p>
                                <p className="mt-2 text-3xl font-bold tracking-tight text-foreground font-mono">
                                    {stat.value}
                                </p>
                                {stat.trend && (
                                    <p className="mt-1 text-xs text-muted-foreground">
                                        {stat.trend}
                                    </p>
                                )}
                            </div>
                            <div className={cn('rounded-lg p-2.5', stat.bgColor)}>
                                <stat.icon className={cn('h-5 w-5', stat.color)} />
                            </div>
                        </div>
                    </div>
                ))}
            </div>

            {/* Charts */}
            <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
                <div className="rounded-xl border border-border bg-card p-6">
                    <h3 className="mb-4 text-sm font-semibold text-foreground">
                        Reconciliation Distribution
                    </h3>
                    <div className="h-64">
                        <ReconciliationPieChart
                            matched={stats?.totalReconciled ?? 0}
                            unmatched={0}
                            discrepancy={stats?.discrepancyCount ?? 0}
                        />
                    </div>
                </div>

                <div className="rounded-xl border border-border bg-card p-6">
                    <h3 className="mb-4 text-sm font-semibold text-foreground">
                        Batch Volume (7 Days)
                    </h3>
                    <div className="h-64">
                        <BatchVolumeChart data={DEMO_VOLUME_DATA} />
                    </div>
                </div>
            </div>

            {/* Recent Batches */}
            <div className="rounded-xl border border-border bg-card p-6">
                <div className="mb-4 flex items-center justify-between">
                    <h3 className="text-sm font-semibold text-foreground">
                        Recent Batches
                    </h3>
                    <Link
                        to="/reconciliation"
                        className="text-xs font-medium text-primary hover:underline"
                    >
                        View all →
                    </Link>
                </div>

                {batchesLoading ? (
                    <div className="flex items-center justify-center py-8">
                        <RefreshCw className="h-5 w-5 animate-spin text-muted-foreground" />
                    </div>
                ) : recentBatches.length > 0 ? (
                    <div className="space-y-2">
                        {recentBatches.map((batch) => (
                            <BatchCard key={batch.id} batch={batch} />
                        ))}
                    </div>
                ) : (
                    <div className="flex flex-col items-center justify-center py-8 text-center">
                        <Activity className="mb-3 h-8 w-8 text-muted-foreground/40" />
                        <p className="text-sm text-muted-foreground">
                            No batches yet. Upload a CSV to get started.
                        </p>
                        <Link
                            to="/upload"
                            className="mt-3 inline-flex items-center gap-1 text-xs font-medium text-primary hover:underline"
                        >
                            <Upload className="h-3 w-3" />
                            Upload your first batch
                        </Link>
                    </div>
                )}
            </div>
        </div>
    )
}
