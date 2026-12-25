import { useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import { getRun, listBreaks, listMatches, proposeMatch, proposeUnmatch, signOff } from '@/api/finops'
import { BREAK_REASONS, type Break, type Match, type RunDetail } from '@/api/types'
import { Amount, DownloadButton, MatchMembers, TextDialog } from '@/components/finops/shared'
import { useAuth } from '@/hooks/useAuth'
import { Badge, Button, Card, DataTable, Dialog, ErrorNote, Loading, PageHeader, StatusBadge } from '@/components/ui'
import { CHECKERS, MAKERS } from '@/lib/constants'
import { formatCurrency } from '@/lib/currency'
import { useUserName } from '@/hooks/useLookups'
import { RULE_NAMES, formatTime } from '@/lib/format'

/** Part of the keys of the lists, so that they are loaded again together with the numbers above them. */
const progress = (run: RunDetail) => `${run.status} ${run.matched} ${run.pending} ${run.open}`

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
    if (query.error && !query.data) return <ErrorNote error={query.error} />
    if (!run) return <Loading />

    const canSign = CHECKERS.some((role) => roles.includes(role)) && run.status === 'COMPLETED' && run.pending === 0 && !run.signedOffAt
    return (
        <div className="space-y-6">
            <PageHeader title={run.name} subtitle={
                <span className="flex flex-wrap items-center gap-2">
                    <StatusBadge status={run.signedOffAt ? 'SIGNED_OFF' : run.status} />
                    Started {formatTime(run.createdAt)} by {userName(run.createdBy)}, rules version {run.ruleVersion}
                </span>
            }>
                <DownloadButton path={`/runs/${run.id}/report.pdf`}>PDF</DownloadButton>
                <DownloadButton path={`/runs/${run.id}/report.xlsx`}>Excel</DownloadButton>
                {canSign && <Button variant="primary" onClick={() => setSigning(true)}>Sign off</Button>}
            </PageHeader>

            {run.errorMessage && <ErrorNote error={run.errorMessage} />}
            {run.pending > 0 && (
                <Card>
                    <p className="text-sm">
                        {run.pending} {run.pending === 1 ? 'proposal waits' : 'proposals wait'} for a second person.{' '}
                        <Link to={`/review?run=${run.id}`} className="font-medium text-primary hover:underline">Review</Link>
                    </p>
                </Card>
            )}
            {run.signedOffAt && (
                <Card>
                    <p className="text-sm">Signed off by <strong>{userName(run.signedOffBy)}</strong> on {formatTime(run.signedOffAt)}. Nothing in this run can be changed any more.</p>
                    {run.signOffNote && <p className="mt-1 text-sm text-muted-foreground">{run.signOffNote}</p>}
                </Card>
            )}

            <div className="grid grid-cols-2 gap-4 lg:grid-cols-4">
                {([['Matched transactions', run.matched], ['Differences', run.discrepancies], ['Waiting for a decision', run.pending], ['Open items', run.open]] as const)
                    .map(([label, value]) => (
                        <Card key={label}>
                            <p className="text-xs font-medium text-muted-foreground">{label}</p>
                            <p className="mt-1 text-2xl font-bold tabular-nums">{value}</p>
                        </Card>
                    ))}
            </div>

            <OpenItems run={run} canPropose={!run.signedOffAt && MAKERS.some((role) => roles.includes(role))} />
            <Matches run={run} canPropose={!run.signedOffAt && MAKERS.some((role) => roles.includes(role))} />

            <Card title="Files">
                <ul className="space-y-1 text-sm">
                    {run.statements.map((file) => (
                        <li key={file.id} className="flex flex-wrap justify-between gap-2">
                            <Link to={`/batch/${file.id}`} className="text-primary hover:underline">{file.fileName}</Link>
                            <span className="text-muted-foreground">{file.side === 'BANK' ? 'Bank' : file.side === 'ERP' ? 'Ledger' : 'Both sides'}, {file.totalRecords} rows</span>
                        </li>
                    ))}
                </ul>
            </Card>

            {signing && (
                <TextDialog title="Sign off this reconciliation" label="Note (optional)" confirm="Sign off" required={false}
                    onConfirm={(note) => signOff(run.id, note)} onClose={() => setSigning(false)}>
                    <p className="text-sm text-muted-foreground">
                        {run.open > 0 ? `${run.open} items are still open. They stay in the queue and are offered to the next run. ` : ''}
                        The report is stored and the run cannot be changed afterwards.
                    </p>
                </TextDialog>
            )}
        </div>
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
        <Card title="Open items" actions={canPropose && items.length > 0 && (
            <Button variant="primary" disabled={!bothSides} title={bothSides ? undefined : 'Choose at least one bank and one ledger item'} onClick={() => setMatching(true)}>
                Match {items.length} selected
            </Button>
        )}>
            <DataTable query={query} onPage={setPage} empty="Nothing is open."
                selected={new Set(selected.keys())} onSelect={canPropose ? toggle : undefined} selectable={(item) => item.matchStatus === 'UNMATCHED'}
                columns={[
                    { header: 'Side', cell: (item) => (item.side === 'BANK' ? 'Bank' : 'Ledger') },
                    { header: 'Date', cell: (item) => item.date },
                    { header: 'Counterparty', cell: (item) => item.counterparty ?? '—' },
                    { header: 'Reference', cell: (item) => item.reference ?? '—' },
                    { header: 'Reason', cell: (item) => (item.matchStatus === 'PROPOSED' ? <Badge tone="info">Match proposed</Badge> : BREAK_REASONS[item.reason]) },
                    { header: 'Amount', cell: (item) => <Amount value={item.amount} currency={item.currency} />, right: true },
                ]} />
            {matching && (
                <TextDialog title="Match by hand" label="Why do these belong together?" confirm="Propose match"
                    onConfirm={(reason) => proposeMatch(run.id, items.map((item) => item.transactionId), reason).then(() => setSelected(new Map()))}
                    onClose={() => setMatching(false)}>
                    <ul className="space-y-1 text-sm">
                        {items.map((item) => (
                            <li key={item.id} className="flex justify-between gap-3">
                                <span>{item.side === 'BANK' ? 'Bank' : 'Ledger'}: {item.counterparty ?? item.reference ?? item.date}</span>
                                <Amount value={item.amount} currency={item.currency} />
                            </li>
                        ))}
                    </ul>
                    <p className="text-sm text-muted-foreground">A checker who did not upload these files has to approve it.</p>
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
        queryKey: ['matches', run.id, page, progress(run)], queryFn: () => listMatches(run.id, page), placeholderData: keepPreviousData,
    })
    return (
        <Card title="Matches">
            <DataTable query={query} onPage={setPage} empty="No matches." columns={[
                { header: 'Counterparty', cell: (match) => (
                    <button type="button" className="text-left text-primary hover:underline" onClick={() => setShown(match)}>
                        {match.members.find((member) => member.counterparty)?.counterparty ?? match.members[0]?.reference ?? 'Show'}
                    </button>
                ) },
                { header: 'Found by', cell: (match) => RULE_NAMES[match.rule] },
                { header: 'Transactions', cell: (match) => match.members.length, right: true },
                { header: 'Difference', cell: (match) => formatCurrency(match.residual, match.currency), right: true },
                { header: 'Status', cell: (match) => <StatusBadge status={match.status} /> },
            ]} />
            {shown && (
                <Dialog wide title={`Match: ${RULE_NAMES[shown.rule]}`} onClose={() => setShown(undefined)}>
                    <MatchMembers match={shown} />
                    {shown.reason && <p className="mt-4 text-sm text-muted-foreground">{shown.reason}</p>}
                    {canPropose && shown.status === 'CONFIRMED' && (
                        <div className="mt-4 flex justify-end">
                            <Button onClick={() => { setUnmatching(shown); setShown(undefined) }}>Take apart</Button>
                        </div>
                    )}
                </Dialog>
            )}
            {unmatching && (
                <TextDialog title="Take this match apart" label="Why is it wrong?" confirm="Propose"
                    onConfirm={(reason) => proposeUnmatch(unmatching, reason)} onClose={() => setUnmatching(undefined)}>
                    <p className="text-sm text-muted-foreground">The match counts until a checker approves this.</p>
                </TextDialog>
            )}
        </Card>
    )
}
