import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import {
    ScatterChart,
    Scatter,
    XAxis,
    YAxis,
    CartesianGrid,
    Tooltip,
    ResponsiveContainer,
    ZAxis,
} from 'recharts'
import { fetchTransactionHistory, fetchTransactionAsOf } from '@/services/historyService'
import type { HistoricalTransaction } from '@/types/history'
import { formatCurrency } from '@/lib/currency'
import { cn } from '@/lib/utils'
import {
    Search,
    Clock,
    GitBranch,
    Loader2,
    AlertTriangle,
    Calendar,
    ArrowRight,
    History,
    Eye,
} from 'lucide-react'
import { usePageTitle } from '@/hooks/usePageTitle'

/**
 * Transaction History Page (P0.2) — Bitemporal Time-Travel.
 *
 * Provides auditors with:
 * 1. A search bar to look up a logical transaction ID
 * 2. A 2D Cartesian scatter plot (X = System Time, Y = Valid Time)
 * 3. A revision timeline showing all historical versions
 * 4. An "As-Of" time-travel query to see state at any past moment
 *
 * Engineering Notes:
 * - Using Recharts ScatterChart for the 2D plot (sufficient for typical 1-20 revisions)
 * - All timestamps are ISO-8601 strings treated as opaque until render
 * - BigDecimal amounts are string-compared (no floating point arithmetic)
 */
