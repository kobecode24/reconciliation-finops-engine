import { useParams, Link } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { fetchBatch, fetchTransactions } from '@/services/batchService'
import { exportBatchCsv, isExportInProgress } from '@/services/exportService'
import { ReconciliationTable } from '@/components/reconciliation/ReconciliationTable'
import { DiscrepancyPanel } from '@/components/reconciliation/DiscrepancyPanel'
import type { Transaction } from '@/types/transaction'
import { BATCH_STATUS_COLORS } from '@/lib/constants'
import { cn } from '@/lib/utils'
import {
    ArrowLeft,
    Download,
    FileText,
    User,
    HardDrive,
    Clock,
    CheckCircle2,
    AlertTriangle,
    XCircle,
    Loader2,
} from 'lucide-react'
import { usePageTitle } from '@/hooks/usePageTitle'

/**
 * Dedicated Batch Detail Page (P0.4).
 *
 * Displays full batch metadata and its transaction table.
 * Replaces the previous pattern where `/batch/:batchId` re-rendered ReconciliationPage.
 *
 * Features:
 * - Full batch metadata card (status, file info, record counts, creator, timestamps)
 * - Embedded ReconciliationTable for the batch's transactions
 * - CSV export button with single-export-at-a-time enforcement (Claim F)
 * - DiscrepancyPanel for inspecting individual transactions
 */
export function BatchDetailPage() {
    usePageTitle('Batch Detail')
    const { batchId } = useParams<{ batchId: string }>()
    const [selectedTx, setSelectedTx] = useState<Transaction | null>(null)
    const [exportLoading, setExportLoading] = useState(false)
    const [exportError, setExportError] = useState<string | null>(null)

    const {
        data: batch,
        isLoading: batchLoading,
        error: batchError,
    } = useQuery({
        queryKey: ['batch', batchId],
        queryFn: () => fetchBatch(batchId!),
        enabled: !!batchId,
    })

    const { data: txData, isLoading: txLoading } = useQuery({
        queryKey: ['transactions', batchId],
        queryFn: () => fetchTransactions(batchId!, { size: 10000 }),
        enabled: !!batchId,
    })

    const transactions = txData?.content ?? []

    // ── Export Handler (Claim F: single-export-at-a-time) ────────
    const handleExport = async () => {
        if (!batchId || isExportInProgress()) return

        setExportLoading(true)
        setExportError(null)
        try {
            await exportBatchCsv(batchId)
        } catch (err) {
            setExportError(
                err instanceof Error ? err.message : 'Export failed'
            )
        } finally {
            setExportLoading(false)
        }
    }

    // ── Loading State ────────────────────────────────────────────
    if (batchLoading) {
        return (
            <div className="flex items-center justify-center py-24">
                <Loader2 className="h-8 w-8 animate-spin text-primary" />
            </div>
        )
    }

    // ── Error State ──────────────────────────────────────────────
    if (batchError || !batch) {
        return (
            <div className="space-y-4">
                <Link
                    to="/reconciliation"
                    className="inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground"
                >
                    <ArrowLeft className="h-4 w-4" />
                    Back to Reconciliation
                </Link>
                <div className="rounded-xl border border-destructive/50 bg-card p-8 text-center">
                    <XCircle className="mx-auto h-10 w-10 text-destructive" />
                    <p className="mt-3 text-sm text-muted-foreground">
                        Batch not found or failed to load.
                    </p>
                </div>
            </div>
        )
    }

    // ── Computed Values ──────────────────────────────────────────
    const unmatchedCount =
        batch.totalRecords - batch.matchedCount - batch.discrepancyCount
    const fileSizeFormatted = formatFileSize(batch.fileSize)
    const statusColor =
        BATCH_STATUS_COLORS[batch.status] ?? 'text-muted-foreground bg-muted'

    return (
        <div className="space-y-6">
            {/* Breadcrumb + Actions */}
            <div className="flex items-center justify-between">
                <div className="space-y-1">
                    <Link
                        to="/reconciliation"
                        className="inline-flex items-center gap-1.5 text-sm text-muted-foreground transition-colors hover:text-foreground"
                    >
                        <ArrowLeft className="h-4 w-4" />
                        Back to Reconciliation
                    </Link>
                    <h1 className="text-3xl font-bold tracking-tight text-foreground">
                        Batch Detail
                    </h1>
                </div>

                {/* Export Button (Claim F: disabled during export) */}
                <button
                    id="export-batch-csv"
                    onClick={handleExport}
                    disabled={exportLoading}
                    className={cn(
                        'inline-flex items-center gap-2 rounded-lg px-4 py-2.5 text-sm font-medium shadow-sm transition-all',
                        exportLoading
                            ? 'cursor-not-allowed bg-muted text-muted-foreground'
                            : 'bg-primary text-primary-foreground hover:bg-primary/90 active:scale-[0.98]'
                    )}
                >
                    {exportLoading ? (
                        <Loader2 className="h-4 w-4 animate-spin" />
                    ) : (
                        <Download className="h-4 w-4" />
                    )}
                    {exportLoading ? 'Generating...' : 'Export CSV'}
                </button>
            </div>

            {exportError && (
                <div className="rounded-lg border border-destructive/30 bg-destructive/10 px-4 py-2 text-sm text-destructive">
                    {exportError}
                </div>
            )}

            {/* Batch Metadata Card */}
            <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
                <MetricCard
                    icon={FileText}
                    label="File"
                    value={batch.fileName}
                    detail={fileSizeFormatted}
                />
                <MetricCard
                    icon={User}
                    label="Uploaded By"
                    value={batch.createdBy}
                    detail={formatDate(batch.createdAt)}
                />
                <MetricCard
                    icon={HardDrive}
                    label="Status"
                    value={batch.status}
                    badge
                    badgeClass={statusColor}
                    detail={
                        batch.completedAt
                            ? `Completed ${formatDate(batch.completedAt)}`
                            : 'In progress'
                    }
                />
                <MetricCard
                    icon={Clock}
                    label="Total Records"
                    value={batch.totalRecords.toLocaleString()}
                    detail={`${batch.totalRecords} transactions`}
                />
            </div>

            {/* Record Breakdown */}
            <div className="grid gap-4 sm:grid-cols-3">
                <StatCard
                    icon={CheckCircle2}
                    label="Matched"
                    count={batch.matchedCount}
                    total={batch.totalRecords}
                    color="text-emerald-500"
                />
                <StatCard
                    icon={AlertTriangle}
                    label="Discrepancies"
                    count={batch.discrepancyCount}
                    total={batch.totalRecords}
                    color="text-amber-500"
                />
                <StatCard
                    icon={XCircle}
                    label="Unmatched"
                    count={unmatchedCount}
                    total={batch.totalRecords}
                    color="text-red-500"
                />
            </div>

            {/* Transaction Table */}
            <div>
                <h2 className="mb-3 text-lg font-semibold text-foreground">
                    Transactions
                </h2>
                {txLoading ? (
                    <div className="flex items-center justify-center py-16">
                        <Loader2 className="h-6 w-6 animate-spin text-primary" />
                    </div>
                ) : (
                    <ReconciliationTable
                        data={transactions}
                        onRowClick={(tx) => setSelectedTx(tx)}
                    />
                )}
            </div>

            {/* Discrepancy Side Panel */}
            {selectedTx && selectedTx.matchStatus === 'DISCREPANCY' && (
                <DiscrepancyPanel
                    transaction={selectedTx}
                    onClose={() => setSelectedTx(null)}
                />
            )}
        </div>
    )
}

