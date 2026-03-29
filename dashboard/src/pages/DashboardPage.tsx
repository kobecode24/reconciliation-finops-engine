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
import { usePageTitle } from '@/hooks/usePageTitle'
import { useCallback, useMemo } from 'react'
import type { Batch } from '@/types/batch'

/**
 * Aggregate batches by creation date for the volume chart.
 * Groups batches by day-of-week from their createdAt timestamp.
 */
function aggregateBatchVolume(batches: Batch[]): { date: string; batches: number; records: number }[] {
    const dayMap = new Map<string, { batches: number; records: number }>()

    for (const batch of batches) {
        if (!batch.createdAt) continue
        const day = new Intl.DateTimeFormat('en-US', { weekday: 'short' }).format(new Date(batch.createdAt))
        const existing = dayMap.get(day) ?? { batches: 0, records: 0 }
        existing.batches += 1
        existing.records += Math.round(batch.totalRecords / 100) // scale for chart readability
        dayMap.set(day, existing)
    }

    // Return in chronological order (Mon→Sun)
    const order = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']
    return order
        .filter((d) => dayMap.has(d))
        .map((d) => ({ date: d, ...dayMap.get(d)! }))
}

export function DashboardPage() {
    const queryClient = useQueryClient()
    const { addNotification } = useStore()
    usePageTitle('Dashboard')
    const { data: stats, isLoading: statsLoading } = useBatchStats()
    const { data: batchesData, isLoading: batchesLoading } = useBatches({
        page: 0,
        size: 5,
    })

    // Fetch more batches for the volume chart (last 50 for weekly aggregation)
    const { data: volumeBatchesData } = useBatches({
        page: 0,
        size: 50,
    })

    // WebSocket handler — invalidate queries + populate notification center
    const handleWebSocketMessage = useCallback(
        (msg: WebSocketMessage) => {
            queryClient.invalidateQueries({ queryKey: ['batches'] })
            queryClient.invalidateQueries({ queryKey: ['batchStats'] })

            const notifMap: Record<string, { title: string; severity: 'info' | 'success' | 'warning' | 'error' }> = {
                BATCH_STATUS_UPDATE: { title: 'Batch Updated', severity: 'info' },
                BATCH_COMPLETED: { title: 'Batch Completed', severity: 'success' },
                BATCH_FAILED: { title: 'Batch Failed', severity: 'error' },
                RECONCILIATION_PROGRESS: { title: 'Reconciliation Progress', severity: 'info' },
                DISCREPANCY_DETECTED: { title: 'Discrepancy Detected', severity: 'warning' },
            }

            const info = notifMap[msg.type] ?? { title: msg.type, severity: 'info' as const }

            addNotification({
                type: msg.type,
                title: info.title,
                message: `Batch ${msg.batchId?.slice(0, 8) ?? '?'}… — ${msg.status ?? msg.type}`,
                severity: info.severity,
                timestamp: msg.timestamp ?? new Date().toISOString(),
            })
        },
        [queryClient, addNotification]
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

    // P1.7: Compute real unmatched count from stats
    const matchedCount = stats
        ? Math.round(stats.totalReconciled * parseFloat(stats.matchRate || '0') / 100)
        : 0
    const unmatchedCount = stats
        ? Math.max(0, stats.totalReconciled - matchedCount - stats.discrepancyCount)
        : 0

    // P1.6: Aggregate real batch data for volume chart
    const volumeData = useMemo(
        () => aggregateBatchVolume(volumeBatchesData?.content ?? []),
        [volumeBatchesData]
    )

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
                            matched={matchedCount}
                            unmatched={unmatchedCount}
                            discrepancy={stats?.discrepancyCount ?? 0}
                        />
                    </div>
                </div>

                <div className="rounded-xl border border-border bg-card p-6">
                    <h3 className="mb-4 text-sm font-semibold text-foreground">
                        Batch Volume (7 Days)
                    </h3>
                    <div className="h-64">
                        <BatchVolumeChart data={volumeData} />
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