export function TransactionHistoryPage() {
    usePageTitle('Transaction History')
    const [txIdInput, setTxIdInput] = useState('')
    const [searchedId, setSearchedId] = useState<string | null>(null)
    const [asOfDate, setAsOfDate] = useState('')
    const [selectedRevision, setSelectedRevision] = useState<HistoricalTransaction | null>(null)

    // ── Full History Query ───────────────────────────────────────
    const {
        data: history,
        isLoading,
        error,
    } = useQuery({
        queryKey: ['transactionHistory', searchedId],
        queryFn: () => fetchTransactionHistory(searchedId!),
        enabled: !!searchedId,
        staleTime: 30_000,
    })

    // ── As-Of Time-Travel Query ─────────────────────────────────
    const {
        data: asOfResult,
        isLoading: asOfLoading,
    } = useQuery({
        queryKey: ['transactionAsOf', searchedId, asOfDate],
        queryFn: () => fetchTransactionAsOf(searchedId!, new Date(asOfDate).toISOString()),
        enabled: !!searchedId && !!asOfDate,
        staleTime: Infinity,
    })

    // ── Handlers ────────────────────────────────────────────────
    const handleSearch = (e: React.FormEvent) => {
        e.preventDefault()
        const trimmed = txIdInput.trim()
        if (trimmed) {
            setSearchedId(trimmed)
            setSelectedRevision(null)
            setAsOfDate('')
        }
    }

    // ── ScatterChart Data (2D: System Time × Valid Time) ────────
    const scatterData = (history ?? []).map((rev, i) => ({
        systemTime: new Date(rev.systemFrom).getTime(),
        validTime: new Date(rev.validFrom).getTime(),
        index: i,
        revision: rev,
    }))

    return (
        <div className="space-y-6">
            {/* Header */}
            <div>
                <h1 className="text-3xl font-bold tracking-tight text-foreground">
                    Transaction History
                </h1>
                <p className="mt-1 text-sm text-muted-foreground">
                    Bitemporal time-travel queries — view all revisions and corrections
                </p>
            </div>

            {/* Search Bar */}
            <form onSubmit={handleSearch} className="flex items-center gap-3">
                <div className="relative flex-1 max-w-xl">
                    <Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
                    <input
                        type="text"
                        value={txIdInput}
                        onChange={(e) => setTxIdInput(e.target.value)}
                        placeholder="Enter logical transaction ID (UUID)..."
                        className="w-full rounded-lg border border-input bg-card py-2.5 pl-10 pr-4 font-mono text-sm text-foreground placeholder:text-muted-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                    />
                </div>
                <button
                    type="submit"
                    className="inline-flex items-center gap-2 rounded-lg bg-primary px-5 py-2.5 text-sm font-medium text-primary-foreground shadow-sm transition-all hover:bg-primary/90 active:scale-[0.98]"
                >
                    <History className="h-4 w-4" />
                    Look Up
                </button>
            </form>

            {/* Loading */}
            {isLoading && (
                <div className="flex items-center justify-center py-16">
                    <Loader2 className="h-6 w-6 animate-spin text-primary" />
                </div>
            )}

            {/* Error */}
            {error && (
                <div className="rounded-xl border border-destructive/30 bg-destructive/5 p-6 text-center">
                    <AlertTriangle className="mx-auto h-8 w-8 text-destructive" />
                    <p className="mt-2 text-sm text-muted-foreground">
                        {(error as Error).message?.includes('404')
                            ? 'No history found for this transaction ID.'
                            : `Failed to load history: ${(error as Error).message}`}
                    </p>
                </div>
            )}

            {/* Results */}
            {history && history.length > 0 && (
                <>
                    {/* Summary Card */}
                    <div className="grid gap-4 sm:grid-cols-3">
                        <SummaryCard
                            icon={GitBranch}
                            label="Revisions"
                            value={history.length.toString()}
                            detail={`Logical ID: ${history[0].logicalTransactionId.slice(0, 8)}…`}
                        />
                        <SummaryCard
                            icon={Clock}
                            label="Latest Version"
                            value={formatDateTime(history[0].systemFrom)}
                            detail={`Status: ${history[0].matchStatus}`}
                        />
                        <SummaryCard
                            icon={Calendar}
                            label="First Recorded"
                            value={formatDateTime(history[history.length - 1].systemFrom)}
                            detail={`Ref: ${history[0].transactionRef}`}
                        />
                    </div>

                    {/* 2D Bitemporal Scatter Plot */}
                    {scatterData.length > 1 && (
                        <div className="rounded-xl border border-border bg-card p-6">
                            <h3 className="mb-1 text-sm font-semibold text-foreground">
                                Bitemporal Map
                            </h3>
                            <p className="mb-4 text-xs text-muted-foreground">
                                X = System Time (when recorded) · Y = Valid Time (when effective)
                            </p>
                            <div className="h-72">
                                <ResponsiveContainer width="100%" height="100%">
                                    <ScatterChart margin={{ top: 10, right: 20, bottom: 20, left: 10 }}>
                                        <CartesianGrid strokeDasharray="3 3" stroke="hsl(222, 20%, 18%)" />
                                        <XAxis
                                            type="number"
                                            dataKey="systemTime"
                                            name="System Time"
                                            domain={['auto', 'auto']}
                                            tickFormatter={(v) => shortDate(v)}
                                            tick={{ fontSize: 10, fill: 'hsl(215, 20%, 55%)' }}
                                            label={{ value: 'System Time →', position: 'insideBottom', offset: -10, fontSize: 11, fill: 'hsl(215, 20%, 55%)' }}
                                        />
                                        <YAxis
                                            type="number"
                                            dataKey="validTime"
                                            name="Valid Time"
                                            domain={['auto', 'auto']}
                                            tickFormatter={(v) => shortDate(v)}
                                            tick={{ fontSize: 10, fill: 'hsl(215, 20%, 55%)' }}
                                            label={{ value: 'Valid Time →', angle: -90, position: 'insideLeft', offset: 10, fontSize: 11, fill: 'hsl(215, 20%, 55%)' }}
                                        />
                                        <ZAxis range={[80, 80]} />
                                        <Tooltip
                                            content={({ active, payload }) => {
                                                if (!active || !payload?.length) return null
                                                const rev = (payload[0]?.payload as { revision: HistoricalTransaction })?.revision
                                                if (!rev) return null
                                                return (
                                                    <div className="rounded-lg border border-border bg-card p-3 text-xs shadow-xl">
                                                        <p className="font-semibold text-foreground">Revision</p>
                                                        <p className="text-muted-foreground">System: {formatDateTime(rev.systemFrom)}</p>
                                                        <p className="text-muted-foreground">Valid: {formatDateTime(rev.validFrom)}</p>
                                                        <p className="text-muted-foreground">Status: {rev.matchStatus}</p>
                                                        <p className="text-muted-foreground">Amount: {formatCurrency(rev.amount, rev.currency)}</p>
                                                    </div>
                                                )
                                            }}
                                        />
                                        <Scatter
                                            data={scatterData}
                                            fill="hsl(210, 100%, 56%)"
                                            stroke="hsl(210, 100%, 70%)"
                                            strokeWidth={1}
                                        />
                                    </ScatterChart>
                                </ResponsiveContainer>
                            </div>
                        </div>
                    )}

                    {/* As-Of Time Travel */}
                    <div className="rounded-xl border border-border bg-card p-6">
                        <h3 className="mb-3 text-sm font-semibold text-foreground">
                            ⏳ Time-Travel Query
                        </h3>
                        <div className="flex items-end gap-3">
                            <div>
                                <label className="text-xs text-muted-foreground">
                                    Show state as of:
                                </label>
                                <input
                                    type="datetime-local"
                                    value={asOfDate}
                                    onChange={(e) => setAsOfDate(e.target.value)}
                                    className="mt-1 block rounded-lg border border-input bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                                />
                            </div>
                            {asOfLoading && <Loader2 className="mb-2 h-4 w-4 animate-spin text-primary" />}
                        </div>

                        {asOfResult && asOfResult.length > 0 && (
                            <div className="mt-4 rounded-lg border border-primary/30 bg-primary/5 p-4">
                                <p className="text-xs font-semibold text-primary">
                                    State at {new Date(asOfDate).toLocaleString()}:
                                </p>
                                <div className="mt-2 grid grid-cols-2 gap-2 text-sm">
                                    <Detail label="Amount" value={formatCurrency(asOfResult[0].amount, asOfResult[0].currency)} />
                                    <Detail label="Status" value={asOfResult[0].matchStatus} />
                                    <Detail label="Counterparty" value={asOfResult[0].counterparty} />
                                    <Detail label="Valid From" value={formatDateTime(asOfResult[0].validFrom)} />
                                </div>
                            </div>
                        )}
                    </div>

                    {/* Revision Timeline Table */}
                    <div className="rounded-xl border border-border bg-card overflow-hidden">
                        <div className="border-b border-border px-6 py-4">
                            <h3 className="text-sm font-semibold text-foreground">
                                Revision Timeline
                            </h3>
                        </div>
                        <div className="overflow-x-auto">
                            <table className="w-full text-sm">
                                <thead className="border-b border-border bg-muted/50">
                                    <tr>
                                        <th className="px-4 py-3 text-left text-xs font-medium text-muted-foreground">#</th>
                                        <th className="px-4 py-3 text-left text-xs font-medium text-muted-foreground">System Time</th>
                                        <th className="px-4 py-3 text-left text-xs font-medium text-muted-foreground">Valid From</th>
                                        <th className="px-4 py-3 text-left text-xs font-medium text-muted-foreground">Valid To</th>
                                        <th className="px-4 py-3 text-right text-xs font-medium text-muted-foreground">Amount</th>
                                        <th className="px-4 py-3 text-left text-xs font-medium text-muted-foreground">Status</th>
                                        <th className="px-4 py-3 text-center text-xs font-medium text-muted-foreground">Details</th>
                                    </tr>
                                </thead>
                                <tbody className="divide-y divide-border">
                                    {history.map((rev, i) => (
                                        <tr
                                            key={rev.rowId}
                                            className={cn(
                                                'transition-colors hover:bg-accent/50',
                                                selectedRevision?.rowId === rev.rowId && 'bg-primary/5'
                                            )}
                                        >
                                            <td className="px-4 py-3 text-xs text-muted-foreground">
                                                v{history.length - i}
                                            </td>
                                            <td className="px-4 py-3 text-xs text-foreground">
                                                {formatDateTime(rev.systemFrom)}
                                            </td>
                                            <td className="px-4 py-3 text-xs text-foreground">
                                                {formatDateTime(rev.validFrom)}
                                            </td>
                                            <td className="px-4 py-3 text-xs text-muted-foreground">
                                                {rev.validTo ? formatDateTime(rev.validTo) : '∞ (current)'}
                                            </td>
                                            <td className="px-4 py-3 text-right font-mono text-sm text-foreground">
                                                {formatCurrency(rev.amount, rev.currency)}
                                            </td>
                                            <td className="px-4 py-3">
                                                <StatusBadge status={rev.matchStatus} />
                                            </td>
                                            <td className="px-4 py-3 text-center">
                                                <button
                                                    onClick={() => setSelectedRevision(
                                                        selectedRevision?.rowId === rev.rowId ? null : rev
                                                    )}
                                                    className="rounded-md p-1.5 text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
                                                >
                                                    <Eye className="h-3.5 w-3.5" />
                                                </button>
                                            </td>
                                        </tr>
                                    ))}
                                </tbody>
                            </table>
                        </div>
                    </div>

                    {/* Revision Detail Panel */}
                    {selectedRevision && (
                        <div className="rounded-xl border border-border bg-card p-6">
                            <div className="mb-4 flex items-center justify-between">
                                <h3 className="text-sm font-semibold text-foreground">
                                    Revision Detail — {selectedRevision.rowId.slice(0, 8)}…
                                </h3>
                                <button
                                    onClick={() => setSelectedRevision(null)}
                                    className="text-xs text-muted-foreground hover:text-foreground"
                                >
                                    Close
                                </button>
                            </div>
                            <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4">
                                <Detail label="Row ID" value={selectedRevision.rowId} mono />
                                <Detail label="Transaction Ref" value={selectedRevision.transactionRef} mono />
                                <Detail label="Amount" value={formatCurrency(selectedRevision.amount, selectedRevision.currency)} />
                                <Detail label="Currency" value={selectedRevision.currency} />
                                <Detail label="Counterparty" value={selectedRevision.counterparty} />
                                <Detail label="Transaction Date" value={selectedRevision.transactionDate} />
                                <Detail label="Match Status" value={selectedRevision.matchStatus} />
                                <Detail label="Match Confidence" value={selectedRevision.matchConfidence ?? '—'} />
                                <Detail label="System From" value={formatDateTime(selectedRevision.systemFrom)} />
                                <Detail label="System To" value={selectedRevision.systemTo ? formatDateTime(selectedRevision.systemTo) : '∞'} />
                                <Detail label="Valid From" value={formatDateTime(selectedRevision.validFrom)} />
                                <Detail label="Valid To" value={selectedRevision.validTo ? formatDateTime(selectedRevision.validTo) : '∞'} />
                                <Detail label="AI Model" value={selectedRevision.aiModel ?? '—'} />
                                <Detail label="Approved By" value={selectedRevision.approvedBy ?? '—'} />
                                <Detail label="Uploaded By" value={selectedRevision.uploadedBy ?? '—'} />
                            </div>
                            {selectedRevision.aiReasoning && (
                                <div className="mt-4">
                                    <p className="text-xs font-medium text-muted-foreground">AI Reasoning</p>
                                    <div className="mt-1 rounded-lg bg-muted/50 p-3 text-xs leading-relaxed text-foreground">
                                        {selectedRevision.aiReasoning}
                                    </div>
                                </div>
                            )}
                            {selectedRevision.reviewRationale && (
                                <div className="mt-3">
                                    <p className="text-xs font-medium text-muted-foreground">Review Rationale</p>
                                    <div className="mt-1 rounded-lg bg-muted/50 p-3 text-xs leading-relaxed text-foreground">
                                        {selectedRevision.reviewRationale}
                                    </div>
                                </div>
                            )}
                        </div>
                    )}
                </>
            )}

            {/* Empty State */}
            {!searchedId && (
                <div className="rounded-xl border border-border bg-card p-12 text-center">
                    <History className="mx-auto h-12 w-12 text-muted-foreground/30" />
                    <p className="mt-4 text-sm text-muted-foreground">
                        Enter a logical transaction ID to view its full bitemporal history.
                    </p>
                    <p className="mt-1 text-xs text-muted-foreground/70">
                        Time-travel across system time and valid time dimensions
                    </p>
                </div>
            )}
        </div>
    )
}

