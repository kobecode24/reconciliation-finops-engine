import { useState } from 'react'
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import {
    fetchPendingReviews,
    approveTransaction,
    rejectTransaction,
    bulkApprove,
    type ReviewItem,
} from '@/services/reviewService'
import { exportReviewsCsv, isExportInProgress } from '@/services/exportService'
import { cn } from '@/lib/utils'
import { ShieldCheck, ShieldX, Loader2, CheckCircle2, XCircle, Zap, Brain, Download } from 'lucide-react'
import { usePageTitle } from '@/hooks/usePageTitle'

/**
 * HITL Review Dashboard — SOX 404 Compliance.
 *
 * Displays AI-suggested matches for human approval/rejection.
 * Supports individual and bulk approval above a confidence threshold.
 *
 * Sorted by lowest confidence first = most suspicious items on top.
 */
export function ReviewPage() {
    usePageTitle('AI Review')
    const queryClient = useQueryClient()
    const [selectedTx, setSelectedTx] = useState<ReviewItem | null>(null)
    const [rationale, setRationale] = useState('')
    const [bulkThreshold, setBulkThreshold] = useState(95)
    const [bulkRationale, setBulkRationale] = useState('')
    const [showBulkModal, setShowBulkModal] = useState(false)
    const [page, setPage] = useState(0)
    const [exportLoading, setExportLoading] = useState(false)

    // ── Data Fetching ──────────────────────────────────────────
    const { data, isLoading } = useQuery({
        queryKey: ['pendingReviews', page],
        queryFn: () => fetchPendingReviews({ page, size: 20 }),
        refetchInterval: 10_000, // Auto-refresh every 10s
    })

    const reviews = data?.content ?? []
    const totalElements = data?.page.totalElements ?? 0

    // ── Mutations ──────────────────────────────────────────────
    const approveMutation = useMutation({
        mutationFn: ({ txId, rationale }: { txId: string; rationale: string }) =>
            approveTransaction(txId, rationale),
        onSuccess: () => {
            queryClient.invalidateQueries({ queryKey: ['pendingReviews'] })
            setSelectedTx(null)
            setRationale('')
        },
    })

    const rejectMutation = useMutation({
        mutationFn: ({ txId, rationale }: { txId: string; rationale: string }) =>
            rejectTransaction(txId, rationale),
        onSuccess: () => {
            queryClient.invalidateQueries({ queryKey: ['pendingReviews'] })
            setSelectedTx(null)
            setRationale('')
        },
    })

    const bulkMutation = useMutation({
        mutationFn: ({ threshold, rationale }: { threshold: number; rationale: string }) =>
            bulkApprove(threshold, rationale),
        onSuccess: (result) => {
            queryClient.invalidateQueries({ queryKey: ['pendingReviews'] })
            setShowBulkModal(false)
            setBulkRationale('')
            alert(`Bulk approved ${result.approvedCount} of ${result.eligibleCount} eligible transactions.`)
        },
    })

    const isMutating = approveMutation.isPending || rejectMutation.isPending

    // ── Confidence Badge Color ──────────────────────────────────
    function getConfidenceColor(confidence: string | null): string {
        if (!confidence) return 'bg-gray-400/10 text-gray-400'
        const val = parseFloat(confidence)
        if (val >= 90) return 'bg-emerald-500/10 text-emerald-400 border-emerald-500/20'
        if (val >= 70) return 'bg-amber-500/10 text-amber-400 border-amber-500/20'
        return 'bg-red-500/10 text-red-400 border-red-500/20'
    }

    return (
        <div className="space-y-6">
            {/* Header */}
            <div className="flex items-center justify-between">
                <div>
                    <h1 className="text-3xl font-bold tracking-tight text-foreground">
                        AI Review Queue
                    </h1>
                    <p className="mt-1 text-sm text-muted-foreground">
                        {totalElements} transaction{totalElements !== 1 ? 's' : ''} awaiting human
                        review — SOX 404 HITL compliance
                    </p>
                </div>
                <div className="flex items-center gap-2">
                    <button
                        id="export-reviews-csv"
                        onClick={async () => {
                            if (isExportInProgress()) return
                            setExportLoading(true)
                            try {
                                await exportReviewsCsv()
                            } catch {
                                // Toast integration in Sprint 2
                            } finally {
                                setExportLoading(false)
                            }
                        }}
                        disabled={exportLoading || reviews.length === 0}
                        className={cn(
                            'flex items-center gap-2 rounded-lg border border-border px-4 py-2.5 text-sm font-medium transition-all',
                            exportLoading
                                ? 'cursor-not-allowed bg-muted text-muted-foreground'
                                : 'text-foreground hover:bg-accent active:scale-[0.98]'
                        )}
                    >
                        {exportLoading ? (
                            <Loader2 className="h-4 w-4 animate-spin" />
                        ) : (
                            <Download className="h-4 w-4" />
                        )}
                        {exportLoading ? 'Exporting...' : 'Export CSV'}
                    </button>
                    <button
                        onClick={() => setShowBulkModal(true)}
                        disabled={reviews.length === 0}
                        className="flex items-center gap-2 rounded-lg bg-emerald-600 px-4 py-2.5 text-sm font-semibold text-white shadow-lg transition-all hover:bg-emerald-500 hover:shadow-xl disabled:opacity-50 disabled:cursor-not-allowed active:scale-[0.98]"
                    >
                        <Zap className="h-4 w-4" />
                        Bulk Approve
                    </button>
                </div>
            </div>

            {/* Stats Cards */}
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
                <div className="rounded-xl border border-border bg-card p-5 shadow-sm">
                    <p className="text-xs font-medium uppercase tracking-wider text-muted-foreground">
                        Pending Review
                    </p>
                    <p className="mt-2 text-3xl font-bold text-foreground">{totalElements}</p>
                </div>
                <div className="rounded-xl border border-border bg-card p-5 shadow-sm">
                    <p className="text-xs font-medium uppercase tracking-wider text-muted-foreground">
                        High Confidence (≥90%)
                    </p>
                    <p className="mt-2 text-3xl font-bold text-emerald-400">
                        {reviews.filter(r => r.matchConfidence && parseFloat(r.matchConfidence) >= 90).length}
                    </p>
                </div>
                <div className="rounded-xl border border-border bg-card p-5 shadow-sm">
                    <p className="text-xs font-medium uppercase tracking-wider text-muted-foreground">
                        Low Confidence (&lt;70%)
                    </p>
                    <p className="mt-2 text-3xl font-bold text-red-400">
                        {reviews.filter(r => r.matchConfidence && parseFloat(r.matchConfidence) < 70).length}
                    </p>
                </div>
            </div>

            {/* Review Table */}
            {isLoading ? (
                <div className="flex items-center justify-center py-16">
                    <Loader2 className="h-6 w-6 animate-spin text-primary" />
                </div>
            ) : reviews.length === 0 ? (
                <div className="rounded-xl border border-border bg-card p-12 text-center">
                    <CheckCircle2 className="mx-auto h-12 w-12 text-emerald-400/50" />
                    <p className="mt-4 text-sm text-muted-foreground">
                        No transactions pending review. All clear! 🎉
                    </p>
                </div>
            ) : (
                <div className="overflow-hidden rounded-xl border border-border bg-card shadow-sm">
                    <table className="w-full text-sm">
                        <thead className="border-b border-border bg-muted/50">
                            <tr>
                                <th className="px-4 py-3 text-left font-medium text-muted-foreground">Ref</th>
                                <th className="px-4 py-3 text-right font-medium text-muted-foreground">Amount</th>
                                <th className="px-4 py-3 text-left font-medium text-muted-foreground">Currency</th>
                                <th className="px-4 py-3 text-left font-medium text-muted-foreground">Date</th>
                                <th className="px-4 py-3 text-left font-medium text-muted-foreground">Counterparty</th>
                                <th className="px-4 py-3 text-center font-medium text-muted-foreground">Confidence</th>
                                <th className="px-4 py-3 text-center font-medium text-muted-foreground">Actions</th>
                            </tr>
                        </thead>
                        <tbody className="divide-y divide-border">
                            {reviews.map((item) => (
                                <tr
                                    key={item.id}
                                    className="transition-colors hover:bg-muted/30 cursor-pointer"
                                    onClick={() => {
                                        setSelectedTx(item)
                                        setRationale('')
                                    }}
                                >
                                    <td className="px-4 py-3 font-mono text-xs text-foreground">
                                        {item.transactionRef}
                                    </td>
                                    <td className="px-4 py-3 text-right font-mono text-foreground">
                                        {item.amount ? parseFloat(item.amount).toLocaleString(undefined, {
                                            minimumFractionDigits: 2,
                                            maximumFractionDigits: 4,
                                        }) : '—'}
                                    </td>
                                    <td className="px-4 py-3 text-foreground">{item.currency}</td>
                                    <td className="px-4 py-3 text-foreground">{item.transactionDate}</td>
                                    <td className="px-4 py-3 text-foreground">{item.counterparty ?? '—'}</td>
                                    <td className="px-4 py-3 text-center">
                                        <span
                                            className={`inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-semibold ${getConfidenceColor(item.matchConfidence)}`}
                                        >
                                            {item.matchConfidence ? `${parseFloat(item.matchConfidence).toFixed(1)}%` : 'N/A'}
                                        </span>
                                    </td>
                                    <td className="px-4 py-3 text-center" onClick={(e) => e.stopPropagation()}>
                                        <div className="flex items-center justify-center gap-2">
                                            <button
                                                onClick={() => {
                                                    setSelectedTx(item)
                                                    setRationale('')
                                                }}
                                                className="rounded-md bg-emerald-600/10 p-1.5 text-emerald-400 transition-colors hover:bg-emerald-600/20"
                                                title="Review"
                                            >
                                                <ShieldCheck className="h-4 w-4" />
                                            </button>
                                        </div>
                                    </td>
                                </tr>
                            ))}
                        </tbody>
                    </table>

                    {/* Pagination */}
                    <div className="flex items-center justify-between border-t border-border px-4 py-3">
                        <p className="text-xs text-muted-foreground">
                            Showing {reviews.length} of {totalElements}
                        </p>
                        <div className="flex gap-2">
                            <button
                                onClick={() => setPage(Math.max(0, page - 1))}
                                disabled={page === 0}
                                className="rounded-md border px-3 py-1 text-xs disabled:opacity-50"
                            >
                                Previous
                            </button>
                            <button
                                onClick={() => setPage(page + 1)}
                                disabled={reviews.length < 20}
                                className="rounded-md border px-3 py-1 text-xs disabled:opacity-50"
                            >
                                Next
                            </button>
                        </div>
                    </div>
                </div>
            )}

            {/* Detail / Review Modal */}
            {selectedTx && (
                <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm">
                    <div className="mx-4 w-full max-w-2xl rounded-2xl border border-border bg-card p-6 shadow-2xl">
                        <div className="flex items-start justify-between">
                            <div>
                                <h2 className="text-lg font-semibold text-foreground">
                                    Review Transaction
                                </h2>
                                <p className="mt-1 text-xs font-mono text-muted-foreground">
                                    {selectedTx.id}
                                </p>
                            </div>
                            <button
                                onClick={() => setSelectedTx(null)}
                                className="rounded-lg p-1 text-muted-foreground hover:bg-muted"
                            >
                                <XCircle className="h-5 w-5" />
                            </button>
                        </div>

                        {/* Transaction Details */}
                        <div className="mt-4 grid grid-cols-2 gap-3 text-sm">
                            <div>
                                <p className="text-xs text-muted-foreground">Reference</p>
                                <p className="font-mono text-foreground">{selectedTx.transactionRef}</p>
                            </div>
                            <div>
                                <p className="text-xs text-muted-foreground">Amount</p>
                                <p className="font-mono text-foreground">
                                    {selectedTx.currency} {selectedTx.amount}
                                </p>
                            </div>
                            <div>
                                <p className="text-xs text-muted-foreground">Date</p>
                                <p className="text-foreground">{selectedTx.transactionDate}</p>
                            </div>
                            <div>
                                <p className="text-xs text-muted-foreground">Counterparty</p>
                                <p className="text-foreground">{selectedTx.counterparty ?? '—'}</p>
                            </div>
                            <div>
                                <p className="text-xs text-muted-foreground">AI Confidence</p>
                                <span
                                    className={`inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-semibold ${getConfidenceColor(selectedTx.matchConfidence)}`}
                                >
                                    {selectedTx.matchConfidence
                                        ? `${parseFloat(selectedTx.matchConfidence).toFixed(1)}%`
                                        : 'N/A'}
                                </span>
                            </div>
                            <div>
                                <p className="text-xs text-muted-foreground">AI Model</p>
                                <p className="font-mono text-xs text-foreground">{selectedTx.aiModel ?? '—'}</p>
                            </div>
                        </div>

                        {/* AI Reasoning */}
                        {selectedTx.aiReasoning && (
                            <div className="mt-4">
                                <div className="flex items-center gap-2 text-xs text-muted-foreground">
                                    <Brain className="h-3.5 w-3.5" />
                                    AI Reasoning
                                </div>
                                <div className="mt-1 max-h-32 overflow-y-auto rounded-lg bg-muted/50 p-3 text-xs leading-relaxed text-foreground">
                                    {selectedTx.aiReasoning}
                                </div>
                            </div>
                        )}

                        {/* Rationale Input */}
                        <div className="mt-4">
                            <label className="text-xs font-medium text-muted-foreground">
                                Review Rationale (required for rejection)
                            </label>
                            <textarea
                                value={rationale}
                                onChange={(e) => setRationale(e.target.value)}
                                placeholder="Explain your decision for the audit trail..."
                                className="mt-1 w-full rounded-lg border border-input bg-background p-3 text-sm text-foreground placeholder:text-muted-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                                rows={3}
                            />
                        </div>

                        {/* Action Buttons */}
                        <div className="mt-4 flex gap-3">
                            <button
                                onClick={() =>
                                    approveMutation.mutate({
                                        txId: selectedTx.id,
                                        rationale: rationale || 'Approved — AI match verified by human analyst',
                                    })
                                }
                                disabled={isMutating}
                                className="flex flex-1 items-center justify-center gap-2 rounded-lg bg-emerald-600 py-2.5 text-sm font-semibold text-white transition-all hover:bg-emerald-500 disabled:opacity-50 active:scale-[0.98]"
                            >
                                {approveMutation.isPending ? (
                                    <Loader2 className="h-4 w-4 animate-spin" />
                                ) : (
                                    <ShieldCheck className="h-4 w-4" />
                                )}
                                Approve
                            </button>
                            <button
                                onClick={() => {
                                    if (!rationale.trim()) {
                                        alert('Rationale is required for rejection')
                                        return
                                    }
                                    rejectMutation.mutate({
                                        txId: selectedTx.id,
                                        rationale,
                                    })
                                }}
                                disabled={isMutating}
                                className="flex flex-1 items-center justify-center gap-2 rounded-lg bg-red-600 py-2.5 text-sm font-semibold text-white transition-all hover:bg-red-500 disabled:opacity-50 active:scale-[0.98]"
                            >
                                {rejectMutation.isPending ? (
                                    <Loader2 className="h-4 w-4 animate-spin" />
                                ) : (
                                    <ShieldX className="h-4 w-4" />
                                )}
                                Reject
                            </button>
                        </div>
                    </div>
                </div>
            )}

            {/* Bulk Approve Modal */}
            {showBulkModal && (
                <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm">
                    <div className="mx-4 w-full max-w-md rounded-2xl border border-border bg-card p-6 shadow-2xl">
                        <h2 className="text-lg font-semibold text-foreground">Bulk Approve</h2>
                        <p className="mt-1 text-sm text-muted-foreground">
                            Approve all AI suggestions above a confidence threshold.
                        </p>

                        <div className="mt-4">
                            <label className="text-xs font-medium text-muted-foreground">
                                Minimum Confidence: {bulkThreshold}%
                            </label>
                            <input
                                type="range"
                                min="60"
                                max="100"
                                value={bulkThreshold}
                                onChange={(e) => setBulkThreshold(Number(e.target.value))}
                                className="mt-2 w-full accent-emerald-500"
                            />
                            <div className="mt-1 flex justify-between text-xs text-muted-foreground">
                                <span>60%</span>
                                <span>100%</span>
                            </div>
                        </div>

                        <div className="mt-4">
                            <label className="text-xs font-medium text-muted-foreground">
                                Rationale
                            </label>
                            <textarea
                                value={bulkRationale}
                                onChange={(e) => setBulkRationale(e.target.value)}
                                placeholder="High-confidence AI matches verified..."
                                className="mt-1 w-full rounded-lg border border-input bg-background p-3 text-sm text-foreground placeholder:text-muted-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                                rows={2}
                            />
                        </div>

                        <div className="mt-4 flex gap-3">
                            <button
                                onClick={() => setShowBulkModal(false)}
                                className="flex-1 rounded-lg border border-border py-2 text-sm font-medium text-muted-foreground transition-colors hover:bg-muted"
                            >
                                Cancel
                            </button>
                            <button
                                onClick={() =>
                                    bulkMutation.mutate({
                                        threshold: bulkThreshold,
                                        rationale: bulkRationale || `Bulk approved ≥${bulkThreshold}% confidence`,
                                    })
                                }
                                disabled={bulkMutation.isPending}
                                className="flex flex-1 items-center justify-center gap-2 rounded-lg bg-emerald-600 py-2 text-sm font-semibold text-white transition-all hover:bg-emerald-500 disabled:opacity-50"
                            >
                                {bulkMutation.isPending ? (
                                    <Loader2 className="h-4 w-4 animate-spin" />
                                ) : (
                                    <Zap className="h-4 w-4" />
                                )}
                                Bulk Approve
                            </button>
                        </div>
                    </div>
                </div>
            )}
        </div>
    )
}
