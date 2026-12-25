import { beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, within } from '@testing-library/react'
import { axe } from 'vitest-axe'
import type { AxeResults } from 'axe-core'
import type { Measured, PlatformView, SystemView, Timeline as TimelineData } from '@/api/types'
import { Timeline } from '@/components/finops/Timeline'
import { answer, renderPage } from '@/test/render'
import { run, timeline } from '@/test/data'
import { SystemPage } from '../SystemPage'

let roles: string[]
vi.mock('@/hooks/useAuth', () => ({ useAuth: () => ({ roles }) }))

const now = '2026-04-01T08:00:00Z'
const measured = (value: number): Measured => ({ value, measuredAt: now, state: 'MEASURED' })
const missing: Measured = { value: null, measuredAt: null, state: 'NOT_MEASURED' }
const nothing = { waiting: null, running: null, lastDay: null, failed: null, total: null }

const own: SystemView = {
    path: [
        { ...nothing, step: 'STORAGE', total: measured(1902) }, { ...nothing, step: 'IMPORT', waiting: measured(6), running: measured(4), failed: measured(2) },
        { ...nothing, step: 'AI', waiting: missing, running: missing }, { ...nothing, step: 'REVIEW', waiting: { value: 41, measuredAt: now, state: 'OLD' } },
    ],
    services: [{ name: 'DATABASE', health: 'HEALTHY', measuredAt: now }, { name: 'KAFKA', health: 'UNHEALTHY', measuredAt: now }, { name: 'MODEL', health: 'NOT_MEASURED', measuredAt: null }],
}
const platform: PlatformView = {
    figures: [{ key: 'KAFKA_DELAY', value: measured(0) }, { key: 'DATABASE_COPIES', value: missing }, { key: 'ERRORS_PER_MINUTE', value: measured(0.02) }],
    services: [{ name: 'GATEWAY', health: 'HEALTHY', measuredAt: now, copies: [
        { name: 'gw-1', health: 'HEALTHY', machine: 'machine-a', version: 'abc' }, { name: 'gw-2', health: 'UNHEALTHY', machine: 'machine-b', version: 'abc' }], copiesState: 'MEASURED' },
        { name: 'MODEL', health: 'NOT_MEASURED', measuredAt: null, copies: [], copiesState: 'MEASURED' }],
    alerts: { measuredAt: now, state: 'MEASURED', list: [
        { name: 'Later', severity: 'warning', summary: 'maybe', state: 'pending', since: now, runbook: null },
        { name: 'ServiceDown', severity: 'critical', summary: 'gateway does not answer', state: 'firing', since: now, runbook: 'https://example.com/runbook' }] },
    links: { grafana: 'https://grafana.example.com', temporal: null },
}
const violations = async (container: HTMLElement) => ((await axe(container)) as AxeResults).violations.map((violation) => violation.id)

beforeEach(() => { roles = ['finops-maker'] })

describe('system, for a member of an organization', () => {
    it('shows every step with what waits and runs, and never a zero for what is not measured', async () => {
        answer({ '/system': own })
        const { container } = renderPage(<SystemPage />)
        const step = (name: string) => screen.getByRole('heading', { name }).closest('li')!
        await screen.findByText('Services')
        expect(step('Storage')).toHaveTextContent('1,902 files kept')
        expect(step('Worker')).toHaveTextContent('6 waiting')
        expect(step('Worker')).toHaveTextContent('4 running')
        expect(step('Worker')).toHaveTextContent('2 failed in 24 hours')
        expect(step('AI')).toHaveTextContent('Not measured here')
        expect(step('AI')).not.toHaveTextContent('0')
        expect(step('Review')).toHaveTextContent(/41 waiting for a person\s*old, from/)
        expect(screen.getByText('Does not answer')).toBeVisible()
        expect(await violations(container)).toEqual([])
    })

    it('says that a number is not known yet if the database or Temporal has not answered', async () => {
        const silent: Measured = { ...missing, state: 'NO_ANSWER' }
        answer({ '/system': { path: [{ ...nothing, step: 'MATCHING', waiting: silent, running: silent, lastDay: silent }], services: [{ name: 'KAFKA', health: 'NO_ANSWER', measuredAt: null }] } satisfies SystemView })
        const { container } = renderPage(<SystemPage />)
        expect(await screen.findAllByText('Not known yet')).toHaveLength(2)
        expect(container).not.toHaveTextContent('Not measured here')
        expect(container).toHaveTextContent('asked again every 2 seconds')
    })

    it('says so when the server cannot be reached', async () => {
        answer({})
        renderPage(<SystemPage />)
        expect(await screen.findByRole('alert')).toBeVisible()
        expect(screen.getByRole('button', { name: 'Try again' })).toBeVisible()
    })
})

