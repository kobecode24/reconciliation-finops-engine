import { useState } from 'react'
import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query'
import { ShieldAlert, ShieldCheck } from 'lucide-react'
import { listAudit, verifyAudit } from '@/api/finops'
import type { AuditEntry } from '@/api/types'
import { RoleGuard } from '@/components/layout/RoleGuard'
import { Button, Card, DataTable, Dialog, Empty, ErrorNote, PageHeader } from '@/components/ui'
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
                <div role="status" className={cn('flex items-start gap-3 rounded-lg px-4 py-3', verify.data.intact ? 'bg-muted' : 'bg-bad-soft')}>
                    {verify.data.intact ? <ShieldCheck className="mt-0.5 h-5 w-5 shrink-0 text-primary" aria-hidden /> : <ShieldAlert className="mt-0.5 h-5 w-5 shrink-0 text-bad" aria-hidden />}
                    <span>
                        {verify.data.intact
                            ? `All ${verify.data.entries.toLocaleString('en')} entries are unchanged${verify.data.digest === 'MATCH' ? `, also compared with the digest of ${verify.data.digestDate}` : '. There is no stored digest to compare with yet'}.`
                            : verify.data.brokenAt !== null ? `The log was changed at position ${verify.data.brokenAt}.` : `The log does not fit the digest of ${verify.data.digestDate}. It was rewritten.`}
                    </span>
                </div>
            )}
            <Card sheet>
                <div className="flex flex-wrap items-center gap-2 border-b border-border p-3 md:px-5 max-md:[&>select]:min-w-0 max-md:[&>select]:max-w-none max-md:[&>select]:flex-1 max-md:[&>select]:basis-36">
                    <select aria-label="Action" className={cn(inputClass, 'w-auto')} value={filter.action} onChange={(event) => change({ action: event.target.value })}>
                        <option value="">All actions</option>
                        {Object.entries(ACTIONS).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
                    </select>
                    <input aria-label="From" title="From" type="date" className={cn(inputClass, 'w-auto')} value={filter.from} onChange={(event) => change({ from: event.target.value })} />
                    <input aria-label="To" title="To" type="date" className={cn(inputClass, 'w-auto')} value={filter.to} onChange={(event) => change({ to: event.target.value })} />
                </div>
                <DataTable label="Entries" query={query} onPage={setPage} empty={<Empty title="No entries">No entry fits the filter.</Empty>} columns={[
                    { header: 'Time', cell: (entry) => formatTime(entry.createdAt) },
                    { header: 'What', phone: 'lead', cell: (entry) => <button type="button" aria-haspopup="dialog" className="min-h-6 text-left font-semibold text-primary underline-offset-3 hover:underline" onClick={() => setShown(entry)}>{readable(entry.eventType)}</button> },
                    { header: 'Who', cell: (entry) => userName(entry.actor) },
                    { header: 'Action', cell: (entry) => ACTIONS[entry.action as keyof typeof ACTIONS] ?? entry.action },
                ]} />
            </Card>
            {shown && (
                <Dialog wide title={readable(shown.eventType)} onClose={() => setShown(undefined)}>
                    <p className="mb-3 text-sm text-muted-foreground">{formatTime(shown.createdAt)}, {userName(shown.actor)}{shown.ipAddress && ` from ${shown.ipAddress}`}</p>
                    <p className="mb-3 text-sm break-all text-muted-foreground">{shown.entityType} {shown.entityId}</p>
                    {([['Before', shown.previousState], ['After', shown.newState]] as const).map(([label, state]) => state && (
                        <div key={label} className="mb-3">
                            <h3 className="mb-1 font-medium">{label}</h3>
                            <pre tabIndex={0} aria-label={label} className="max-h-64 overflow-auto rounded-lg bg-muted p-3 text-[13px]">{JSON.stringify(state, null, 2)}</pre>
                        </div>
                    ))}
                </Dialog>
            )}
        </div>
    )
}
