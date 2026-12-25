import { useQuery } from '@tanstack/react-query'
import { getTimeline } from '@/api/finops'
import type { Measured, RunDetail, TimelineStep } from '@/api/types'
import { Card, Empty, ErrorNote, Loading } from '@/components/ui'
import { formatClock, formatDuration, formatTime } from '@/lib/format'
import { cn } from '@/lib/utils'

const NAMES: Record<TimelineStep['kind'], string> = {
    IMPORT: 'Import', MATCHING: 'Matching with the rules', AI: 'Questions to the AI', REVIEW: 'Decision of a second person', COMPLETION: 'Completed', SIGN_OFF: 'Signed off',
}

const number = (measured: Measured) => (measured.value === null ? undefined : measured.value)

/** What the system did for this run, from the first file to the signature */
export function Timeline({ run }: { run: RunDetail }) {
    const working = run.status === 'MATCHING'
    const query = useQuery({ queryKey: ['timeline', run.id], queryFn: () => getTimeline(run.id), 
        // Without a time there was no answer yet, for example from a service that has just started
        refetchInterval: ({ state }) => (working || state.data?.measuredAt === null ? 3_000 : 30_000) })
    const line = query.data
    return (
        <Card title="Timeline" note={line?.measuredAt && line.state !== 'NOT_MEASURED' && `as of ${formatClock(line.measuredAt)}${line.state === 'OLD' ? ', it may have changed since' : ''}`}>
            {!line ? query.error ? <ErrorNote error={query.error} retry={query.refetch} /> : <Loading rows={3} /> : (
                <>
                    {line.state === 'NOT_MEASURED' && (line.measuredAt === null
                        ? <Empty title="No answer yet">The system that runs the steps has not answered. This page asks again every few seconds.</Empty>
                        : <Empty title="The steps are not known">The system that runs them does not answer, or it has forgotten this reconciliation. It keeps the steps for 30 days after the end.</Empty>)}
                    <ol>
                        {line.steps.map((step, index) => (
                            <Step key={`${step.kind}${step.waitingSince}${step.fileId}`} step={step} last={index === line.steps.length - 1}
                                file={run.statements.find((file) => file.id === step.fileId)?.fileName}>
                                {step.kind === 'AI' && step.progress === 'DONE' && <AiResult ai={line.ai} />}
                            </Step>
                        ))}
                    </ol>
                    {line.filesLeftOut > 0 && line.state !== 'NOT_MEASURED' && (
                        <p className="mt-3 text-muted-foreground">{line.filesLeftOut === 1 ? 'The import of 1 older file is' : `The imports of ${line.filesLeftOut} older files are`} not in this list.</p>
                    )}
                </>
            )}
        </Card>
    )
}

function AiResult({ ai }: { ai: { questions: Measured; suggestions: Measured; accepted: Measured } }) {
    const questions = number(ai.questions)
    const suggestions = number(ai.suggestions)
    return (
        <>
            {questions === undefined ? 'How many questions were asked is not measured, because other reconciliations may have asked at the same time.'
                : questions === 0 ? 'No new question was asked.' : `${questions} ${questions === 1 ? 'question' : 'questions'} answered by the model.`}
            {suggestions !== undefined && ` ${suggestions === 0 ? 'No match' : suggestions === 1 ? '1 match' : `${suggestions} matches`} suggested, ${number(ai.accepted) ?? 0} accepted so far.`}
        </>
    )
}

function duration(step: TimelineStep): string | undefined {
    if (step.kind === 'SIGN_OFF' || step.kind === 'COMPLETION' || !step.startedAt) return undefined
    const end = step.finishedAt ? new Date(step.finishedAt) : new Date()
    return formatDuration(Math.max(0, end.getTime() - new Date(step.startedAt).getTime()))
}

function Step({ step, file, last, children }: { step: TimelineStep; file?: string; last: boolean; children?: React.ReactNode }) {
    const waited = step.startedAt && step.attempts !== null ? new Date(step.startedAt).getTime() - new Date(step.waitingSince).getTime() : 0
    const took = duration(step)
    const open = step.progress === 'WAITING' || step.progress === 'RUNNING'
    return (
        <li className="relative pb-4 pl-7 last:pb-0">
            {!last && <span aria-hidden className="absolute top-3 bottom-[-0.75rem] left-[6px] w-0.5 bg-join" />}
            <span aria-hidden className={cn('absolute top-[0.3rem] left-0 h-3.5 w-3.5 rounded-full border-[3px] bg-card',
                step.progress === 'FAILED' ? 'border-bad bg-bad' : open ? 'border-todo' : 'border-join bg-join')} />
            <div className="flex flex-wrap items-baseline justify-between gap-x-4">
                <p className="min-w-0"><span className="font-semibold">{NAMES[step.kind]}</span>{file && <span className="break-all"> {file}</span>}</p>
                <p className="text-sm text-muted-foreground"><time dateTime={step.waitingSince}>{formatTime(step.waitingSince)}</time></p>
            </div>
            <p className={cn('text-muted-foreground', step.progress === 'FAILED' && 'text-bad')}>
                {step.progress === 'FAILED' && 'Failed. '}
                {step.progress === 'WAITING' && (step.kind === 'REVIEW' ? `Waiting for ${took}. ` : 'Waiting for a free worker. ')}
                {step.progress === 'RUNNING' && `Running for ${took}. `}
                {step.progress === 'DONE' && took && `Took ${took}. `}
                {waited > 1_000 && `Waited ${formatDuration(waited)} for a free worker. `}
                {step.attempts !== null && step.attempts > 1 && `Tried ${step.attempts} times. `}
                {children}
            </p>
        </li>
    )
}
