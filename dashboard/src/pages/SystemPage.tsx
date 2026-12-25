import { useQuery } from '@tanstack/react-query'
import { ExternalLink } from 'lucide-react'
import { getPlatform, getSystem } from '@/api/finops'
import type { FigureKey, Health, Measured, PathStep, PlatformView, ServiceName, StepName, SystemView } from '@/api/types'
import { Card, Empty, ErrorNote, Loading, PageHeader } from '@/components/ui'
import { useAuth } from '@/hooks/useAuth'
import { ROLES } from '@/lib/constants'
import { formatClock, formatTime } from '@/lib/format'
import { buttonClass, linkClass } from '@/lib/styles'
import { cn } from '@/lib/utils'

const STEPS: Record<StepName, { name: string; what: string; waiting?: string; total?: string }> = {
    UPLOAD: { name: 'Upload', what: 'The browser sends a file' }, STORAGE: { name: 'Storage', what: 'The file is kept', total: 'files kept' },
    KAFKA: { name: 'Kafka', what: 'The news is passed on', waiting: 'messages waiting' }, IMPORT: { name: 'Worker', what: 'The rows are read' },
    MATCHING: { name: 'Matching', what: 'The rules find pairs' }, AI: { name: 'AI', what: 'The model proposes the rest' },
    REVIEW: { name: 'Review', what: 'A second person decides', waiting: 'waiting for a person' }, AUDIT: { name: 'Audit log', what: 'Everything is recorded', waiting: 'entries waiting' },
}

const SERVICES: Record<ServiceName, string> = {
    GATEWAY: 'Entry (gateway)', API: 'Answers for the pages', WORKER: 'Worker', AUDIT: 'Audit log', NOTIFICATIONS: 'Notifications', DATABASE: 'Database',
    KAFKA: 'Messages (Kafka)', TEMPORAL: 'Workflows (Temporal)', STORAGE: 'File storage', MODEL: 'AI model',
}

const FIGURES: Record<FigureKey, { name: string; unit?: string; digits?: number }> = {
    ROWS_PER_SECOND: { name: 'Rows imported per second' }, WORKERS: { name: 'Workers' }, STEPS_WAITING: { name: 'Steps waiting for a worker' },
    STEPS_RUNNING: { name: 'Steps running' }, KAFKA_DELAY: { name: 'Kafka delay', unit: 'messages' }, EVENTS_WAITING: { name: 'Events not sent yet' },
    REVIEWS_WAITING: { name: 'Proposals waiting for a person' }, DATABASE_COPIES: { name: 'Copies of the database' }, SECONDS_PER_ANSWER: { name: 'Time per AI answer', unit: 's', digits: 1 },
    ERRORS_PER_MINUTE: { name: 'Failed requests per minute', digits: 1 }, FAILED_WORK: { name: 'Failed work, last hour' }, DEAD_LETTERS: { name: 'Messages set aside, last hour' },
}

/** An operator belongs to no organization and sees totals. Everybody else sees the own organization */
export function SystemPage() {
    const { roles } = useAuth()
    return roles.includes(ROLES.OPERATOR) ? <Platform /> : <OwnSystem />
}

function show(measured: Measured, digits = 0): string {
    const value = measured.value!
    if (value > 0 && value < 1 / 10 ** Math.max(digits, 1)) return 'under 0.1'
    return value.toLocaleString('en', { maximumFractionDigits: value < 10 ? Math.max(digits, 1) : digits })
}

const isMissing = (measured: Measured) => measured.value === null

/** Who measures has not answered yet, which is not the same as nobody measuring */
const isSilent = (measured: { state: Measured['state'] } | null) => measured?.state === 'NO_ANSWER'

/** Asks again soon while something has no answer yet */
const often = (silent: boolean) => (silent ? 2_000 : 5_000)

const silentSystem = ({ path, services }: SystemView) => services.some(({ health }) => health === 'NO_ANSWER')
    || path.some((step) => [step.waiting, step.running, step.lastDay, step.failed, step.total].some(isSilent))
