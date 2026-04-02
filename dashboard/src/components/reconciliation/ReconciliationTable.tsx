import { useMemo, useState, useRef } from 'react'
import {
    useReactTable,
    getCoreRowModel,
    getSortedRowModel,
    getFilteredRowModel,
    type ColumnDef,
    type SortingState,
    type ColumnFiltersState,
    flexRender,
} from '@tanstack/react-table'
import { useVirtualizer } from '@tanstack/react-virtual'
import { formatCurrency } from '@/lib/currency'
import { MatchConfidenceBadge } from './MatchConfidenceBadge'
import type { Transaction } from '@/types/transaction'
import { ArrowUpDown, Search } from 'lucide-react'
import { cn } from '@/lib/utils'

interface ReconciliationTableProps {
    data: Transaction[]
    onRowClick?: (tx: Transaction) => void
}

export function ReconciliationTable({ data, onRowClick }: ReconciliationTableProps) {
    const [sorting, setSorting] = useState<SortingState>([])
    const [columnFilters, setColumnFilters] = useState<ColumnFiltersState>([])
    const [globalFilter, setGlobalFilter] = useState('')
    const tableContainerRef = useRef<HTMLDivElement>(null)

    const columns = useMemo<ColumnDef<Transaction>[]>(
        () => [
            {
                accessorKey: 'transactionRef',
                header: ({ column }) => (
                    <button
                        className="flex items-center gap-1 text-xs font-semibold"
                        onClick={() => column.toggleSorting(column.getIsSorted() === 'asc')}
                    >
                        Reference
                        <ArrowUpDown className="h-3 w-3" />
                    </button>
                ),
                cell: ({ getValue }) => (
                    <span className="font-mono text-xs">{getValue<string>()}</span>
                ),
                size: 140,
            },
            {
                accessorKey: 'amount',
                header: ({ column }) => (
                    <button
                        className="flex items-center gap-1 text-xs font-semibold"
                        onClick={() => column.toggleSorting(column.getIsSorted() === 'asc')}
                    >
                        Amount
                        <ArrowUpDown className="h-3 w-3" />
                    </button>
                ),
                cell: ({ row }) => (
                    <span className="font-mono text-sm font-medium">
                        {formatCurrency(row.original.amount, row.original.currency)}
                    </span>
                ),
                size: 130,
            },
            {
                accessorKey: 'counterparty',
                header: 'Counterparty',
                cell: ({ getValue }) => (
                    <span className="text-sm">{getValue<string>()}</span>
                ),
                size: 160,
            },
            {
                accessorKey: 'transactionDate',
                header: ({ column }) => (
                    <button
                        className="flex items-center gap-1 text-xs font-semibold"
                        onClick={() => column.toggleSorting(column.getIsSorted() === 'asc')}
                    >
                        Date
                        <ArrowUpDown className="h-3 w-3" />
                    </button>
                ),
                cell: ({ getValue }) => (
                    <span className="text-xs text-muted-foreground">
                        {new Date(getValue<string>()).toLocaleDateString()}
                    </span>
                ),
                size: 100,
            },
            {
                accessorKey: 'sourceSystem',
                header: 'Source',
                cell: ({ getValue }) => (
                    <span className="rounded-md bg-accent px-2 py-0.5 text-xs">
                        {getValue<string>()}
                    </span>
                ),
                size: 100,
            },
            {
                accessorKey: 'matchStatus',
                header: 'Status',
                cell: ({ row }) => (
                    <MatchConfidenceBadge
                        status={row.original.matchStatus}
                        confidence={row.original.matchConfidence}
                    />
                ),
                size: 140,
                filterFn: 'equals',
            },
        ],
        []
    )

    const table = useReactTable({
        data,
        columns,
        state: { sorting, columnFilters, globalFilter },
        onSortingChange: setSorting,
        onColumnFiltersChange: setColumnFilters,
        onGlobalFilterChange: setGlobalFilter,
        getCoreRowModel: getCoreRowModel(),
        getSortedRowModel: getSortedRowModel(),
        getFilteredRowModel: getFilteredRowModel(),
    })

    const { rows } = table.getRowModel()

    // Virtual row rendering for 100K+ rows
    const rowVirtualizer = useVirtualizer({
        count: rows.length,
        getScrollElement: () => tableContainerRef.current,
        estimateSize: () => 48,
        overscan: 10,
    })

    return (
        <div className="space-y-4">
            {/* Toolbar */}
            <div className="flex items-center gap-3">
                <div className="relative flex-1">
                    <Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
                    <input
                        type="text"
                        placeholder="Search transactions..."
                        value={globalFilter}
                        onChange={(e) => setGlobalFilter(e.target.value)}
                        className="w-full rounded-lg border border-input bg-card py-2 pl-10 pr-4 text-sm text-foreground placeholder:text-muted-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                    />
                </div>

                {/* Status filter */}
                <select
                    aria-label="Filter by match status"
                    value={(columnFilters.find((f) => f.id === 'matchStatus')?.value as string) ?? ''}
                    onChange={(e) =>
                        setColumnFilters(
                            e.target.value
                                ? [{ id: 'matchStatus', value: e.target.value }]
                                : []
                        )
                    }
                    className="rounded-lg border border-input bg-card px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                >
                    <option value="">All Status</option>
                    <option value="MATCHED">Matched</option>
                    <option value="UNMATCHED">Unmatched</option>
                    <option value="DISCREPANCY">Discrepancy</option>
                    <option value="MANUAL_REVIEW">Manual Review</option>
                    <option value="AI_SUGGESTED">AI Suggested</option>
                    <option value="APPROVED">Approved</option>
                    <option value="REJECTED">Rejected</option>
                </select>

                <span className="text-xs text-muted-foreground">
                    {rows.length.toLocaleString()} transactions
                </span>
            </div>

            {/* Virtualized Table */}
            <div
                ref={tableContainerRef}
                className="overflow-auto rounded-xl border border-border"
                style={{ height: '600px' }}
            >
                <table className="w-full">
                    <thead className="sticky top-0 z-10 bg-card">
                        {table.getHeaderGroups().map((headerGroup) => (
                            <tr key={headerGroup.id} className="border-b border-border">
                                {headerGroup.headers.map((header) => (
                                    <th
                                        key={header.id}
                                        className="px-4 py-3 text-left text-xs font-semibold uppercase tracking-wider text-muted-foreground"
                                        style={{ width: header.getSize() }}
                                    >
                                        {header.isPlaceholder
                                            ? null
                                            : flexRender(header.column.columnDef.header, header.getContext())}
                                    </th>
                                ))}
                            </tr>
                        ))}
                    </thead>
                    <tbody
                        style={{
                            height: `${rowVirtualizer.getTotalSize()}px`,
                            position: 'relative',
                        }}
                    >
                        {rowVirtualizer.getVirtualItems().map((virtualRow) => {
                            const row = rows[virtualRow.index]
                            return (
                                <tr
                                    key={row.id}
                                    onClick={() => onRowClick?.(row.original)}
                                    className={cn(
                                        'cursor-pointer border-b border-border transition-colors hover:bg-accent/50',
                                        row.original.matchStatus === 'DISCREPANCY' && 'bg-destructive/5'
                                    )}
                                    style={{
                                        height: `${virtualRow.size}px`,
                                        position: 'absolute',
                                        top: 0,
                                        transform: `translateY(${virtualRow.start}px)`,
                                        width: '100%',
                                        display: 'table-row',
                                    }}
                                >
                                    {row.getVisibleCells().map((cell) => (
                                        <td
                                            key={cell.id}
                                            className="px-4 py-2"
                                            style={{ width: cell.column.getSize() }}
                                        >
                                            {flexRender(cell.column.columnDef.cell, cell.getContext())}
                                        </td>
                                    ))}
                                </tr>
                            )
                        })}
                    </tbody>
                </table>

                {rows.length === 0 && (
                    <div className="flex h-48 items-center justify-center text-sm text-muted-foreground">
                        No transactions found
                    </div>
                )}
            </div>
        </div>
    )
}
