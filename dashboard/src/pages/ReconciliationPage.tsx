import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { ReconciliationTable } from '@/components/reconciliation/ReconciliationTable'
import { DiscrepancyPanel } from '@/components/reconciliation/DiscrepancyPanel'
import { fetchBatches, fetchTransactions } from '@/services/batchService'
import type { Transaction } from '@/types/transaction'
import { FileSearch, Loader2 } from 'lucide-react'

export function ReconciliationPage() {
    const [selectedBatchId, setSelectedBatchId] = useState<string | null>(null)
    const [selectedTx, setSelectedTx] = useState<Transaction | null>(null)

    const { data: batchesData } = useQuery({
        queryKey: ['batches', { status: 'COMPLETED' }],
        queryFn: () => fetchBatches({ status: 'COMPLETED', size: 100 }),
    })

    const { data: txData, isLoading: txLoading } = useQuery({
        queryKey: ['transactions', selectedBatchId],
        queryFn: () => fetchTransactions(selectedBatchId!, { size: 10000 }),
        enabled: !!selectedBatchId,
    })

    const batches = batchesData?.content ?? []
    const transactions = txData?.content ?? []

    return (
        <div className="space-y-6">
            <div className="flex items-center justify-between">
                <div>
                    <h1 className="text-3xl font-bold tracking-tight text-foreground">
                        Reconciliation Results
                    </h1>
                    <p className="mt-1 text-sm text-muted-foreground">
                        View and analyze transaction matching results
                    </p>
                </div>
            </div>

            {/* Batch Selector */}
            <div className="flex items-center gap-3">
                <select
                    value={selectedBatchId ?? ''}
                    onChange={(e) => {
                        setSelectedBatchId(e.target.value || null)
                        setSelectedTx(null)
                    }}
                    className="rounded-lg border border-input bg-card px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                >
                    <option value="">Select a batch...</option>
                    {batches.map((b) => (
                        <option key={b.id} value={b.id}>
                            {b.fileName} — {(b.totalRecords ?? 0).toLocaleString()} records
                        </option>
                    ))}
                </select>
            </div>

            {/* Table or Empty State */}
            {!selectedBatchId ? (
                <div className="rounded-xl border border-border bg-card p-12 text-center">
                    <FileSearch className="mx-auto h-12 w-12 text-muted-foreground/50" />
                    <p className="mt-4 text-sm text-muted-foreground">
                        Select a completed batch to view reconciliation results.
                    </p>
                    <p className="mt-1 text-xs text-muted-foreground/70">
                        Powered by TanStack Table with virtual row scrolling
                    </p>
                </div>
            ) : txLoading ? (
                <div className="flex items-center justify-center py-16">
                    <Loader2 className="h-6 w-6 animate-spin text-primary" />
                </div>
            ) : (
                <ReconciliationTable
                    data={transactions}
                    onRowClick={(tx) => setSelectedTx(tx)}
                />
            )}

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
