import { useState } from 'react'
import { AuditLogTable } from '@/components/audit/AuditLogTable'
import { useAuditLogs } from '@/hooks/useAuditLogs'
import { RoleGuard } from '@/components/layout/RoleGuard'
import { ROLES } from '@/lib/constants'
import { ScrollText, Loader2, Filter, ShieldAlert } from 'lucide-react'
import { usePageTitle } from '@/hooks/usePageTitle'

export function AuditLogPage() {
    usePageTitle('Audit Log')
    return (
        <RoleGuard
            allowedRoles={[ROLES.ADMIN, ROLES.AUDITOR]}
            fallback={
                <div className="flex h-[60vh] flex-col items-center justify-center gap-4">
                    <ShieldAlert className="h-12 w-12 text-destructive/60" />
                    <div className="text-center">
                        <h2 className="text-lg font-semibold text-foreground">Access Denied</h2>
                        <p className="mt-1 text-sm text-muted-foreground">
                            You need the <strong>Admin</strong> or <strong>Auditor</strong> role to view audit logs.
                        </p>
                    </div>
                </div>
            }
        >
            <AuditLogContent />
        </RoleGuard>
    )
}

function AuditLogContent() {

    const [actionFilter, setActionFilter] = useState<string>('')
    const [fromDate, setFromDate] = useState<string>('')
    const [toDate, setToDate] = useState<string>('')
    const { data, isLoading } = useAuditLogs({
        action: actionFilter || undefined,
        from: fromDate || undefined,
        to: toDate || undefined,
        size: 100,
    })

    const auditLogs = data?.content ?? []

    return (
        <div className="space-y-6">
            <div className="flex items-center justify-between">
                <div>
                    <h1 className="text-3xl font-bold tracking-tight text-foreground">
                        Audit Log
                    </h1>
                    <p className="mt-1 text-sm text-muted-foreground">
                        Immutable event stream for compliance and governance
                    </p>
                </div>
            </div>

            {/* Filters */}
            <div className="flex flex-wrap items-center gap-3">
                <div className="flex items-center gap-2 text-sm text-muted-foreground">
                    <Filter className="h-4 w-4" />
                    <span>Filter:</span>
                </div>
                <select
                    value={actionFilter}
                    onChange={(e) => setActionFilter(e.target.value)}
                    className="rounded-lg border border-input bg-card px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                >
                    <option value="">All Actions</option>
                    <option value="CREATE">Create</option>
                    <option value="UPDATE">Update</option>
                    <option value="DELETE">Delete</option>
                    <option value="MATCH">Match</option>
                    <option value="UPLOAD">Upload</option>
                    <option value="RESOLVE">Resolve</option>
                </select>

                {/* Date Range Picker (P1.8) */}
                <div className="flex items-center gap-2">
                    <label className="text-xs text-muted-foreground">From:</label>
                    <input
                        type="date"
                        value={fromDate}
                        onChange={(e) => setFromDate(e.target.value)}
                        className="rounded-lg border border-input bg-card px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                    />
                </div>
                <div className="flex items-center gap-2">
                    <label className="text-xs text-muted-foreground">To:</label>
                    <input
                        type="date"
                        value={toDate}
                        onChange={(e) => setToDate(e.target.value)}
                        className="rounded-lg border border-input bg-card px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                    />
                </div>
                {(fromDate || toDate) && (
                    <button
                        onClick={() => { setFromDate(''); setToDate('') }}
                        className="rounded-md px-2 py-1 text-xs text-muted-foreground hover:bg-accent hover:text-foreground"
                    >
                        Clear dates
                    </button>
                )}

                {data && (
                    <span className="text-xs text-muted-foreground">
                        {(data.totalElements ?? 0).toLocaleString()} events
                    </span>
                )}
            </div>

            {/* Table */}
            {isLoading ? (
                <div className="flex items-center justify-center py-16">
                    <Loader2 className="h-6 w-6 animate-spin text-primary" />
                </div>
            ) : auditLogs.length > 0 ? (
                <AuditLogTable data={auditLogs} />
            ) : (
                <div className="rounded-xl border border-border bg-card p-12 text-center">
                    <ScrollText className="mx-auto h-12 w-12 text-muted-foreground/50" />
                    <p className="mt-4 text-sm text-muted-foreground">
                        Audit events will appear here once services are connected.
                    </p>
                </div>
            )}
        </div>
    )
}
