import { useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import { getRun, listBreaks, listMatches, proposeMatch, proposeUnmatch, signOff } from '@/api/finops'
import type { Break, Match, RunDetail } from '@/api/types'
import { Decide } from '@/components/finops/Decide'
import { Amount, DownloadButton, TextDialog } from '@/components/finops/shared'
import { OpenRow, PairRow, Sides } from '@/components/finops/Sides'
import { Timeline } from '@/components/finops/Timeline'
import { useAuth } from '@/hooks/useAuth'
import { Button, Card, Dialog, Empty, ErrorNote, Loading, PageHeader, Paging, StatusBadge } from '@/components/ui'
import { CHECKERS, MAKERS } from '@/lib/constants'
import { formatCurrency } from '@/lib/currency'
import { useUserName } from '@/hooks/useLookups'
import { RULE_NAMES, formatTime, runTitle } from '@/lib/format'
import { linkClass } from '@/lib/styles'

/** Part of the keys of the lists, so that they are loaded again together with the numbers above them. */
const progress = (run: RunDetail) => `${run.status} ${run.matched} ${run.pending} ${run.open}`
const count = (value: number) => value.toLocaleString('en')

export function RunPage() {
    const { runId = '' } = useParams()
    const { roles } = useAuth()
    const userName = useUserName()
    const [signing, setSigning] = useState(false)
    const query = useQuery({
        queryKey: ['run', runId], queryFn: () => getRun(runId),
        refetchInterval: ({ state }) => (state.data?.status === 'MATCHING' ? 1_500 : 15_000),
    })
    const run = query.data
    if (query.error && !query.data) return <ErrorNote error={query.error} retry={query.refetch} />
    if (!run) return <Loading />

    const may = (group: readonly string[]) => group.some((role) => roles.includes(role))
    const canSign = may(CHECKERS) && run.status === 'COMPLETED' && run.pending === 0 && !run.signedOffAt
    const canPropose = !run.signedOffAt && may(MAKERS)
    return (
        <div className="space-y-7">
            <PageHeader {...runTitle(run.name)} subtitle={
                <>
                    <p className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-foreground">
                        <StatusBadge status={run.signedOffAt ? 'SIGNED_OFF' : run.status} />
                        <span>{count(run.matched)} matched{run.discrepancies > 0 && `, ${count(run.discrepancies)} with a difference`}, {count(run.pending)} to decide, {count(run.open)} open</span>
                    </p>
                    <p className="mt-1">Started {formatTime(run.createdAt)} by {userName(run.createdBy)}, rules version {run.ruleVersion}</p>
                </>
            }>
                <DownloadButton path={`/runs/${run.id}/report.pdf`}>PDF</DownloadButton>
                <DownloadButton path={`/runs/${run.id}/report.xlsx`}>Excel</DownloadButton>
                {canSign && <Button variant="primary" onClick={() => setSigning(true)}>Sign off</Button>}
            </PageHeader>

            {run.errorMessage && <ErrorNote error={run.errorMessage} />}
            {run.signedOffAt && (
                <div className="rounded-lg bg-muted px-4 py-3">
                    <p>Signed off by <strong>{userName(run.signedOffBy)}</strong> on {formatTime(run.signedOffAt)}. Nothing in this run can be changed any more.</p>
                    {run.signOffNote && <p className="mt-1 text-muted-foreground">{run.signOffNote}</p>}
                </div>
            )}

            {run.pending > 0 && <Proposals run={run} canDecide={may(CHECKERS)} />}
            <OpenItems run={run} canPropose={canPropose} />
            <Matches run={run} canPropose={canPropose} />
            <Timeline run={run} />

            <Card title="Files">
                <ul className="space-y-1.5">
                    {run.statements.map((file) => (
                        <li key={file.id} className="flex flex-wrap justify-between gap-x-4">
                            <Link to={`/batch/${file.id}`} className={`${linkClass} break-all`}>{file.fileName}</Link>
                            <span className="text-muted-foreground">{file.side === 'BANK' ? 'Bank' : file.side === 'ERP' ? 'Ledger' : 'Both sides'}, {file.totalRecords?.toLocaleString('en')} rows</span>
                        </li>
                    ))}
                </ul>
            </Card>

            {signing && (
                <TextDialog title="Sign off this reconciliation" label="Note (optional)" confirm="Sign off" required={false}
                    onConfirm={(note) => signOff(run.id, note)} onClose={() => setSigning(false)}>
                    <p className="text-muted-foreground">
                        {run.open > 0 ? `${run.open === 1 ? '1 item is' : `${count(run.open)} items are`} still open. They stay in the queue and are offered to the next run. ` : ''}
                        The report is stored and the run cannot be changed afterwards.
                    </p>
                </TextDialog>
            )}
        </div>
    )
}

function Proposals({ run, canDecide }: { run: RunDetail; canDecide: boolean }) {
    const query = useQuery({
        queryKey: ['matches', run.id, 'pending', progress(run)], queryFn: () => listMatches(run.id, 0, ['PROPOSED', 'UNMATCH_PROPOSED']), placeholderData: keepPreviousData,
    })
    return (
        <Card sheet title="To decide" actions={
            <p className="text-muted-foreground">
                {count(run.pending)} {run.pending === 1 ? 'proposal waits' : 'proposals wait'} for a second person.{' '}
                <Link to={`/review?run=${run.id}`} className={linkClass}>Review</Link>
            </p>
        }>
            {query.data ? (
                <Sides label="To decide">
                    {query.data.content.slice(0, 5).map((match) => <PairRow key={match.id} match={match} below={<Decide match={match} canDecide={canDecide} />} />)}
                </Sides>
            ) : query.error ? <div className="p-4"><ErrorNote error={query.error} retry={query.refetch} /></div> : <Loading rows={2} />}
        </Card>
    )
}

function OpenItems({ run, canPropose }: { run: RunDetail; canPropose: boolean }) {
    const [page, setPage] = useState(0)
    const [selected, setSelected] = useState<Map<string, Break>>(new Map())
    const [matching, setMatching] = useState(false)
    const query = useQuery({
        queryKey: ['breaks', 'run', run.id, page, progress(run)], queryFn: () => listBreaks({ runId: run.id, page, size: 20 }), placeholderData: keepPreviousData,
    })
    const toggle = (item: Break) => setSelected((current) => {
        const next = new Map(current)
        if (!next.delete(item.id)) next.set(item.id, item)
        return next
    })
    const items = [...selected.values()]
    const bothSides = new Set(items.map((item) => item.side)).size === 2
    return (
        <Card sheet title="Open items" note={canPropose && items.length === 0 && run.open > 0 && 'Choose what belongs together'} actions={canPropose && items.length > 0 && (
            <span className="flex flex-wrap items-center gap-3">
                {!bothSides && <span className="text-muted-foreground">Choose at least one bank and one ledger item</span>}
                <Button variant="primary" disabled={!bothSides} onClick={() => setMatching(true)}>Match {items.length} selected</Button>
            </span>
        )}>
            {!query.data ? query.error ? <div className="p-4"><ErrorNote error={query.error} retry={query.refetch} /></div> : <Loading />
                : query.data.content.length === 0 ? <Empty title="Nothing is open." /> : (
                    <>
                        <Sides label="Open items" choose={canPropose}>
                            {query.data.content.map((item) => (
                                <OpenRow key={item.id} item={item} choose={canPropose ? (
                                    <label className="inline-flex h-11 w-9 items-center justify-center">
                                        <input type="checkbox" aria-label={`Select ${item.counterparty ?? item.reference ?? 'row'}`} className="h-5 w-5" checked={selected.has(item.id)}
                                            disabled={item.matchStatus !== 'UNMATCHED'} onChange={() => toggle(item)} />
                                    </label>
                                ) : undefined} />
                            ))}
                        </Sides>
                        <Paging page={query.data.page} onPage={setPage} />
                    </>
                )}
            {matching && (
                <TextDialog title="Match by hand" label="Why do these belong together?" confirm="Propose match"
                    onConfirm={(reason) => proposeMatch(run.id, items.map((item) => item.transactionId), reason).then(() => setSelected(new Map()))}
                    onClose={() => setMatching(false)}>
                    <ul className="space-y-1">
                        {items.map((item) => (
                            <li key={item.id} className="flex justify-between gap-3">
                                <span className="min-w-0 break-words">{item.side === 'BANK' ? 'Bank' : 'Ledger'}: {item.counterparty ?? item.reference ?? item.date}</span>
                                <Amount value={item.amount} currency={item.currency} />
                            </li>
                        ))}
                    </ul>
                    <p className="text-muted-foreground">A checker who did not upload these files has to approve it.</p>
                </TextDialog>
            )}
        </Card>
    )
}

function Matches({ run, canPropose }: { run: RunDetail; canPropose: boolean }) {
    const [page, setPage] = useState(0)
    const [shown, setShown] = useState<Match>()
    const [unmatching, setUnmatching] = useState<Match>()
    const query = useQuery({
        queryKey: ['matches', run.id, page, progress(run)], queryFn: () => listMatches(run.id, page, ['CONFIRMED']), placeholderData: keepPreviousData,
    })
    return (
        <Card sheet title="Matched">
            {!query.data ? query.error ? <div className="p-4"><ErrorNote error={query.error} retry={query.refetch} /></div> : <Loading />
                : query.data.content.length === 0 ? <Empty title="No matches." /> : (
                    <>
                        <Sides label="Matched">
                            {query.data.content.map((match) => (
                                <PairRow key={match.id} match={match} name={
                                    <button type="button" className="min-h-6 text-left font-semibold underline-offset-3 hover:underline" aria-haspopup="dialog" onClick={() => setShown(match)}>
                                        {match.members[0]?.counterparty ?? match.members[0]?.reference ?? 'Show'}
                                    </button>
                                } />
                            ))}
                        </Sides>
                        <Paging page={query.data.page} onPage={setPage} />
                    </>
                )}
            {shown && (
                <MatchDialog match={shown} onClose={() => setShown(undefined)}
                    onUnmatch={canPropose && shown.status === 'CONFIRMED' ? () => { setUnmatching(shown); setShown(undefined) } : undefined} />
            )}
            {unmatching && (
                <TextDialog title="Take this match apart" label="Why is it wrong?" confirm="Propose"
                    onConfirm={(reason) => proposeUnmatch(unmatching, reason)} onClose={() => setUnmatching(undefined)}>
                    <p className="text-muted-foreground">The match counts until a checker approves this.</p>
                </TextDialog>
            )}
        </Card>
    )
}

function MatchDialog({ match, onClose, onUnmatch }: { match: Match; onClose: () => void; onUnmatch?: () => void }) {
    const userName = useUserName()
    return (
        <Dialog wide title={`Match: ${RULE_NAMES[match.rule]}`} onClose={onClose}>
            <div className="space-y-4">
                <ul className="divide-y divide-border">
                    {match.members.map((member) => (
                        <li key={member.id} className="flex justify-between gap-4 py-2.5">
                            <div className="min-w-0">
                                <p className="font-semibold break-words">{member.counterparty ?? member.reference ?? 'No name'}</p>
                                <p className="text-sm break-words text-muted-foreground">{member.side === 'BANK' ? 'Bank' : 'Ledger'}, row {member.rowNumber} of {member.fileName}</p>
                                {member.description && <p className="text-sm break-words text-muted-foreground">{member.description}</p>}
                            </div>
                            <Amount value={member.amount} currency={member.currency} strong />
                        </li>
                    ))}
                </ul>
                <p className="flex justify-between gap-4"><span>Difference</span><span className="font-semibold">{formatCurrency(match.residual, match.currency)}</span></p>
                {match.reason && <p className="text-muted-foreground">{match.reason}</p>}
                {match.decidedBy && <p className="text-muted-foreground">Decided by {userName(match.decidedBy)}, {formatTime(match.decidedAt)}{match.decisionNote && `: ${match.decisionNote}`}</p>}
                {onUnmatch && <div className="flex justify-end"><Button onClick={onUnmatch}>Take apart</Button></div>}
            </div>
        </Dialog>
    )
}
