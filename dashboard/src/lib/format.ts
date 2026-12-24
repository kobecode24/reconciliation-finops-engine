import type { Match } from '@/api/types'

export const formatTime = (value: string | null) =>
    value ? new Date(value).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' }) : '—'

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
