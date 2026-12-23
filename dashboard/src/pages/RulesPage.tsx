import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { changeRules, listRules, listRuns, previewRules } from '@/api/finops'
import type { PreviewSummary, RuleSet, RuleVersion } from '@/api/types'
import { TextDialog } from '@/components/finops/shared'
import { useAuth } from '@/hooks/useAuth'
import { Button, Card, ErrorNote, Field, Loading, PageHeader } from '@/components/ui'
import { MAKERS, ROLES } from '@/lib/constants'
import { useUserName } from '@/hooks/useLookups'
import { formatTime } from '@/lib/format'
import { inputClass } from '@/lib/styles'
import { cn } from '@/lib/utils'

const FIELDS: { key: keyof RuleSet; label: string; hint: string; min: number; max: number; step: number }[] = [
    { key: 'amountTolerancePercent', label: 'Amount tolerance (%)', hint: 'Accepted difference for the same counterparty', min: 0, max: 10, step: 0.1 },
    { key: 'amountToleranceAbsolute', label: 'Amount tolerance (money)', hint: 'Upper limit; the smaller of the two counts', min: 0, max: 100_000, step: 0.01 },
    { key: 'dateWindowDays', label: 'Days between the dates', hint: 'For one bank and one ledger item', min: 0, max: 60, step: 1 },
    { key: 'referenceWindowDays', label: 'Days with the same reference', hint: 'A shared reference allows more time', min: 0, max: 365, step: 1 },
    { key: 'nameSimilarity', label: 'Name similarity', hint: '1 means equal names only', min: 0.7, max: 1, step: 0.01 },
    { key: 'maxGroupSize', label: 'Items per payment', hint: 'One payment for several invoices; 1 switches it off', min: 1, max: 6, step: 1 },
    { key: 'groupWindowDays', label: 'Days within a group', hint: 'Between a payment and its invoices', min: 0, max: 120, step: 1 },
    { key: 'fxTolerancePercent', label: 'Exchange tolerance (%)', hint: 'After conversion at the rate of the day; 0 switches it off', min: 0, max: 10, step: 0.1 },
]

export function RulesPage() {
    const query = useQuery({ queryKey: ['rules'], queryFn: listRules })
    const userName = useUserName()
    const current = query.data?.[0]
    return (
        <div className="space-y-6">
            <PageHeader title="Matching rules" subtitle="A change applies to new reconciliations. Each run keeps the version it was started with." />
            <ErrorNote error={query.error} />
            {query.isPending && <Loading />}
            {current && <RuleForm key={current.version} current={current} />}
            {query.data && (
                <Card title="Versions">
                    <ul className="divide-y divide-border text-sm">
                        {query.data.map((version) => (
                            <li key={version.version} className="flex flex-wrap justify-between gap-2 py-2">
                                <span><strong>Version {version.version}</strong>: {version.comment}</span>
                                <span className="text-muted-foreground">{version.createdAt ? `${formatTime(version.createdAt)}, ${userName(version.createdBy)}` : 'Built in'}</span>
                            </li>
                        ))}
                    </ul>
                </Card>
            )}
        </div>
    )
}

function RuleForm({ current }: { current: RuleVersion }) {
    const { roles } = useAuth()
    const canPreview = MAKERS.some((role) => roles.includes(role))
    const canSave = roles.includes(ROLES.ADMIN)
    const [values, setValues] = useState(() =>
        Object.fromEntries(FIELDS.map(({ key }) => [key, String(Number(current.rules[key]))])) as Record<keyof RuleSet, string>)
    const [saving, setSaving] = useState(false)
    const queryClient = useQueryClient()
    // Tolerances stay text, like all amounts
    const rules = Object.fromEntries(FIELDS.map(({ key }) =>
        [key, typeof current.rules[key] === 'string' ? values[key] : Number(values[key])])) as unknown as RuleSet
    const valid = FIELDS.every(({ key, min, max }) => values[key] !== '' && Number(values[key]) >= min && Number(values[key]) <= max)
    const changed = FIELDS.some(({ key }) => Number(values[key]) !== Number(current.rules[key]))
    return (
        <Card title={`In use: version ${current.version}`}>
            <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
                {FIELDS.map(({ key, label, hint, min, max, step }) => (
                    <Field key={key} label={label} hint={hint}>
                        {(id) => <input id={id} type="number" min={min} max={max} step={step} disabled={!canPreview} className={inputClass} value={values[key]}
                            onChange={(event) => setValues({ ...values, [key]: event.target.value })} />}
                    </Field>
                ))}
            </div>
            {canPreview && <PreviewPanel rules={rules} disabled={!changed || !valid} />}
            {canSave && (
                <div className="mt-4 flex justify-end">
                    <Button variant="primary" disabled={!changed || !valid} onClick={() => setSaving(true)}>Save as version {current.version + 1}</Button>
                </div>
            )}
            {saving && (
                <TextDialog title="Change the matching rules" label="What changes and why?" confirm="Save"
                    onConfirm={(comment) => changeRules(rules, comment, current.version).then(() => queryClient.invalidateQueries({ queryKey: ['rules'] }))}
                    onClose={() => setSaving(false)} />
            )}
        </Card>
    )
}

function PreviewPanel({ rules, disabled }: { rules: RuleSet; disabled: boolean }) {
    const [runId, setRunId] = useState('')
    const runs = useQuery({ queryKey: ['runs', 'preview'], queryFn: () => listRuns({ size: 50 }) })
    const preview = useMutation({ mutationFn: () => previewRules(runId, rules) })
    const line = (label: string, value: (summary: PreviewSummary) => string | number) => preview.data && (
        <tr key={label} className="border-t border-border">
            <td className="py-1.5">{label}</td>
            <td className="text-right tabular-nums">{value(preview.data.before)}</td>
            <td className="text-right font-semibold tabular-nums">{value(preview.data.after)}</td>
        </tr>
    )
    return (
        <div className="mt-6 rounded-lg bg-muted/40 p-4">
            <h4 className="text-sm font-medium">Try on an earlier reconciliation</h4>
            <div className="mt-2 flex flex-wrap items-center gap-2">
                <select aria-label="Reconciliation" className={cn(inputClass, 'w-auto max-w-80')} value={runId} onChange={(event) => { setRunId(event.target.value); preview.reset() }}>
                    <option value="">Choose a reconciliation</option>
                    {runs.data?.content.map((run) => <option key={run.id} value={run.id}>{run.name}</option>)}
                </select>
                <Button disabled={!runId || disabled} busy={preview.isPending} onClick={() => preview.mutate()}>Compare</Button>
                <span className="text-xs text-muted-foreground">Nothing is changed.</span>
            </div>
            <ErrorNote error={preview.error} />
            {preview.data && (
                <table className="mt-3 w-full max-w-md text-sm">
                    <thead><tr className="text-xs text-muted-foreground"><th className="text-left font-medium">{preview.data.items} transactions</th><th className="text-right font-medium">Before</th><th className="text-right font-medium">With the change</th></tr></thead>
                    <tbody>
                        {line('Matched', (summary) => summary.matched)}
                        {line('Differences to decide', (summary) => summary.discrepancies)}
                        {line('Open', (summary) => summary.open)}
                        {line('Largest accepted difference', (summary) => Number(summary.largestResidual).toFixed(2))}
                    </tbody>
                </table>
            )}
        </div>
    )
}
