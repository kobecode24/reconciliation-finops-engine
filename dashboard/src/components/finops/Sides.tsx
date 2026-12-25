import { Fragment, useState, type ReactNode } from 'react'
import { type Break, type Match, type Side } from '@/api/types'
import { formatDay, mismatches, reasonOf, RULE_NAMES } from '@/lib/format'
import { Button } from '@/components/ui'
import { Amount } from './shared'

/** What an entry of the bank or of the ledger needs to be shown */
type Entry = Pick<Break, 'id' | 'counterparty' | 'reference' | 'amount' | 'currency' | 'date'>

const FEW = 6

/** done: a line. todo: a dashed line that waits for a person. open: only one side has a point */
type Kind = 'done' | 'todo' | 'open'

/** Bank on the left, ledger on the right, and between them how they belong together. On a phone they stand below each other. */
export function Sides({ label, choose, children }: { label: string; choose?: boolean; children: ReactNode }) {
    return (
        // The roles are repeated, because browsers forget them when CSS turns a table into blocks
        <table role="table" aria-label={label} className="sides">
            <thead role="rowgroup">
                <tr role="row">
                    {choose && <th role="columnheader" scope="col" className="choose"><span className="sr-only">Select</span></th>}
                    <th role="columnheader" scope="col">Bank</th>
                    <th role="columnheader" scope="col" className="between"><span className="sr-only">Why</span></th>
                    <th role="columnheader" scope="col">Ledger</th>
                </tr>
            </thead>
            {children}
        </table>
    )
}

function Entries({ entries, first, last, name }: { entries: Entry[]; first: boolean; last: boolean; name?: ReactNode }) {
    return (
        <div className="grid h-full auto-rows-fr">
            {entries.map((entry, index) => (
                <div key={entry.id} className="entry" data-first={first && index === 0 || undefined} data-last={last && index === entries.length - 1 || undefined}>
                    <span className="[overflow-wrap:anywhere] font-semibold">{(index === 0 && name) || entry.counterparty || entry.reference || 'No name'}</span>
                    <Amount value={entry.amount} currency={entry.currency} strong />
                    <span className="text-sm [overflow-wrap:anywhere] text-muted-foreground">{entry.reference ?? 'No reference'}</span>
                    <span className="text-right text-sm whitespace-nowrap text-muted-foreground">{formatDay(entry.date)}</span>
                </div>
            ))}
        </div>
    )
}

/** The points are where the names are: the entries of one side are all equally high */
function Joint({ bank, ledger, children }: { bank: number; ledger: number; children: ReactNode }) {
    const height = (index: number, count: number) => `${(index / count) * 100}%`
    const points = (count: number) => Array.from({ length: count }, (_, index) => height(index, count))
    const spread = Math.max(bank, ledger) > 1
    return (
        <div className="joint">
            <svg aria-hidden>
                {bank === 0 ? <line x1="75%" x2="100%" y1="0" y2="0" /> : ledger === 0 ? <line x1="0" x2="25%" y1="0" y2="0" />
                    : points(bank).map((left) => points(ledger).map((right) => <line key={left + right} x1="0" x2="100%" y1={left} y2={right} />))}
            </svg>
            {points(bank).map((top) => <i key={top} style={{ left: 0, top: `calc(${top} + var(--line-top))` }} />)}
            {points(ledger).map((top) => <i key={top} style={{ left: '100%', top: `calc(${top} + var(--line-top))` }} />)}
            <div className={spread ? `text-[13px] leading-tight md:absolute md:bottom-2.5 md:max-w-[62%] ${ledger >= bank ? 'md:left-0' : 'md:right-0 md:text-right'}`
                : 'text-[13px] leading-tight md:pt-[1.9rem] md:pb-2 md:text-center'}>{children}</div>
        </div>
    )
}

function Row({ kind, bank, ledger, reason, choose, name, below, missing = 'No partner found' }: {
    kind: Kind; bank: Entry[]; ledger: Entry[]; reason: ReactNode; choose?: ReactNode; name?: ReactNode; below?: ReactNode; missing?: string
}) {
    // All payments of one day can belong together. More than a few would hide the row, so the others open with a button
    const [all, setAll] = useState(false)
    const hidden = all ? 0 : Math.max(0, bank.length - FEW) + Math.max(0, ledger.length - FEW)
    const some = (entries: Entry[]) => (all ? entries : entries.slice(0, FEW))
    const nothing = <p className="nothing py-2.5 text-muted-foreground">{missing}</p>
    return (
        <tbody role="rowgroup" data-kind={kind}>
            <tr role="row">
                {choose !== undefined && <td role="cell" className="choose">{choose}</td>}
                <td role="cell" className="side">
                    {bank.length ? <Entries entries={some(bank)} first last={ledger.length === 0} name={name} /> : nothing}
                </td>
                <td role="cell" className="between"><Joint bank={some(bank).length} ledger={some(ledger).length}>{reason}</Joint></td>
                <td role="cell" className="side">
                    {ledger.length ? <Entries entries={some(ledger)} first={bank.length === 0} last name={bank.length ? undefined : name} /> : nothing}
                </td>
            </tr>
            {hidden > 0 && (
                <tr role="row"><td role="cell" colSpan={choose === undefined ? 3 : 4} className="full text-right">
                    <Button variant="quiet" onClick={() => setAll(true)}>Show {hidden} more</Button>
                </td></tr>
            )}
            {below && <tr role="row"><td role="cell" colSpan={choose === undefined ? 3 : 4} className="full">{below}</td></tr>}
        </tbody>
    )
}

const of = (match: Match, side: Side) => match.members.filter((member) => member.side === side)

/** The entries that belong together, or could */
export function PairRow({ match, name, below }: { match: Match; name?: ReactNode; below?: ReactNode }) {
    const todo = match.status === 'PROPOSED' || match.status === 'UNMATCH_PROPOSED'
    return (
        <Row kind={todo ? 'todo' : 'done'} bank={of(match, 'BANK')} ledger={of(match, 'ERP')} name={name} below={below} reason={
            <span className={todo ? 'font-semibold text-todo' : 'text-muted-foreground'}>
                {match.status === 'UNMATCH_PROPOSED' ? 'Take apart?' : match.rule === 'AI' ? `AI, ${match.confidence}% sure` : RULE_NAMES[match.rule]}
                {/* Where it is decided, the same stands next to the buttons. In a finished match some days are normal */}
                {!below && mismatches(match).filter((fact) => todo || fact.startsWith('Difference')).map((fact) => <span key={fact} className="block font-normal">{fact}</span>)}
            </span>
        } />
    )
}

/** An entry without a partner */
export function OpenRow({ item, choose }: { item: Break; choose?: ReactNode }) {
    const proposed = item.matchStatus === 'PROPOSED'
    return (
        <Row kind="open" bank={item.side === 'BANK' ? [item] : []} ledger={item.side === 'ERP' ? [item] : []} choose={choose} missing={proposed ? 'Waits for a decision' : undefined} reason={
            <Fragment>
                <span className="text-muted-foreground md:hidden">{item.side === 'BANK' ? 'Only on the bank side. ' : 'Only in the ledger. '}</span>
                <span className={proposed ? 'font-semibold text-todo' : 'text-muted-foreground'}>{proposed ? 'Match proposed' : reasonOf(item)}</span>
            </Fragment>
        } />
    )
}
