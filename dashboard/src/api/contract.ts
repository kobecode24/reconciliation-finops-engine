/**
 * Compares the types of the dashboard with the descriptions of the APIs. There is nothing to run: if a
 * field was renamed or got another type, `tsc` stops here. See contracts/README.md.
 */
import type { components as Audit } from './generated/audit'
import type { components as Gateway } from './generated/gateway'
import type { components as Worker } from './generated/worker'
import type * as Ours from './types'
import type { confirmDraft, Correction, UploadTarget } from './finops'

type Values<T> = NonNullable<T>

/** Text and numbers have to be the same kind. A list of allowed values may not contain any we do not know. */
type SameKind<Our, Their> = string extends Their ? (Our extends string ? true : false)
    : [Their] extends [string | number | boolean] ? ([Their] extends [Our] ? true : false)
    : true

/** The names of the fields that do not fit; `never` if all do. */
type Differences<Our, Their> = {
    [K in keyof Our]-?: K extends keyof Their ? (SameKind<Values<Our[K]>, Values<Their[K]>> extends true ? never : K) : K
}[keyof Our]

type Fits<Difference extends never> = Difference

type W = Worker['schemas']

export type Contract = [
    Fits<Differences<Ours.Account, W['Account']>>,
    Fits<Differences<Ours.User, W['User']>>,
    Fits<Differences<Ours.Batch, W['BatchView']>>,
    Fits<Differences<Ours.Stats, W['Stats']>>,
    Fits<Differences<Ours.StatementDraft, W['StatementDraft']>>,
    Fits<Differences<Ours.StatementDraft['rows'][number], W['Row']>>,
    Fits<Differences<Ours.Transaction, W['TransactionView']>>,
    Fits<Differences<Ours.Run, W['RunView']>>,
    Fits<Differences<Ours.RunDetail['statements'][number], W['StatementView']>>,
    Fits<Differences<Ours.Match, W['GroupView']>>,
    Fits<Differences<Ours.MatchMember, W['MemberView']>>,
    Fits<Differences<Ours.Break, W['BreakView']>>,
    Fits<Differences<Ours.Comment, W['Comment']>>,
    Fits<Differences<Ours.RuleSet, W['RuleSet']>>,
    Fits<Differences<Ours.RuleVersion, W['RuleVersion']>>,
    Fits<Differences<Ours.Preview, W['Preview']>>,
    Fits<Differences<Ours.PreviewSummary, W['Summary']>>,
    Fits<Differences<Correction, W['Correction']>>,
    Fits<Differences<Parameters<typeof confirmDraft>[1], W['ReviewedStatement']>>,
    Fits<Differences<Parameters<typeof confirmDraft>[1]['rows'][number], W['ReviewedRow']>>,
    Fits<Differences<Ours.Measured, W['Measured']>>,
    Fits<Differences<Ours.PathStep, W['StepView']>>,
    Fits<Differences<Ours.ServiceHealth, W['ServiceView']>>,
    Fits<Differences<Ours.SystemView, W['SystemView']>>,
    Fits<Differences<Ours.ServiceCopy, W['Copy']>>,
    Fits<Differences<Ours.ServiceDetail, W['ServiceDetail']>>,
    Fits<Differences<Ours.PlatformView['figures'][number], W['Figure']>>,
    Fits<Differences<Ours.PlatformAlert, W['Alert']>>,
    Fits<Differences<Ours.PlatformView, W['PlatformView']>>,
    Fits<Differences<Ours.TimelineStep, W['Step']>>,
    Fits<Differences<Ours.Timeline, W['Timeline']>>,
    // Balances are sent as text on purpose, the gateway reads both
    Fits<Differences<Omit<UploadTarget, 'openingBalance' | 'closingBalance'>, Gateway['schemas']['InitiateUploadRequest']>>,
    Fits<Differences<Ours.AuditEntry, Audit['schemas']['AuditLog']>>,
    Fits<Differences<Ours.AuditVerification, Audit['schemas']['Verification']>>,
]
