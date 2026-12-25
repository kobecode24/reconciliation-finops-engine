import { formatCurrency } from './currency'
import { BREAK_REASONS, type Break, type Match, type Side } from '@/api/types'

export const formatTime = (value: string | null) =>
    value ? new Date(value).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' }) : '—'

/** 2026-12-19 becomes "19 Dec 2026". A day has no time zone, so none may move it */
export const formatDay = (day: string) =>
    new Date(`${day}T00:00:00Z`).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' })

export const formatClock = (value: string) => new Date(value).toLocaleTimeString('en-GB')

/** Milliseconds as people say them: 0.3 s, 12 s, 4 min 5 s, 2 h 10 min, 3 days */
export function formatDuration(ms: number): string {
    const seconds = ms / 1000
    if (seconds < 0.1) return 'less than 0.1 s'
    if (seconds < 10) return `${seconds.toFixed(1)} s`
    if (seconds < 60) return `${Math.floor(seconds)} s`
    const minutes = Math.floor(seconds / 60)
    if (minutes < 60) return `${minutes} min${minutes < 10 && seconds % 60 >= 1 ? ` ${Math.floor(seconds % 60)} s` : ''}`
    const hours = Math.floor(minutes / 60)
    if (hours < 48) return `${hours} h${minutes % 60 ? ` ${minutes % 60} min` : ''}`
    return `${Math.floor(hours / 24)} days`
}

/** Most runs are called "account 2026-11-25 to 2026-12-24". Then the period can stand below the account. */
export function runTitle(name: string): { title: string; period?: string } {
    const [, title, from, to] = /^(.+) (\d{4}-\d\d-\d\d) to (\d{4}-\d\d-\d\d)$/.exec(name) ?? []
    return title ? { title, period: `${formatDay(from)} to ${formatDay(to)}` } : { title: name }
}

/** The same in one line */
export function runName(name: string): string {
    const { title, period } = runTitle(name)
    return period ? `${title}, ${period}` : title
}

export const RULE_NAMES: Record<Match['rule'], string> = {
    REFERENCE: 'Same reference', EXACT: 'Same amount', TOLERANCE: 'Within tolerance', AGGREGATE: 'One for several',
    FX: 'Other currency', AI: 'AI suggestion', MANUAL: 'By hand',
}

/** The next time the clock shows `at` (like 03:00, in UTC). */
export function nextReset(at: string, now: Date): Date {
    const [hours, minutes] = at.split(':').map(Number)
    const next = new Date(now)
    next.setUTCHours(hours, minutes, 0, 0)
    if (next <= now) next.setUTCDate(next.getUTCDate() + 1)
    return next
}

/** Why an item is open. One reason reads differently on the two sides. A reason that is newer than this page is shown as it is */
export function reasonOf({ reason, side }: Pick<Break, 'reason' | 'side'>): string {
    if (reason === 'SURPLUS') return side === 'BANK' ? 'Paid more often than booked' : 'Booked more often than paid'
    return BREAK_REASONS[reason] ?? reason
}

/**
 * What does not fit in a match: the amount and the days. The rules may accept both, but a person who decides has to
 * know. With several entries on a side the two days that are farthest apart count.
 */
export function mismatches(match: Pick<Match, 'residual' | 'currency' | 'members'>): string[] {
    const days = (side: Side) => match.members.filter((member) => member.side === side).map((member) => Date.parse(member.date) / 86_400_000)
    const [bank, ledger] = [days('BANK'), days('ERP')]
    const apart = bank.length && ledger.length ? Math.max(Math.max(...bank) - Math.min(...ledger), Math.max(...ledger) - Math.min(...bank)) : 0
    return [
        ...(/[1-9]/.test(match.residual) ? [`Difference ${formatCurrency(match.residual, match.currency)}`] : []),
        ...(apart > 0 ? [`${apart} ${apart === 1 ? 'day' : 'days'} apart`] : []),
    ]
}
