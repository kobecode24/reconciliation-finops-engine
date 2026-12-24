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
 * <p>Most amounts show which character stands before the decimals: the last one of two different ones, and never one
 * that is there twice. "1.500" and "1,500" do not. They can be 1500 or 1.5, so like an unclear date they are
 * refused unless another amount of the file has shown it.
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

    /** One separator, three digits behind it and one to three before it: "1.500" */
    private static final Pattern UNCLEAR = Pattern.compile("[+]?[1-9]\\d{0,2}[.,]\\d{3}");

    /** It can be 1500 or 1.5, and nothing in the file says which. */
    static final class UnclearAmountException extends IllegalArgumentException {
        private UnclearAmountException(String value) {
            super(("The amount '%s' can be read in two ways, with or without decimals, and no other amount of the file shows which "
                    + "is right. Export the file again with two decimals").formatted(value));
        }
    }

    static BigDecimal parse(String value) {
        return parse(value, null);
    }

    /** @return the character before the decimals if this amount shows it, otherwise null */
    static Character decimalMarkOf(String value) {
        return decimalMark(withoutSpaces(value.replaceAll("[^\\d.,]", "")));
    }

    /**
     * @param value   the raw amount string
     * @param decimal the character before the decimals, as other amounts of the file have shown it, or null
     * @return parsed BigDecimal, never null
     * @throws UnclearAmountException   if it can be read in two ways
     * @throws IllegalArgumentException if the value cannot be parsed or contradicts the others
     */
    static BigDecimal parse(String value, Character decimal) {
        if (value == null || value.isBlank()) {
            return BigDecimal.ZERO;
        }

        String cleaned = value.replaceAll("[$€£¥]", "").replace('\u2212', '-').strip();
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

        // ── Step 2: Find the decimals ──────────────────────────────

        String number = withoutSpaces(cleaned);
        Character shown = decimalMark(number);
        if (decimal != null && shown != null && !decimal.equals(shown)) {
            throw new IllegalArgumentException("The amount '%s' has its decimals behind '%s', but others in this file behind '%s'"
                    .formatted(value, shown, decimal));
        }
        Character mark = decimal != null ? decimal : shown;
        if (mark == null && UNCLEAR.matcher(number).matches()) {
            throw new UnclearAmountException(value);
        }
        String numericStr = mark == null ? number : plain(number, mark);
        if (numericStr == null) {
            throw new IllegalArgumentException("Unable to parse amount: '" + value + "'");
        }

        // ── Step 3: Parse and apply sign ───────────────────────────
        try {
            BigDecimal result = new BigDecimal(numericStr);
            return negate ? result.negate() : result;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Unable to parse amount: '" + value + "'", e);
        }
    }

    /** Spaces and apostrophes only separate thousands (France, Switzerland). */
    private static String withoutSpaces(String text) {
        // The backslash is purely due to JUnit 5 @CsvSource quirks, where \' translates to a physical backslash
        return text.replace(" ", "").replace("'", "").replace("\\", "").replace("\u00A0", "").replace("\u202F", "");
    }

    private static Character decimalMark(String number) {
        int comma = number.lastIndexOf(',');
        int period = number.lastIndexOf('.');
        if (comma < 0 && period < 0 || UNCLEAR.matcher(number).matches()) {
            return null;
        }
        char last = comma > period ? ',' : '.';
        boolean repeated = number.indexOf(last) != number.lastIndexOf(last);
        // "1,000,500" has no decimals. If it had some, a period would stand before them
        char mark = repeated && Math.min(comma, period) < 0 ? other(last) : last;
        return plain(number, mark) == null ? null : mark;
    }

    /** @return the number with a period before the decimals, or null if the thousands are not where they belong */
    private static String plain(String number, char mark) {
        int position = number.indexOf(mark);
        String whole = position < 0 ? number : number.substring(0, position);
        String decimals = position < 0 ? "" : number.substring(position + 1);
        char separator = other(mark);
        if (decimals.indexOf(mark) >= 0 || decimals.indexOf(separator) >= 0) {
            return null;
        }
        if (whole.indexOf(separator) >= 0) {
            String group = separator == ',' ? "\\d{2,3}" : "\\d{3}"; // India writes 1,00,000
            // Otherwise a typing error such as "12..34" would become 1234
            if (!whole.matches("[+]?\\d{1,3}([" + separator + "]" + group + ")*[" + separator + "]\\d{3}")) {
                return null;
            }
            whole = whole.replace(String.valueOf(separator), "");
        }
        return position < 0 ? whole : whole + "." + decimals;
    }

    private static char other(char separator) {
        return separator == ',' ? '.' : ',';
    }
}
