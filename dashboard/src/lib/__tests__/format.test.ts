import { proposal } from '@/test/data'
import { describe, expect, it } from 'vitest'
import { formatDay, formatDuration, mismatches, runName, runTitle } from '../format'

describe('what does not fit in a match', () => {
    it('is named also if the rules accept it', () => {
        const members = [{ ...proposal.members[0], date: '2025-02-27' }, { ...proposal.members[1], date: '2025-02-04' }]
        expect(mismatches({ ...proposal, residual: '-2.2500', currency: 'BRL', members })).toEqual(['Difference -R$2.25', '23 days apart'])
        expect(mismatches({ ...proposal, residual: '0.0000' })).toEqual([])
    })
    it('counts the farthest day of several entries', () => {
        const day = (id: string, date: string) => ({ ...proposal.members[1], id, date })
        expect(mismatches({ ...proposal, residual: '0', members: [{ ...proposal.members[0], date: '2026-03-05' }, day('2', '2026-03-04'), day('3', '2026-03-01')] })).toEqual(['4 days apart'])
    })
})

describe('texts', () => {
    it.each([[40, 'less than 0.1 s'], [300, '0.3 s'], [12_400, '12 s'], [245_000, '4 min 5 s'], [3_600_000, '1 h'], [7_800_000, '2 h 10 min'], [260_000_000, '3 days']])('%i ms are %s', (ms, text) => {
        expect(formatDuration(ms)).toBe(text)
    })

    it('a day stays the same day everywhere', () => expect(formatDay('2026-12-01')).toBe('1 Dec 2026'))

    it('the period of a run stands on its own', () => {
        const name = 'Operating account EUR 2026-11-25 to 2026-12-24'
        expect(runTitle(name)).toEqual({ title: 'Operating account EUR', period: '25 Nov 2026 to 24 Dec 2026' })
        expect(runName(name)).toBe('Operating account EUR, 25 Nov 2026 to 24 Dec 2026')
        expect(runTitle('both.csv')).toEqual({ title: 'both.csv' })
    })
})