const silentPlatform = ({ figures, services, alerts }: PlatformView) => isSilent(alerts) || figures.some(({ value }) => isSilent(value))
    || services.some(({ health, copiesState }) => health === 'NO_ANSWER' || copiesState === 'NO_ANSWER')

/** The newest time of all numbers, for the head of the page. Numbers that are older say so themselves */
function newest(silent: boolean, times: (string | null | undefined)[]) {
    const known = times.filter((time): time is string => !!time).sort()
    return `${known.length ? `Measured at ${formatClock(known[known.length - 1])}. ` : ''}${silent ? 'Not everything has answered yet. ' : ''}It is asked again every ${often(silent) / 1_000} seconds.`
}

function Old({ measured }: { measured: Measured }) {
    return measured.state === 'OLD' && measured.measuredAt ? <span className="block text-sm font-semibold text-todo">old, from {formatClock(measured.measuredAt)}</span> : null
}

function OwnSystem() {
    const query = useQuery({ queryKey: ['system'], queryFn: getSystem, refetchInterval: ({ state }) => often(!!state.data && silentSystem(state.data)) })
    const data = query.data
    return (
        <div className="space-y-7">
            <PageHeader title="System" subtitle={
                <>What happens in the background with the files of your organization. {data && newest(silentSystem(data), [...data.path.flatMap((step) => [step.waiting, step.running, step.lastDay, step.total].map((number) => number?.measuredAt)), ...data.services.map((service) => service.measuredAt)])}</>
            } />
            <ErrorNote error={query.error} retry={query.refetch} />
            {data ? (
                <>
                    <Path steps={data.path} />
                    <Card title="Services" sheet>
                        <ul className="grid sm:grid-cols-2 xl:grid-cols-3">
                            {data.services.map((service) => (
                                <li key={service.name} className="flex items-center justify-between gap-4 border-b border-border px-4 py-2.5 md:px-5">
                                    <span>{SERVICES[service.name]}</span><State health={service.health} />
                                </li>
                            ))}
                        </ul>
                    </Card>
                </>
            ) : !query.error && <Card sheet><Loading /></Card>}
        </div>
    )
}

/** The line that connects the two sides of a match, here for the way of a file */
function Path({ steps }: { steps: PathStep[] }) {
    return (
        <Card title="The way of a file">
            <ol className="path">
                {steps.map((step) => {
                    const { name, what, waiting = 'waiting', total } = STEPS[step.step]
                    const busy = (step.running?.value ?? 0) > 0
                    const person = step.step === 'REVIEW' && (step.waiting?.value ?? 0) > 0
                    const numbers = [step.waiting, step.running, step.lastDay, step.total]
                    const silent = numbers.some(isSilent)
                    const missing = [step.waiting, step.running].some((number) => number?.state === 'NOT_MEASURED')
                    return (
                        <li key={step.step}>
                            <span aria-hidden className={cn('path-dot', busy && 'path-busy', person && 'path-person')} />
                            <h3 className="font-semibold">{name}</h3>
                            <p className="text-sm text-muted-foreground">{what}</p>
                            <div className="mt-1.5">
                                <Count number={step.waiting} label={waiting} strong /><Count number={step.running} label="running" strong />
                                <Count number={step.lastDay} label="in 24 hours" /><Count number={step.total} label={total ?? 'in total'} />
                                {(step.failed?.value ?? 0) > 0 && <p className="font-semibold text-bad">{show(step.failed!)} failed in 24 hours</p>}
                                {silent && <p className="text-sm text-muted-foreground">Not known yet</p>}
                                {missing && <p className="text-sm text-muted-foreground">{step.step === 'UPLOAD' ? 'Running uploads are not measured here' : 'Not measured here'}</p>}
                            </div>
                        </li>
                    )
                })}
            </ol>
        </Card>
    )
}

