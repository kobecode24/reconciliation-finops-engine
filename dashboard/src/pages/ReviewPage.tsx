import { useState } from 'react'
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router-dom'
import { bulkApprove, listPending } from '@/api/finops'
import type { Match } from '@/api/types'
import { Decide } from '@/components/finops/Decide'
import { PairRow, Sides } from '@/components/finops/Sides'
import { useAuth } from '@/hooks/useAuth'
import { Button, Card, Dialog, Empty, ErrorNote, Field, Loading, PageHeader } from '@/components/ui'
import { CHECKERS } from '@/lib/constants'
import { useUserName } from '@/hooks/useLookups'
import { RULE_NAMES, runName } from '@/lib/format'
import { inputClass, linkClass } from '@/lib/styles'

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
                {canDecide && <Button onClick={() => setBulk(true)}>Approve AI suggestions</Button>}
            </PageHeader>
            {!canDecide && <p className="text-muted-foreground">Only checkers can decide. You can follow what is waiting.</p>}
            {!query.data ? query.error ? <ErrorNote error={query.error} retry={query.refetch} /> : <Card sheet><Loading rows={3} /></Card>
                : query.data.content.length === 0 ? (
                    <Card sheet><Empty title="Nothing is waiting.">Proposals of the rules, of the AI and of your colleagues appear here.</Empty></Card>
                ) : query.data.content.map((match) => <Proposal key={match.id} match={match} canDecide={canDecide} />)}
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
    const userName = useUserName()
    const unmatch = match.status === 'UNMATCH_PROPOSED'
    const name = unmatch ? 'Take apart' : RULE_NAMES[match.rule]
    return (
        <article aria-label={name} className="overflow-clip rounded-xl bg-card shadow-[0_0_0_1px_var(--border)] max-md:-mx-4 max-md:rounded-none">
            <div className="flex flex-wrap items-baseline justify-between gap-x-4 px-4 py-2.5 md:px-5">
                <p>
                    <strong className="font-semibold">{name}</strong>
                    {match.rule === 'AI' && <span className="text-muted-foreground">, {match.confidence}% confident, {match.model ?? 'from earlier decisions'}</span>}
                    {match.proposedBy && <> <span className="text-muted-foreground">by {userName(match.proposedBy)}</span></>}
                </p>
                <Link to={`/runs/${match.runId}`} className={linkClass}>{runName(match.runName)}</Link>
            </div>
            <Sides label={name}><PairRow match={match} below={<Decide match={match} canDecide={canDecide} />} /></Sides>
        </article>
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
                <div className="space-y-4">
                    <p>{mutation.data.approved} approved{mutation.data.skipped > 0 && `, ${mutation.data.skipped} skipped because you uploaded one of the files or somebody was faster`}.</p>
                    <div className="flex justify-end"><Button variant="primary" onClick={onClose}>Close</Button></div>
                </div>
            ) : (
                <form className="space-y-4" onSubmit={(event) => { event.preventDefault(); mutation.mutate() }}>
                    <Field label={`At least ${confidence}% confident`}>
                        {(id) => <input id={id} type="range" min={60} max={100} step={5} className="h-10 w-full" value={confidence} onChange={(event) => setConfidence(Number(event.target.value))} />}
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