describe('system, for the operator', () => {
    beforeEach(() => { roles = ['finops-operator'] })

    it('shows totals, copies, machines and alerts with what to do', async () => {
        answer({ '/platform': platform })
        const { container } = renderPage(<SystemPage />)
        const gateway = await screen.findByRole('row', { name: /gateway/ })
        expect(gateway).toHaveTextContent('1 of 2 down')
        expect(gateway).toHaveTextContent('machine-a, machine-b')
        // Said once, not in every cell
        expect(within(screen.getByRole('row', { name: /AI model/ })).getAllByText('Not counted here')).toHaveLength(1)
        const figure = (name: string) => screen.getByText(name).parentElement!
        expect(figure('Kafka delay')).toHaveTextContent('0 messages')
        expect(figure('Copies of the database')).toHaveTextContent('not measured here')
        expect(figure('Failed requests per minute')).toHaveTextContent('under 0.1')
        const alerts = within(screen.getByRole('region', { name: 'Alerts' })).getAllByRole('listitem')
        expect(alerts[0]).toHaveTextContent('ServiceDown')
        expect(within(alerts[0]).getByRole('link')).toHaveAttribute('href', 'https://example.com/runbook')
        expect(screen.getByRole('link', { name: /Grafana/ })).toHaveAttribute('href', 'https://grafana.example.com')
        expect(screen.queryByRole('link', { name: /Temporal/ })).toBeNull()
        expect(await violations(container)).toEqual([])
    })

    it('does not take silence for health', async () => {
        answer({ '/platform': { ...platform, alerts: { measuredAt: null, state: 'NOT_MEASURED', list: [] } } })
        renderPage(<SystemPage />)
        expect(await screen.findByText('Nobody watches here')).toBeVisible()
        expect(screen.queryByText('No active alert.')).toBeNull()
    })

    it('does not call a Prometheus missing that has only not answered yet, and asks again soon', async () => {
        const silent: Measured = { ...missing, state: 'NO_ANSWER' }
        answer({ '/platform': { ...platform, figures: platform.figures.map(({ key }) => ({ key, value: silent })), alerts: { ...silent, list: [] },
            services: [{ name: 'GATEWAY', health: 'NO_ANSWER', measuredAt: null, copies: [], copiesState: 'NO_ANSWER' }] } satisfies PlatformView })
        const { container } = renderPage(<SystemPage />)
        expect(await screen.findByText('Prometheus has not answered yet')).toBeVisible()
        expect(container).toHaveTextContent('Not everything has answered yet.')
        expect(container).not.toHaveTextContent(/without prometheus|nobody watches|not measured|not counted|no active alert/i)
        expect(screen.getAllByText('Not known yet')).toHaveLength(2)
        expect(await violations(container)).toEqual([])

        answer({ '/platform': platform })
        expect(await screen.findByText('ServiceDown', {}, { timeout: 3_500 })).toBeVisible()
        expect(container).not.toHaveTextContent('answered yet')
    })
})

describe('the timeline of a run', () => {
    const show = (line: TimelineData) => {
        answer({ '/runs/r1/timeline': line })
        return renderPage(<Timeline run={run} />)
    }

    it('tells how long each step took, its retries and the questions to the AI', async () => {
        const { container } = show(timeline)
        const [first, second] = await screen.findAllByRole('listitem')
        expect(first).toHaveTextContent('Import bank.sta')
        expect(first).toHaveTextContent('Took 12 s. Waited 5.0 s for a free worker. Tried 3 times.')
        expect(second).toHaveTextContent('Took 1 min. 4 questions answered by the model. 2 matches suggested, 1 accepted so far.')
        expect(await violations(container)).toEqual([])
    })

    it('shows what fails, runs and waits', async () => {
        const step = { fileId: null, waitingSince: now, startedAt: now, finishedAt: null, attempts: 1 }
        show({ ...timeline, filesLeftOut: 2, ai: { ...timeline.ai, questions: missing }, steps: [
            { ...step, kind: 'MATCHING', progress: 'FAILED', finishedAt: now }, { ...step, kind: 'AI', progress: 'RUNNING' },
            { ...step, kind: 'COMPLETION', startedAt: null, progress: 'WAITING' }, { ...step, kind: 'REVIEW', attempts: null, progress: 'WAITING' }] })
        const items = (await screen.findAllByRole('listitem')).map((item) => item.textContent)
        expect(items[0]).toMatch(/Failed/)
        expect(items[1]).toMatch(/Running for/)
        expect(items[2]).toMatch(/Waiting for a free worker/)
        expect(items[3]).toMatch(/Waiting for \d+ days/)
        expect(screen.getByText('The imports of 2 older files are not in this list.')).toBeVisible()
    })

    it('says when the steps are forgotten', async () => {
        show({ ...timeline, state: 'NOT_MEASURED', steps: [] })
        expect(await screen.findByText('The steps are not known')).toBeVisible()
    })

    it('asks again soon if there was no answer yet', async () => {
        show({ ...timeline, state: 'NO_ANSWER', measuredAt: null, steps: [] })
        expect(await screen.findByText('No answer yet')).toBeVisible()
        answer({ '/runs/r1/timeline': timeline })
        expect(await screen.findByText('Questions to the AI', {}, { timeout: 4_500 })).toBeVisible()
        expect(screen.queryByText('No answer yet')).toBeNull()
    })
})
