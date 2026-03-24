package com.finops.worker.parser;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * Multi-format date parser for international banking documents.
 *
 * <p>Tries formats in order of specificity:
 * <ol>
 *   <li>ISO: {@code yyyy-MM-dd} (most unambiguous)</li>
 *   <li>ISO compact: {@code yyyyMMdd} (BAI2, NACHA)</li>
 *   <li>US: {@code MM/dd/yyyy}</li>
 *   <li>EU: {@code dd/MM/yyyy}</li>
 *   <li>EU dot: {@code dd.MM.yyyy} (Germany, Switzerland)</li>
 *   <li>EU dash: {@code dd-MM-yyyy}</li>
 *   <li>MT940: {@code yyMMdd} (2-digit year)</li>
 *   <li>US short: {@code MM/dd/yy}</li>
 *   <li>EU short: {@code dd/MM/yy}</li>
 * </ol>
 *
 * <p><strong>Ambiguity handling:</strong> For dates like "01/02/2025" that could be
 * Jan 2 (US) or Feb 1 (EU), the parser defaults to ISO → US → EU order.
 * This matches the convention used by most international banking systems
 * (SWIFT, SEPA, ACH all prefer ISO or US ordering).
 */
@Slf4j
@Component
public class FlexibleDateParser {

    private static final List<DateTimeFormatter> FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,                        // yyyy-MM-dd
            DateTimeFormatter.ofPattern("yyyyMMdd"),                 // BAI2, NACHA
            DateTimeFormatter.ofPattern("MM/dd/yyyy"),               // US
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),               // EU
            DateTimeFormatter.ofPattern("dd.MM.yyyy"),               // DE/CH
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),               // EU dash
            DateTimeFormatter.ofPattern("yyMMdd"),                   // MT940 (SWIFT)
            DateTimeFormatter.ofPattern("MM/dd/yy"),                 // US short
            DateTimeFormatter.ofPattern("dd/MM/yy"),                 // EU short
            DateTimeFormatter.ofPattern("yyyy/MM/dd"),               // JP/KR
            DateTimeFormatter.ofPattern("M/d/yyyy"),                 // US no-padding
            DateTimeFormatter.ofPattern("d/M/yyyy")                  // EU no-padding
    );

    /**
     * Parse a date string, trying all known formats in priority order.
     *
     * @param dateStr the date string from a bank statement
     * @return parsed LocalDate
     * @throws IllegalArgumentException if no format matches
     */
    public LocalDate parse(String dateStr) {
        if (dateStr == null || dateStr.isBlank()) {
            throw new IllegalArgumentException("Date string is null or empty");
        }

        String cleaned = dateStr.trim();

        for (DateTimeFormatter formatter : FORMATS) {
            try {
                return LocalDate.parse(cleaned, formatter);
            } catch (DateTimeParseException ignored) {
                // Try next format
            }
        }

        throw new IllegalArgumentException("Unable to parse date: '" + dateStr
                + "'. Tried " + FORMATS.size() + " known formats.");
    }

    /**
     * Safe parse with fallback — returns the fallback date if parsing fails.
     * Useful for non-critical date fields where a best-effort approach is acceptable.
     */
    public LocalDate parseOrDefault(String dateStr, LocalDate fallback) {
        try {
            return parse(dateStr);
        } catch (Exception e) {
            log.debug("Date parse fallback for '{}': {}", dateStr, e.getMessage());
            return fallback;
        }
    }
}
