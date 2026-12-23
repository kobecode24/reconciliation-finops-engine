import type { Match } from '@/api/types'

export const formatTime = (value: string | null) =>
    value ? new Date(value).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' }) : '—'

export const RULE_NAMES: Record<Match['rule'], string> = {
    REFERENCE: 'Same reference', EXACT: 'Same amount', TOLERANCE: 'Within tolerance', AGGREGATE: 'One for several',
    FX: 'Other currency', AI: 'AI suggestion', MANUAL: 'By hand',
}
