import { X, Loader2 } from 'lucide-react'
import { useQuery } from '@tanstack/react-query'
import { formatCurrency, variancePercent } from '@/lib/currency'
import type { Transaction } from '@/types/transaction'
import api from '@/services/api'

interface DiscrepancyPanelProps {
    transaction: Transaction
    matchedTransaction?: Transaction | null
    onClose: () => void
}

export function DiscrepancyPanel({
    transaction,
    matchedTransaction: externalMatch,
    onClose,
}: DiscrepancyPanelProps) {
    /**
     * P1.5 Fix: Auto-fetch matched transaction via matchedWithId.
     * Uses staleTime: Infinity — historical transactions are immutable.
     * Falls back to externally provided matchedTransaction prop if available.
     */
    const { data: fetchedMatch, isLoading: matchLoading } = useQuery({
        queryKey: ['transaction', transaction.matchedWithId],
        queryFn: async () => {
            const { data } = await api.get<Transaction>(
                `/transactions/${transaction.matchedWithId}`
            )
            return data
        },
        enabled: !!transaction.matchedWithId && !externalMatch,
        staleTime: Infinity,
    })

    const matchedTransaction = externalMatch ?? fetchedMatch ?? null
    return (
        <div className="fixed inset-y-0 right-0 z-50 w-full max-w-xl border-l border-border bg-card shadow-2xl">
            {/* Header */}
            <div className="flex items-center justify-between border-b border-border px-6 py-4">
                <div>
                    <h3 className="text-lg font-semibold text-foreground">
                        Discrepancy Details
                    </h3>
                    <p className="text-xs text-muted-foreground">
                        Ref: {transaction.transactionRef}
                    </p>
                </div>
                <button
                    onClick={onClose}
                    className="rounded-lg p-2 text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
                >
                    <X className="h-5 w-5" />
                </button>
            </div>

            {/* Side-by-Side Comparison */}
            <div className="overflow-y-auto p-6">
                <div className="grid grid-cols-2 gap-4">
                    {/* Source */}
                    <div className="rounded-lg border border-border p-4">
                        <h4 className="mb-3 text-xs font-semibold uppercase tracking-wider text-primary">
                            Source Record
                        </h4>
                        <dl className="space-y-3">
                            <ComparisonRow label="Amount" value={formatCurrency(transaction.amount)} />
                            <ComparisonRow label="Currency" value={transaction.currency} />
                            <ComparisonRow label="Counterparty" value={transaction.counterparty} />
                            <ComparisonRow label="Date" value={transaction.transactionDate} />
                            <ComparisonRow label="System" value={transaction.sourceSystem} />
                        </dl>
                    </div>

                    {/* Match */}
                    <div className="rounded-lg border border-border p-4">
                        <h4 className="mb-3 text-xs font-semibold uppercase tracking-wider text-warning">
                            Matched Record
                        </h4>
                        {matchLoading ? (
                            <div className="flex items-center gap-2 text-sm text-muted-foreground">
                                <Loader2 className="h-4 w-4 animate-spin" />
                                Loading matched record...
                            </div>
                        ) : matchedTransaction ? (
                            <dl className="space-y-3">
                                <ComparisonRow
                                    label="Amount"
                                    value={formatCurrency(matchedTransaction.amount)}
                                    highlight={transaction.amount !== matchedTransaction.amount}
                                />
                                <ComparisonRow
                                    label="Currency"
                                    value={matchedTransaction.currency}
                                    highlight={transaction.currency !== matchedTransaction.currency}
                                />
                                <ComparisonRow label="Counterparty" value={matchedTransaction.counterparty} />
                                <ComparisonRow label="Date" value={matchedTransaction.transactionDate} />
                                <ComparisonRow label="System" value={matchedTransaction.sourceSystem} />
                            </dl>
                        ) : (
                            <p className="text-sm text-muted-foreground">
                                No matching record found
                            </p>
                        )}
                    </div>
                </div>

                {/* Variance */}
                {matchedTransaction && transaction.amount !== matchedTransaction.amount && (
                    <div className="mt-6 rounded-lg border border-destructive/30 bg-destructive/5 p-4">
                        <h4 className="text-sm font-semibold text-destructive">
                            Amount Variance
                        </h4>
                        <p className="mt-1 font-mono text-2xl font-bold text-destructive">
                            {variancePercent(transaction.amount, matchedTransaction.amount)}%
                        </p>
                        <p className="text-xs text-muted-foreground">
                            {formatCurrency(transaction.amount)} vs{' '}
                            {formatCurrency(matchedTransaction.amount)}
                        </p>
                    </div>
                )}
            </div>
        </div>
    )
}

function ComparisonRow({
    label,
    value,
    highlight = false,
}: {
    label: string
    value: string | null
    highlight?: boolean
}) {
    return (
        <div>
            <dt className="text-xs text-muted-foreground">{label}</dt>
            <dd
                className={`mt-0.5 text-sm font-medium ${highlight ? 'text-destructive' : 'text-foreground'
                    }`}
            >
                {value ?? '—'}
            </dd>
        </div>
    )
}