function Count({ number, label, strong }: { number: Measured | null; label: string; strong?: boolean }) {
    if (!number || isMissing(number)) return null
    return (
        <p className={strong ? undefined : 'text-sm text-muted-foreground'}>
            {strong ? <strong className="text-lg leading-snug font-semibold">{show(number)}</strong> : show(number)} <span className="text-muted-foreground">{label}</span>
            <Old measured={number} />
        </p>
    )
}

/** The form of the sign differs too, not only its colour */
function State({ health, copies }: { health: Health; copies?: { all: number; down: number } }) {
    if (health === 'NOT_MEASURED') return <span className="flex items-center gap-2 text-right text-muted-foreground"><span aria-hidden className="h-2.5 w-2.5 shrink-0 rounded-full border-2 border-current" /> Not measured here</span>
    if (health === 'NO_ANSWER') return <span className="flex items-center gap-2 text-right text-muted-foreground"><span aria-hidden className="h-2.5 w-2.5 shrink-0 rounded-full border-2 border-current" /> Not known yet</span>
    if (health === 'UNHEALTHY') return <span className="flex items-center gap-2 font-semibold text-bad"><span aria-hidden className="h-2.5 w-2.5 shrink-0 bg-current" /> Does not answer</span>
    if (copies?.down) return <span className="flex items-center gap-2 font-semibold text-todo"><span aria-hidden className="h-2.5 w-2.5 shrink-0 rotate-45 bg-current" /> {copies.down} of {copies.all} down</span>
    return <span className="flex items-center gap-2"><span aria-hidden className="h-2.5 w-2.5 shrink-0 rounded-full bg-join" /> Healthy</span>
}

function Platform() {
    const query = useQuery({ queryKey: ['platform'], queryFn: getPlatform, refetchInterval: ({ state }) => often(!!state.data && silentPlatform(state.data)) })
    const data = query.data
    return (
        <div className="space-y-7">
            <PageHeader title="System" subtitle={
                <>All organizations together, only counts. {data && newest(silentPlatform(data), [...data.figures.map((figure) => figure.value.measuredAt), ...data.services.map((service) => service.measuredAt), data.alerts.measuredAt])}</>
            }>
                {data?.links.grafana && <Outside href={data.links.grafana}>Grafana</Outside>}
                {data?.links.temporal && <Outside href={data.links.temporal}>Temporal</Outside>}
            </PageHeader>
            <ErrorNote error={query.error} retry={query.refetch} />
            {data ? (
                <>
                    <Alerts alerts={data.alerts} />
                    <div className="grid items-start gap-7 xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
                        <ServiceTable services={data.services} />
                        <Card title="Now" sheet>
                            <dl className="divide-y divide-border">
                                {data.figures.map(({ key, value }) => (
                                    <div key={key} className="flex items-baseline justify-between gap-4 px-4 py-2 md:px-5">
                                        <dt>{FIGURES[key].name}</dt>
                                        <dd className="text-right">
                                            {isMissing(value) ? <span className="text-muted-foreground">{isSilent(value) ? 'not known yet' : key === 'SECONDS_PER_ANSWER' ? 'no answer measured in 15 minutes' : 'not measured here'}</span>
                                                : <><strong className="font-semibold">{show(value, FIGURES[key].digits)}</strong> <span className="text-muted-foreground">{FIGURES[key].unit}</span></>}
                                            <Old measured={value} />
                                        </dd>
                                    </div>
                                ))}
                            </dl>
                        </Card>
                    </div>
                </>
            ) : !query.error && <Card sheet><Loading /></Card>}
        </div>
    )
}

function Outside({ href, children }: { href: string; children: string }) {
    return <a href={href} target="_blank" rel="noreferrer" className={buttonClass()}>{children}<ExternalLink className="h-4 w-4" aria-hidden /><span className="sr-only">(opens in a new tab)</span></a>
}

