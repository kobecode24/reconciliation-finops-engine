import { useState } from 'react'
import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query'
import { ShieldAlert, ShieldCheck } from 'lucide-react'
import { listAudit, verifyAudit } from '@/api/finops'
import type { AuditEntry } from '@/api/types'
import { RoleGuard } from '@/components/layout/RoleGuard'
import { Button, Card, DataTable, Dialog, ErrorNote, PageHeader } from '@/components/ui'
import { AUDITORS } from '@/lib/constants'
import { useUserName } from '@/hooks/useLookups'
import { formatTime } from '@/lib/format'
import { inputClass } from '@/lib/styles'
import { cn } from '@/lib/utils'

const ACTIONS = {
    FILE_UPLOAD: 'Upload', FILE_DOWNLOAD: 'Download', CREATE: 'Created', UPDATE: 'Changed', STATUS_CHANGE: 'New status', MATCH: 'Approved',
    REJECT: 'Rejected', MANUAL_OVERRIDE: 'Settled by hand', LOGIN: 'Login', LOGIN_FAILED: 'Failed login', LOGOUT: 'Logout',
}

/** RUN_SIGNED_OFF becomes "Run signed off" */
const readable = (type: string) => type.charAt(0) + type.slice(1).toLowerCase().replaceAll('_', ' ')

export function AuditPage() {
    return (
        <RoleGuard allowedRoles={AUDITORS} fallback={<PageHeader title="Audit log" subtitle="Only auditors and admins can see the audit log." />}>
            <AuditLog />
        </RoleGuard>
    )
}

function AuditLog() {
    const [filter, setFilter] = useState({ action: '', from: '', to: '' })
    const [page, setPage] = useState(0)
    const [shown, setShown] = useState<AuditEntry>()
    const userName = useUserName()
    const query = useQuery({
        queryKey: ['audit', filter, page], queryFn: () => listAudit({ ...filter, page, size: 50 }), placeholderData: keepPreviousData,
    })
    const verify = useMutation({ mutationFn: verifyAudit })
    const change = (part: Partial<typeof filter>) => { setFilter({ ...filter, ...part }); setPage(0) }
    return (
        <div className="space-y-6">
            <PageHeader title="Audit log" subtitle="Every entry contains the hash of the one before, so a change afterwards is found.">
                <Button busy={verify.isPending} onClick={() => verify.mutate()}><ShieldCheck className="h-4 w-4" aria-hidden /> Check integrity</Button>
            </PageHeader>
            <ErrorNote error={verify.error} />
            {verify.data && (
                <div role="status" className={`flex items-center gap-2 rounded-lg border p-3 text-sm ${verify.data.intact ? 'border-success/40 bg-success/10' : 'border-destructive/40 bg-destructive/10'}`}>
                    {verify.data.intact ? <ShieldCheck className="h-4 w-4 text-success" aria-hidden /> : <ShieldAlert className="h-4 w-4 text-destructive" aria-hidden />}
                    {verify.data.intact
                        ? `All ${verify.data.entries.toLocaleString('en')} entries are unchanged${verify.data.digest === 'MATCH' ? `, also compared with the digest of ${verify.data.digestDate}` : '. There is no stored digest to compare with yet'}.`
                        : verify.data.brokenAt !== null ? `The log was changed at position ${verify.data.brokenAt}.` : `The log does not fit the digest of ${verify.data.digestDate}. It was rewritten.`}
                </div>
            )}
            <Card>
                <div className="mb-4 flex flex-wrap gap-2">
                    <select aria-label="Action" className={cn(inputClass, 'w-auto')} value={filter.action} onChange={(event) => change({ action: event.target.value })}>
                        <option value="">All actions</option>
                        {Object.entries(ACTIONS).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
                    </select>
                    <input aria-label="From" type="date" className={cn(inputClass, 'w-auto')} value={filter.from} onChange={(event) => change({ from: event.target.value })} />
                    <input aria-label="To" type="date" className={cn(inputClass, 'w-auto')} value={filter.to} onChange={(event) => change({ to: event.target.value })} />
                </div>
                <DataTable query={query} onPage={setPage} empty="No entries." columns={[
                    { header: 'Time', cell: (entry) => formatTime(entry.createdAt) },
                    { header: 'What', cell: (entry) => <button type="button" className="text-left text-primary hover:underline" onClick={() => setShown(entry)}>{readable(entry.eventType)}</button> },
                    { header: 'Who', cell: (entry) => userName(entry.actor) },
                    { header: 'Action', cell: (entry) => ACTIONS[entry.action as keyof typeof ACTIONS] ?? entry.action },
                ]} />
            </Card>
            {shown && (
                <Dialog wide title={readable(shown.eventType)} onClose={() => setShown(undefined)}>
                    <p className="mb-3 text-sm text-muted-foreground">{formatTime(shown.createdAt)}, {userName(shown.actor)}{shown.ipAddress && ` from ${shown.ipAddress}`}</p>
                    <p className="mb-3 font-mono text-xs text-muted-foreground">{shown.entityType} {shown.entityId}</p>
                    {([['Before', shown.previousState], ['After', shown.newState]] as const).map(([label, state]) => state && (
                        <div key={label} className="mb-3">
                            <h4 className="mb-1 text-xs font-medium text-muted-foreground">{label}</h4>
                            <pre className="max-h-64 overflow-auto rounded-lg bg-muted/50 p-3 text-xs">{JSON.stringify(state, null, 2)}</pre>
                        </div>
                    ))}
                </Dialog>
            )}
        </div>
    )
}