// ── Sub-Components ──────────────────────────────────────────────

function SummaryCard({
    icon: Icon,
    label,
    value,
    detail,
}: {
    icon: React.ComponentType<{ className?: string }>
    label: string
    value: string
    detail: string
}) {
    return (
        <div className="rounded-xl border border-border bg-card p-5 shadow-sm">
            <div className="flex items-center gap-3">
                <div className="flex h-10 w-10 items-center justify-center rounded-lg bg-primary/10">
                    <Icon className="h-5 w-5 text-primary" />
                </div>
                <div className="min-w-0 flex-1">
                    <p className="text-xs font-medium text-muted-foreground">{label}</p>
                    <p className="mt-0.5 truncate text-sm font-semibold text-foreground">{value}</p>
                </div>
            </div>
            <p className="mt-2 text-xs text-muted-foreground">{detail}</p>
        </div>
    )
}

function StatusBadge({ status }: { status: string }) {
    const colors: Record<string, string> = {
        MATCHED: 'bg-emerald-500/10 text-emerald-400 border-emerald-500/20',
        UNMATCHED: 'bg-gray-500/10 text-gray-400 border-gray-500/20',
        DISCREPANCY: 'bg-red-500/10 text-red-400 border-red-500/20',
        AI_SUGGESTED: 'bg-blue-500/10 text-blue-400 border-blue-500/20',
        APPROVED: 'bg-emerald-500/10 text-emerald-400 border-emerald-500/20',
        REJECTED: 'bg-red-500/10 text-red-400 border-red-500/20',
    }
    return (
        <span className={cn(
            'inline-flex items-center rounded-full border px-2 py-0.5 text-[10px] font-semibold',
            colors[status] ?? 'bg-gray-500/10 text-gray-400 border-gray-500/20'
        )}>
            {status}
        </span>
    )
}

function Detail({ label, value, mono }: { label: string; value: string; mono?: boolean }) {
    return (
        <div>
            <p className="text-[10px] font-medium text-muted-foreground">{label}</p>
            <p className={cn(
                'mt-0.5 text-sm text-foreground truncate',
                mono && 'font-mono text-xs'
            )}>
                {value}
            </p>
        </div>
    )
}

// ── Utilities ───────────────────────────────────────────────────

function formatDateTime(iso: string): string {
    try {
        return new Intl.DateTimeFormat('en-US', {
            dateStyle: 'medium',
            timeStyle: 'short',
        }).format(new Date(iso))
    } catch {
        return iso
    }
}

function shortDate(ts: number): string {
    try {
        return new Intl.DateTimeFormat('en-US', {
            month: 'short',
            day: 'numeric',
        }).format(new Date(ts))
    } catch {
        return ''
    }
}