// ── Sub-Components ──────────────────────────────────────────────

interface MetricCardProps {
    icon: React.ComponentType<{ className?: string }>
    label: string
    value: string | number
    detail: string
    badge?: boolean
    badgeClass?: string
}

function MetricCard({
    icon: Icon,
    label,
    value,
    detail,
    badge,
    badgeClass,
}: MetricCardProps) {
    return (
        <div className="rounded-xl border border-border bg-card p-5 shadow-sm">
            <div className="flex items-center gap-3">
                <div className="flex h-10 w-10 items-center justify-center rounded-lg bg-primary/10">
                    <Icon className="h-5 w-5 text-primary" />
                </div>
                <div className="min-w-0 flex-1">
                    <p className="text-xs font-medium text-muted-foreground">
                        {label}
                    </p>
                    {badge ? (
                        <span
                            className={cn(
                                'mt-0.5 inline-block rounded-full px-2.5 py-0.5 text-xs font-semibold',
                                badgeClass
                            )}
                        >
                            {value}
                        </span>
                    ) : (
                        <p className="mt-0.5 truncate text-sm font-semibold text-foreground">
                            {value}
                        </p>
                    )}
                </div>
            </div>
            <p className="mt-2 text-xs text-muted-foreground">{detail}</p>
        </div>
    )
}

interface StatCardProps {
    icon: React.ComponentType<{ className?: string }>
    label: string
    count: number
    total: number
    color: string
}

function StatCard({ icon: Icon, label, count, total, color }: StatCardProps) {
    const pct = total > 0 ? ((count / total) * 100).toFixed(1) : '0.0'

    return (
        <div className="rounded-xl border border-border bg-card p-5 shadow-sm">
            <div className="flex items-center justify-between">
                <div className="flex items-center gap-2">
                    <Icon className={cn('h-5 w-5', color)} />
                    <span className="text-sm font-medium text-foreground">
                        {label}
                    </span>
                </div>
                <span className="text-2xl font-bold text-foreground">
                    {count.toLocaleString()}
                </span>
            </div>
            <div className="mt-3">
                <div className="h-2 overflow-hidden rounded-full bg-muted">
                    <div
                        className={cn('h-full rounded-full', color.replace('text-', 'bg-'))}
                        style={{ width: `${pct}%` }}
                    />
                </div>
                <p className="mt-1.5 text-xs text-muted-foreground">
                    {pct}% of {total.toLocaleString()} total
                </p>
            </div>
        </div>
    )
}

// ── Utility Functions ───────────────────────────────────────────

function formatFileSize(bytes: number): string {
    if (bytes === 0) return '0 B'
    const k = 1024
    const sizes = ['B', 'KB', 'MB', 'GB']
    const i = Math.floor(Math.log(bytes) / Math.log(k))
    return `${parseFloat((bytes / Math.pow(k, i)).toFixed(1))} ${sizes[i]}`
}

function formatDate(dateStr: string | null): string {
    if (!dateStr) return '—'
    try {
        return new Intl.DateTimeFormat('en-US', {
            dateStyle: 'medium',
            timeStyle: 'short',
        }).format(new Date(dateStr))
    } catch {
        return dateStr
    }
}
