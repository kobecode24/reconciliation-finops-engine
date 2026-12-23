import Big from 'big.js'

/**
 * big.js Global Configuration (Document 5)
 *
 * Big.strict = true → BLOCKS number primitives like new Big(0.1)
 * Only strings and Big instances are accepted. This prevents IEEE 754
 * contamination from entering the precision-safe domain.
 *
 * Big.RM = Big.roundHalfEven → Banker's Rounding
 * Eliminates statistical inflation bias over millions of transactions.
 * 2.5 rounds to 2, 3.5 rounds to 4 (rounds to nearest EVEN).
 */
Big.strict = true
Big.RM = Big.roundHalfEven

/**
 * Format a monetary string value for display.
 * Uses big.js for IEEE 754-safe base-10 arithmetic.
 *
 * CRITICAL: Uses BigInt-based Intl formatting (Document 5 §Internationalization).
 * NEVER coerces via Number() — that re-introduces precision loss.
 * Instead: split at decimal → BigInt for integer → Intl for thousands → concatenate.
 */
export function formatCurrency(
    value: string | null | undefined,
    currency = 'USD',
    decimals = 2
): string {
    if (!value) return '—'

    try {
        const num = new Big(value)
        const fixed = num.toFixed(decimals)

        // BigInt-safe formatting — split at decimal point
        const [intPart, fracPart] = fixed.split('.')
        const isNegative = intPart.startsWith('-')
        const absInt = isNegative ? intPart.slice(1) : intPart

        // Format integer portion with locale-aware thousands separators via BigInt
        // BigInt supports arbitrarily large whole numbers — no precision loss
        const intFormatted = new Intl.NumberFormat('en-US').format(BigInt(absInt))
        const sign = isNegative ? '-' : ''

        // Extract currency symbol from Intl.NumberFormat
        const parts = new Intl.NumberFormat('en-US', {
            style: 'currency',
            currency,
        }).formatToParts(0)
        const symbol = parts.filter((p) => p.type === 'currency').map((p) => p.value).join('')

        return `${sign}${symbol}${intFormatted}.${fracPart}`
    } catch {
        return '—'
    }
}

/** A plain number such as -1234.50, as the backend expects it. */
export function isAmount(value: string): boolean {
    return /^-?\d{1,15}(\.\d{1,4})?$/.test(value)
}

/**
 * Safe addition of two monetary string values.
 * Returns the result as a string with fixed decimals.
 */
export function addMoney(a: string, b: string, decimals = 4): string {
    return new Big(a).plus(new Big(b)).toFixed(decimals)
}

/**
 * Safe subtraction of two monetary string values.
 */
export function subtractMoney(a: string, b: string, decimals = 4): string {
    return new Big(a).minus(new Big(b)).toFixed(decimals)
}

/**
 * Safe multiplication of a monetary value by a factor.
 */
export function multiplyMoney(a: string, factor: string, decimals = 4): string {
    return new Big(a).times(new Big(factor)).toFixed(decimals)
}

/**
 * Safe division of a monetary value by a divisor.
 */
export function divideMoney(a: string, divisor: string, decimals = 4): string {
    return new Big(a).div(new Big(divisor)).toFixed(decimals)
}

/**
 * Calculate variance percentage between two monetary string values.
 */
export function variancePercent(expected: string, actual: string): string {
    const exp = new Big(expected)
    const act = new Big(actual)

    if (exp.eq('0')) return act.eq('0') ? '0.00' : '100.00'

    return exp.minus(act).div(exp).times('100').abs().toFixed(2)
}
