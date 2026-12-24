import { RESET_AT } from '@/lib/constants'
import { nextReset } from '@/lib/format'

/** Says on the public demo when all changes will be gone. Shows nothing elsewhere. */
export function ResetNote({ className }: { className?: string }) {
    if (!RESET_AT) return null
    const next = nextReset(RESET_AT, new Date())
    const text = next.toLocaleString('en-GB', { weekday: 'long', hour: '2-digit', minute: '2-digit', timeZoneName: 'short' })
    return <p className={className}>Public demo. The data is reset every night, the next time on <time dateTime={next.toISOString()}>{text}</time>.</p>
}
