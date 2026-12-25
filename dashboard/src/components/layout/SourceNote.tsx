import { SOURCE_NOTE, SOURCE_URL } from '@/lib/constants'

/** Names the source of the data, if this installation shows data whose licence wants it. Shows nothing elsewhere. */
export function SourceNote({ className }: { className?: string }) {
    if (!SOURCE_NOTE) return null
    return <p className={className}>{SOURCE_URL ? <a href={SOURCE_URL} target="_blank" rel="noreferrer" className="underline">{SOURCE_NOTE}</a> : SOURCE_NOTE}</p>
}
