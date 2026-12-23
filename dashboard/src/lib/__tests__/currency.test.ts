/**
 * IEEE 754 Safety + Document 5 Hardening — currency.ts
 *
 * SOC 2 Compliance: Processing Integrity (PI1.2-PI1.4)
 *
 * PROVES:
 * - big.js strict mode blocks number primitives (Big.strict = true)
 * - Banker's Rounding eliminates statistical bias (Big.roundHalfEven)
 * - formatCurrency uses BigInt-safe Intl formatting (no Number() coercion)
 * - All arithmetic stays in the string domain
 */
import { describe, it, expect } from 'vitest'
import {
    addMoney,
    subtractMoney,
    multiplyMoney,
    divideMoney,
    variancePercent,
    formatCurrency,
    isAmount,
} from '../currency'
import Big from 'big.js'

describe('IEEE 754 Safety — currency.ts', () => {
    // ── Big.strict enforcement (Document 5 §1a) ──

    it('Big.strict = true: rejects number primitives', () => {
        // Passing a float directly should throw because Big.strict = true
        // This prevents IEEE 754 contamination from entering the precision domain
        expect(() => new Big(0.1 as unknown as string)).toThrow()
    })

    it('Big.strict = true: accepts string values', () => {
        expect(() => new Big('0.1')).not.toThrow()
    })

    // ── Banker's Rounding (Document 5 §1b) ──

    it('Banker\'s Rounding: 2.5 rounds to 2 (nearest even)', () => {
        // Standard rounding: 2.5 → 3 (biased upward)
        // Banker's rounding: 2.5 → 2 (nearest even)
        const result = new Big('2.5').round(0)
        expect(result.toString()).toBe('2')
    })

    it('Banker\'s Rounding: 3.5 rounds to 4 (nearest even)', () => {
        const result = new Big('3.5').round(0)
        expect(result.toString()).toBe('4')
    })

    it('Banker\'s Rounding: 0.5 rounds to 0 (nearest even)', () => {
        const result = new Big('0.5').round(0)
        expect(result.toString()).toBe('0')
    })

    it('Banker\'s Rounding: 1.5 rounds to 2 (nearest even)', () => {
        const result = new Big('1.5').round(0)
        expect(result.toString()).toBe('2')
    })

    // ── addMoney ──

    it('addMoney: 100.10 + 0.20 = 100.3000, NOT 100.30000000000001', () => {
        const result = addMoney('100.10', '0.20')
        expect(result).toBe('100.3000')
        expect(result).not.toContain('00000000')
    })

    it('addMoney: 0.1 + 0.2 = 0.3000, NOT 0.30000000000000004', () => {
        const result = addMoney('0.1', '0.2')
        expect(result).toBe('0.3000')
    })

    it('addMoney: handles large financial sums precisely', () => {
        expect(addMoney('999999.99', '0.01')).toBe('1000000.0000')
    })

    it('addMoney: handles negative values', () => {
        expect(addMoney('-50.25', '100.50')).toBe('50.2500')
    })

    // ── subtractMoney ──

    it('subtractMoney: 1.00 - 0.93 = 0.0700, NOT 0.06999999999999995', () => {
        const result = subtractMoney('1.00', '0.93')
        expect(result).toBe('0.0700')
        expect(result).not.toContain('99999')
    })

    it('subtractMoney: handles sub-cent precision', () => {
        expect(subtractMoney('10.005', '10.003')).toBe('0.0020')
    })

    // ── multiplyMoney (Document 5 §1c) ──

    it('multiplyMoney: 100.10 × 3 = 300.3000', () => {
        expect(multiplyMoney('100.10', '3')).toBe('300.3000')
    })

    it('multiplyMoney: 0.1 × 0.1 = 0.0100, NOT 0.010000000000000002', () => {
        const result = multiplyMoney('0.1', '0.1')
        expect(result).toBe('0.0100')
    })

    // ── divideMoney (Document 5 §1c) ──

    it('divideMoney: 100.00 ÷ 3 = 33.3333 (4dp)', () => {
        expect(divideMoney('100.00', '3')).toBe('33.3333')
    })

    it('divideMoney: 1.00 ÷ 7 = 0.1429 (4dp)', () => {
        expect(divideMoney('1.00', '7')).toBe('0.1429')
    })

    // ── variancePercent ──

    it('variancePercent: calculates correct percentage', () => {
        expect(variancePercent('100.00', '98.00')).toBe('2.00')
    })

    it('variancePercent: zero-based calculation does not throw', () => {
        expect(variancePercent('0', '0')).toBe('0.00')
        expect(variancePercent('0', '100')).toBe('100.00')
    })

    it('variancePercent: handles perfectly matched values', () => {
        expect(variancePercent('500.25', '500.25')).toBe('0.00')
    })

    // ── formatCurrency — BigInt-safe formatting (Document 5 §1b) ──

    it('formatCurrency: renders $100.30, not $100.30000000000001', () => {
        const result = formatCurrency('100.30')
        expect(result).toBe('$100.30')
        expect(result).not.toContain('00000000')
    })

    it('formatCurrency: renders exact values for IEEE 754 trap inputs', () => {
        expect(formatCurrency('0.10')).toBe('$0.10')
        expect(formatCurrency('0.20')).toBe('$0.20')
    })

    it('formatCurrency: handles large values with commas — no precision loss', () => {
        const result = formatCurrency('1234567.89')
        expect(result).toBe('$1,234,567.89')
    })

    it('formatCurrency: extreme large value — BigInt prevents overflow', () => {
        // 999 billion — Number would lose precision at this scale
        const result = formatCurrency('999999999999.99')
        expect(result).toBe('$999,999,999,999.99')
    })

    it('formatCurrency: handles null/undefined gracefully', () => {
        expect(formatCurrency(null)).toBe('—')
        expect(formatCurrency(undefined)).toBe('—')
    })

    it('formatCurrency: handles empty string gracefully', () => {
        expect(formatCurrency('')).toBe('—')
    })

    it('formatCurrency: handles custom currency', () => {
        const result = formatCurrency('100.50', 'EUR')
        expect(result).toContain('100.50')
    })

    it('formatCurrency: handles custom decimal places', () => {
        const result = formatCurrency('100.123', 'USD', 3)
        expect(result).toContain('100.123')
    })

    it('formatCurrency: handles negative values', () => {
        const result = formatCurrency('-250.75')
        expect(result).toBe('-$250.75')
    })
})

describe('isAmount', () => {
    it.each(['0', '-12.5', '1234567.8901'])('accepts %s', (value) => expect(isAmount(value)).toBe(true))
    it.each(['', '-', '1,5', '1.23456', '1e3', ' 1', '.5'])('refuses "%s"', (value) => expect(isAmount(value)).toBe(false))
})

it('formatCurrency shows a dash for something that is no number', () => {
    expect(formatCurrency('abc', 'EUR')).toBe('—')
})