function Alerts({ alerts }: { alerts: PlatformView['alerts'] }) {
    const firing = alerts.list.filter((alert) => alert.state === 'firing')
    const soon = alerts.list.filter((alert) => alert.state !== 'firing')
    return (
        <Card title="Alerts" sheet note={alerts.state === 'OLD' && alerts.measuredAt && `old, from ${formatClock(alerts.measuredAt)}`}>
            {alerts.state === 'NO_ANSWER' ? <Empty title="Prometheus has not answered yet">So nobody knows if there is an alert. This page asks again every 2 seconds.</Empty>
                : alerts.state === 'NOT_MEASURED' ? <Empty title="Nobody watches here">Without Prometheus there are no alerts. That does not mean that everything is fine.</Empty>
                : alerts.list.length === 0 ? <p className="px-4 py-3.5 md:px-5">No active alert.</p> : (
                    <ul className="divide-y divide-border">
                        {[...firing, ...soon].map((alert) => (
                            <li key={`${alert.name}${alert.summary}${alert.since}`} className={cn('flex flex-wrap items-baseline justify-between gap-x-6 gap-y-1 px-4 py-3 md:px-5', alert.state === 'firing' && alert.severity !== 'info' && 'bg-bad-soft')}>
                                <div className="min-w-0 flex-1 basis-72">
                                    <p className="break-words"><strong className={cn('font-semibold', alert.state === 'firing' && alert.severity !== 'info' && 'text-bad')}>{alert.name}</strong> {alert.summary}</p>
                                    <p className="text-sm text-muted-foreground">{alert.state === 'firing' ? 'Since' : 'Not sure yet, since'} {formatTime(alert.since)}, {alert.severity}</p>
                                </div>
                                {alert.runbook && <a href={alert.runbook} target="_blank" rel="noreferrer" className={linkClass}>What to do<span className="sr-only"> about {alert.name} (opens in a new tab)</span></a>}
                            </li>
                        ))}
                    </ul>
                )}
        </Card>
    )
}

function ServiceTable({ services }: { services: PlatformView['services'] }) {
    const list = (values: (string | null)[]) => [...new Set(values.filter((value): value is string => !!value))]
    return (
        <Card title="Services" sheet>
            <table role="table" aria-label="Services" className="rows w-full">
                <thead role="rowgroup">
                    <tr role="row" className="border-b border-border text-left text-[13px] text-muted-foreground">
                        {['Service', 'State', 'Copies', 'Machine', 'Version'].map((name) => <th key={name} role="columnheader" scope="col" className="px-2.5 py-2 font-medium first:pl-5 last:pr-5">{name}</th>)}
                    </tr>
                </thead>
                <tbody role="rowgroup">
                    {services.map(({ name, health, copies, copiesState }) => {
                        const machines = list(copies.map((copy) => copy.machine))
                        const versions = list(copies.map((copy) => copy.version))
                        const none = (done: string) => <span className="text-muted-foreground">{copiesState === 'NO_ANSWER' ? 'Not known yet' : `Not ${done} here`}</span>
                        const cell = 'px-2.5 py-2 align-top [overflow-wrap:anywhere] first:pl-5 last:pr-5'
                        return (
                            <tr key={name} role="row" className="border-b border-border last:border-0">
                                <td role="cell" className={cn(cell, 'lead')}>{SERVICES[name]}</td>
                                <td role="cell" className={cn(cell, 'amount')}><State health={health} copies={{ all: copies.length, down: copies.filter((copy) => copy.health === 'UNHEALTHY').length }} /></td>
                                {copies.length === 0 ? <td role="cell" colSpan={3} data-label="Copies" className={cell}>{none('counted')}</td> : <>
                                    <td role="cell" data-label="Copies" className={cell}>{copies.length}</td>
                                    <td role="cell" data-label="Machine" className={cell}>{machines.length ? machines.join(', ') : none('measured')}</td>
                                    <td role="cell" data-label="Version" className={cell}>{versions.length ? versions.join(', ') : none('measured')}</td>
                                </>}
                            </tr>
                        )
                    })}
                </tbody>
            </table>
        </Card>
    )
}
