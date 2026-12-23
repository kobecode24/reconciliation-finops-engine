import { useMemo } from 'react'
import {
    useReactTable,
    getCoreRowModel,
    getSortedRowModel,
    getFilteredRowModel,
    type ColumnDef,
    type SortingState,
    flexRender,
} from '@tanstack/react-table'
import type { AuditLog } from '@/types/audit'
import { useState } from 'react'
import { ArrowUpDown } from 'lucide-react'
import { formatDistanceToNow } from 'date-fns'

interface AuditLogTableProps {
    data: AuditLog[]
}

export function AuditLogTable({ data }: AuditLogTableProps) {
    const [sorting, setSorting] = useState<SortingState>([
        { id: 'createdAt', desc: true },
    ])

    const columns = useMemo<ColumnDef<AuditLog>[]>(
        () => [
            {
                accessorKey: 'createdAt',
                header: ({ column }) => (
                    <button
                        className="flex items-center gap-1 text-xs font-semibold"
                        onClick={() => column.toggleSorting(column.getIsSorted() === 'asc')}
                    >
                        Time
                        <ArrowUpDown className="h-3 w-3" />
                    </button>
                ),
                cell: ({ getValue }) => (
                    <span className="text-xs text-muted-foreground">
                        {formatDistanceToNow(new Date(getValue<string>()), { addSuffix: true })}
                    </span>
                ),
                size: 140,
            },
            {
                accessorKey: 'action',
                header: 'Action',
                cell: ({ getValue }) => {
                    const action = getValue<string>()
                    const colors: Record<string, string> = {
                        CREATE: 'bg-success/15 text-success',
                        UPDATE: 'bg-primary/15 text-primary',
                        DELETE: 'bg-destructive/15 text-destructive',
                        MATCH: 'bg-success/15 text-success',
                        REJECT: 'bg-destructive/15 text-destructive',
                        STATUS_CHANGE: 'bg-primary/15 text-primary',
                    }
                    return (
                        <span
                            className={`inline-flex rounded-full px-2 py-0.5 text-xs font-semibold ${colors[action] ?? 'bg-muted text-muted-foreground'
                                }`}
                        >
                            {action}
                        </span>
                    )
                },
                size: 100,
            },
            {
                accessorKey: 'entityType',
                header: 'Entity',
                cell: ({ getValue }) => (
                    <span className="text-sm">{getValue<string>()}</span>
                ),
                size: 120,
            },
            {
                accessorKey: 'entityId',
                header: 'Entity ID',
                cell: ({ getValue }) => (
                    <span className="font-mono text-xs text-muted-foreground">
                        {getValue<string>().slice(0, 8)}...
                    </span>
                ),
                size: 100,
            },
            {
                accessorKey: 'actor',
                header: 'Actor',
                cell: ({ getValue }) => (
                    <span className="text-sm">{getValue<string>()}</span>
                ),
                size: 140,
            },
            {
                accessorKey: 'traceId',
                header: 'Trace ID',
                cell: ({ row: { original: { traceId } } }) => (
                    <span className="font-mono text-xs text-muted-foreground">
                        {traceId ? `${traceId.slice(0, 12)}...` : '—'}
                    </span>
                ),
                size: 120,
            },
        ],
        []
    )

    const table = useReactTable({
        data,
        columns,
        state: { sorting },
        onSortingChange: setSorting,
        getCoreRowModel: getCoreRowModel(),
        getSortedRowModel: getSortedRowModel(),
        getFilteredRowModel: getFilteredRowModel(),
    })

    return (
        <div className="overflow-auto rounded-xl border border-border">
            <table className="w-full">
                <thead className="bg-card">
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
                <tbody>
                    {table.getRowModel().rows.map((row) => (
                        <tr
                            key={row.id}
                            className="border-b border-border transition-colors hover:bg-accent/50"
                        >
                            {row.getVisibleCells().map((cell) => (
                                <td key={cell.id} className="px-4 py-2.5">
                                    {flexRender(cell.column.columnDef.cell, cell.getContext())}
                                </td>
                            ))}
                        </tr>
                    ))}
                </tbody>
            </table>

            {data.length === 0 && (
                <div className="flex h-48 items-center justify-center text-sm text-muted-foreground">
                    No audit events found
                </div>
            )}
        </div>
    )
}
