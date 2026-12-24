import { useState } from 'react'
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router-dom'
import { Bot, Check, X } from 'lucide-react'
import { bulkApprove, decide, listPending } from '@/api/finops'
import type { Match } from '@/api/types'
import { MatchMembers, TextDialog } from '@/components/finops/shared'
import { useAuth } from '@/hooks/useAuth'
import { Badge, Button, Card, Dialog, ErrorNote, Field, Loading, PageHeader } from '@/components/ui'
import { CHECKERS } from '@/lib/constants'
import { formatCurrency } from '@/lib/currency'
import { useUserName } from '@/hooks/useLookups'
import { RULE_NAMES } from '@/lib/format'
import { inputClass } from '@/lib/styles'

export function ReviewPage() {
    const [page, setPage] = useState(0)
    const [params, setParams] = useSearchParams()
    const runId = params.get('run') ?? ''
    const [bulk, setBulk] = useState(false)
    const { roles } = useAuth()
    const canDecide = CHECKERS.some((role) => roles.includes(role))
    const query = useQuery({
        queryKey: ['review', runId, page], queryFn: () => listPending(runId, page), placeholderData: keepPreviousData, refetchInterval: 15_000,
    })
    const total = query.data?.page.totalElements

    return (
        <div className="space-y-6">
            <PageHeader title="Review" subtitle={total === undefined ? undefined : `${total} ${total === 1 ? 'proposal waits' : 'proposals wait'} for a second person`}>
                {runId && <Button onClick={() => { setParams({}); setPage(0) }}>Show all reconciliations</Button>}
                {canDecide && <Button onClick={() => setBulk(true)}><Bot className="h-4 w-4" aria-hidden /> Approve AI suggestions</Button>}
            </PageHeader>
            {!canDecide && <p className="text-sm text-muted-foreground">Only checkers can decide. You can follow what is waiting.</p>}
            <ErrorNote error={query.error} />
            {query.isPending && <Loading />}
            {query.data?.content.length === 0 && <Card><p className="py-8 text-center text-sm text-muted-foreground">Nothing is waiting.</p></Card>}
            <div className="space-y-4">
                {query.data?.content.map((match) => <Proposal key={match.id} match={match} canDecide={canDecide} />)}
            </div>
            {query.data && query.data.page.totalPages > 1 && (
                <div className="flex justify-end gap-2">
                    <Button disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</Button>
                    <Button disabled={page + 1 >= query.data.page.totalPages} onClick={() => setPage(page + 1)}>Next</Button>
                </div>
            )}
            {bulk && <BulkDialog onClose={() => setBulk(false)} />}
        </div>
    )
}

function Proposal({ match, canDecide }: { match: Match; canDecide: boolean }) {
    const queryClient = useQueryClient()
    const userName = useUserName()
    const [rejecting, setRejecting] = useState(false)
    const unmatch = match.status === 'UNMATCH_PROPOSED'
    const approve = useMutation({ mutationFn: () => decide(match.id, true, ''), onSuccess: () => queryClient.invalidateQueries() })
    return (
        <Card>
            <article aria-label={unmatch ? 'Take apart' : RULE_NAMES[match.rule]} className="space-y-4">
                <div className="flex flex-wrap items-center gap-2 text-sm">
                    <Badge tone={unmatch ? 'warn' : 'info'}>{unmatch ? 'Take apart' : RULE_NAMES[match.rule]}</Badge>
                    {match.rule === 'AI' && <span className="text-muted-foreground">{match.confidence}% confident, {match.model ?? 'from earlier decisions'}</span>}
                    {match.proposedBy && <span className="text-muted-foreground">by {userName(match.proposedBy)}</span>}
                    {match.discrepancy && <Badge tone="warn">Difference {formatCurrency(match.residual, match.currency)}</Badge>}
                    <Link to={`/runs/${match.runId}`} className="ml-auto text-xs text-primary hover:underline">{match.runName}</Link>
                </div>
                <MatchMembers match={match} />
                {match.reason && <p className="text-sm text-muted-foreground">{match.reason}</p>}
                <ErrorNote error={approve.error} />
                {canDecide && (
                    <div className="flex justify-end gap-2">
                        <Button onClick={() => setRejecting(true)}><X className="h-4 w-4" aria-hidden /> Reject</Button>
                        <Button variant="primary" busy={approve.isPending} onClick={() => approve.mutate()}><Check className="h-4 w-4" aria-hidden /> Approve</Button>
                    </div>
                )}
            </article>
            {rejecting && (
                <TextDialog title="Reject this proposal" label="Reason" confirm="Reject" danger
                    onConfirm={(note) => decide(match.id, false, note)} onClose={() => setRejecting(false)} />
            )}
        </Card>
    )
}

function BulkDialog({ onClose }: { onClose: () => void }) {
    const queryClient = useQueryClient()
    const [confidence, setConfidence] = useState(90)
    const [note, setNote] = useState('')
    const mutation = useMutation({ mutationFn: () => bulkApprove(confidence, note), onSuccess: () => queryClient.invalidateQueries() })
    return (
        <Dialog title="Approve AI suggestions" onClose={onClose}>
            {mutation.data ? (
                <div className="space-y-4 text-sm">
                    <p>{mutation.data.approved} approved{mutation.data.skipped > 0 && `, ${mutation.data.skipped} skipped because you uploaded one of the files or somebody was faster`}.</p>
                    <div className="flex justify-end"><Button variant="primary" onClick={onClose}>Close</Button></div>
                </div>
            ) : (
                <form className="space-y-4" onSubmit={(event) => { event.preventDefault(); mutation.mutate() }}>
                    <Field label={`At least ${confidence}% confident`}>
                        {(id) => <input id={id} type="range" min={60} max={100} step={5} className="w-full accent-primary" value={confidence} onChange={(event) => setConfidence(Number(event.target.value))} />}
                    </Field>
                    <Field label="Reason">{(id) => <textarea id={id} required rows={2} className={inputClass} value={note} onChange={(event) => setNote(event.target.value)} />}</Field>
                    <ErrorNote error={mutation.error} />
                    <div className="flex justify-end gap-2">
                        <Button onClick={onClose}>Cancel</Button>
                        <Button type="submit" variant="primary" busy={mutation.isPending} disabled={!note.trim()}>Approve all</Button>
                    </div>
                </form>
            )}
        </Dialog>
    )
}
