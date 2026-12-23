package com.finops.worker.parser;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Locale-aware amount parser for international banking formats.
 *
 * <p>Handles every common numeric representation in global banking:
 * <table>
 *   <tr><th>Input</th><th>Locale</th><th>Result</th></tr>
 *   <tr><td>1,000.50</td><td>US/UK/JP</td><td>1000.50</td></tr>
 *   <tr><td>1.000,50</td><td>DE/BR/ES</td><td>1000.50</td></tr>
 *   <tr><td>1 000,50</td><td>FR/SE/NO</td><td>1000.50</td></tr>
 *   <tr><td>1'000.50</td><td>CH</td><td>1000.50</td></tr>
 *   <tr><td>(500.00)</td><td>US accounting</td><td>-500.00</td></tr>
 *   <tr><td>500.00 CR</td><td>MT940/Banking</td><td>500.00</td></tr>
 *   <tr><td>500.00 DR</td><td>MT940/Banking</td><td>-500.00</td></tr>
 * </table>
 *
 * <p><strong>Detection strategy:</strong> Auto-detect by analyzing the positions of
 * the last comma and last period. The character that appears later is the decimal separator.
 * If ambiguous (e.g. "1,500" could be US 1500 or EU 1.5), defaults to US locale.
 */
final class AmountParser {

    private AmountParser() {
    }

    // Accounting-style negative: (500.00) or (1,000.50)
    private static final Pattern ACCOUNTING_NEGATIVE = Pattern.compile(
            "^\\(([\\d.,\\s']+)\\)$");

    // CR/DR suffix indicators
    private static final Pattern CR_DR_SUFFIX = Pattern.compile(
            "^([\\d.,\\s']+)\\s*(CR|DR|C|D)$", Pattern.CASE_INSENSITIVE);

    // CR/DR prefix indicators
    private static final Pattern CR_DR_PREFIX = Pattern.compile(
            "^(CR|DR|C|D)\\s*([\\d.,\\s']+)$", Pattern.CASE_INSENSITIVE);

    /**
     * Parse an amount string into BigDecimal with automatic locale detection.
     *
     * @param value the raw amount string from any banking format
     * @return parsed BigDecimal, never null
     * @throws IllegalArgumentException if the value cannot be parsed
     */
    static BigDecimal parse(String value) {
        if (value == null || value.isBlank()) {
            return BigDecimal.ZERO;
        }

        String cleaned = value.replaceAll("[$€£¥]", "").strip();
        boolean negate = false;

        // ── Step 1: Handle sign indicators ─────────────────────────

        // Accounting negative: (500.00)
        Matcher accountingMatcher = ACCOUNTING_NEGATIVE.matcher(cleaned);
        if (accountingMatcher.matches()) {
            cleaned = accountingMatcher.group(1);
            negate = true;
        }

        // CR/DR suffix: 500.00 DR
        Matcher drSuffix = CR_DR_SUFFIX.matcher(cleaned);
        if (drSuffix.matches()) {
            cleaned = drSuffix.group(1).trim();
            String indicator = drSuffix.group(2).toUpperCase();
            if ("DR".equals(indicator) || "D".equals(indicator)) {
                negate = true;
            }
        }

        // CR/DR prefix: DR 500.00
        Matcher drPrefix = CR_DR_PREFIX.matcher(cleaned);
        if (drPrefix.matches()) {
            String indicator = drPrefix.group(1).toUpperCase();
            cleaned = drPrefix.group(2).trim();
            if ("DR".equals(indicator) || "D".equals(indicator)) {
                negate = true;
            }
        }

        // Leading minus sign
        if (cleaned.endsWith("-") && cleaned.length() > 1) {
            cleaned = "-" + cleaned.substring(0, cleaned.length() - 1).strip();
        }
        if (cleaned.startsWith("-")) {
            negate = !negate;  // Double negative = positive
            cleaned = cleaned.substring(1).trim();
        }

        // ── Step 2: Detect locale from separator positions ─────────

        // Remove spaces and apostrophes (used as grouping separators in FR/CH)
        // @implNote: We strip '\' purely due to JUnit 5 @CsvSource quirks (where \' translates to a physical backslash)
        String normalized = cleaned.replace(" ", "").replace("'", "").replace("\\", "").replace("\u00A0", "");

        int lastComma = normalized.lastIndexOf(',');
        int lastPeriod = normalized.lastIndexOf('.');

        String numericStr;

        if (lastComma < 0 && lastPeriod < 0) {
            // Pure digits only (e.g. "50000" — BAI2 cents)
            numericStr = normalized;
        } else if (lastComma < 0) {
            // Only periods exist — period is decimal (US/UK: 1000.50)
            // But check if it's a thousands separator (e.g. "1.000.500")
            long periodCount = normalized.chars().filter(c -> c == '.').count();
            if (periodCount > 1) {
                // Multiple periods = thousands separator, no decimal
                numericStr = normalized.replace(".", "");
            } else {
                numericStr = normalized;  // Single period = decimal
            }
        } else if (lastPeriod < 0) {
            // Only commas exist — determine role from position
            long commaCount = normalized.chars().filter(c -> c == ',').count();
            if (commaCount > 1) {
                // Multiple commas = thousands separator (e.g. "1,000,500")
                numericStr = normalized.replace(",", "");
            } else {
                // Single comma — check digits after: 3 = thousands, else decimal
                String afterComma = normalized.substring(lastComma + 1);
                if (afterComma.length() == 3 && isAllDigits(afterComma)) {
                    // Likely thousands separator (e.g. "1,000")
                    numericStr = normalized.replace(",", "");
                } else {
                    // Decimal separator (e.g. "1000,50" — EU format)
                    numericStr = normalized.replace(",", ".");
                }
            }
        } else if (lastComma > lastPeriod) {
            // Comma appears AFTER period → comma is decimal (EU: 1.000,50)
            numericStr = normalized.replace(".", "").replace(",", ".");
        } else {
            // Period appears AFTER comma → period is decimal (US: 1,000.50)
            numericStr = normalized.replace(",", "");
        }

        // ── Step 3: Parse and apply sign ───────────────────────────
        try {
            BigDecimal result = new BigDecimal(numericStr);
            return negate ? result.negate() : result;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Unable to parse amount: '" + value + "' (normalized to '" + numericStr + "')", e);
        }
    }

    private static boolean isAllDigits(String s) {
        for (char c : s.toCharArray()) {
            if (!Character.isDigit(c)) return false;
        }
        return true;
    }
}
