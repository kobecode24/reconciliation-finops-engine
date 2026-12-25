import { Link } from 'react-router-dom'
import type { Run } from '@/api/types'
import { StatusBadge } from '@/components/ui'
import { formatTime, runTitle } from '@/lib/format'
import { linkClass } from '@/lib/styles'

/** How far a run is, as one bar. The numbers stand below it, so the bar is only for the eye */
function Bar({ run }: { run: Run }) {
    const parts = [[run.matched, 'bg-join'], [run.pending, 'bg-todo'], [run.open, 'bg-muted-foreground/45']] as const
    if (parts.every(([count]) => count === 0)) return null
    return (
        <div aria-hidden className="mt-2 mb-1 flex h-2 gap-0.5">
            {parts.map(([count, color]) => count > 0 && <span key={color} className={`${color} min-w-1 rounded-sm`} style={{ flex: count }} />)}
        </div>
    )
}

export function RunItem({ run, by }: { run: Run; by?: string }) {
    const { title, period } = runTitle(run.name)
    const count = (value: number) => value.toLocaleString('en')
    return (
        <li className="px-4 py-3.5 md:px-5">
            <div className="flex items-start justify-between gap-4">
                <Link to={`/runs/${run.id}`} className={`${linkClass} min-w-0 break-words`}>{title}{period && <span className="block font-normal text-foreground">{period}</span>}</Link>
                <StatusBadge status={run.signedOffAt ? 'SIGNED_OFF' : run.status} />
            </div>
            <Bar run={run} />
            <p className="flex flex-wrap justify-between gap-x-4 text-sm text-muted-foreground">
                <span>{count(run.matched)} matched{run.discrepancies > 0 && `, ${count(run.discrepancies)} with a difference`}, {count(run.pending)} to decide, {count(run.open)} open</span>
                <span>{formatTime(run.createdAt)}{by && `, ${by}`}</span>
            </p>
        </li>
    )
}
