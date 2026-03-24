package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SWIFT MT940 (Customer Statement Message) parser.
 *
 * <p><strong>MT940 tag structure:</strong>
 * <ul>
 *   <li>{@code :20:} — Transaction Reference Number</li>
 *   <li>{@code :25:} — Account Identification (IBAN/BBAN)</li>
 *   <li>{@code :60F:} — Opening Balance (D/C + date + currency + amount)</li>
 *   <li>{@code :61:} — Statement Line (value date, D/C, amount, type, reference)</li>
 *   <li>{@code :86:} — Information to Account Owner (remittance info)</li>
 *   <li>{@code :62F:} — Closing Balance</li>
 * </ul>
 *
 * <p><strong>Critical parsing rules:</strong>
 * <ul>
 *   <li>D/C indicator: C→positive, D→negative, RC→reversal credit (neg), RD→reversal debit (pos)</li>
 *   <li>Date format: YYMMDD (NOT ISO) — converted to LocalDate</li>
 *   <li>Amount: uses <strong>comma</strong> as decimal separator (e.g. 6005012,88 = 6,005,012.88)</li>
 *   <li>Multi-line :86: tags: up to 6 lines of 65 chars — concatenated with space</li>
 * </ul>
 *
 * <p>Verified from ING MT940 specification and UBB Bulgaria MT940 documentation.
 */
@Slf4j
@Component
public class MT940FormatParser implements FormatParser {

    private static final int STREAM_CHUNK_SIZE = 5_000;

    /**
     * :61: Statement Line regex.
     * Format: YYMMDD[YYMMDD]D/C[Funds code]Amount///Type//Reference
     *
     * Groups:
     *  1 = Value date (YYMMDD)
     *  2 = Entry date (MMDD, optional)
     *  3 = D/C indicator (D, C, RD, RC)
     *  4 = Fund code indicator (optional, single letter)
     *  5 = Amount (digits with comma decimal)
     *  6 = Transaction type (S/N/F + 3-char code)
     *  7 = Account owner reference
     *  8 = Bank reference (after //, optional)
     */
    private static final Pattern TAG_61_PATTERN = Pattern.compile(
            "^(\\d{6})"               // 1: Value date YYMMDD
          + "(\\d{4})?"              // 2: Entry date MMDD (optional)
          + "(R?[DC])"               // 3: D/C indicator (D, C, RD, RC)
          + "([A-Z])?"               // 4: Funds code (optional)
          + "([\\d,]+)"              // 5: Amount (comma decimal)
          + "([A-Z]\\d{3})"          // 6: Transaction type code
          + "(.*?)?"                 // 7: Account owner reference
          + "(?://(.*))?"            // 8: Bank reference (optional)
          + "$"
    );

    private static final DateTimeFormatter MT940_DATE = DateTimeFormatter.ofPattern("yyMMdd");

    @Override
    public boolean supports(String fileType) {
        return "MT940".equalsIgnoreCase(fileType);
    }

    @Override
    public String formatName() {
        return "SWIFT MT940";
    }

    @Override
    public char decimalSeparator() {
        return ',';
    }

    @Override
    public List<Transaction> parse(InputStream input, ReconciliationBatch batch, int skipRows) {
        List<Transaction> transactions = new ArrayList<>();
        streamAndPersist(input, batch, skipRows, (chunk, offset) -> transactions.addAll(chunk));
        return transactions;
    }

    @Override
    public int streamAndPersist(InputStream input, ReconciliationBatch batch, int skipRows,
                                BiConsumer<List<Transaction>, Integer> chunkConsumer) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.ISO_8859_1))) {  // MT940 uses ISO-8859-1

            List<Transaction> chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
            int totalParsed = 0;
            int skipped = 0;
            String currency = "USD";  // Default, overridden by :60F: tag
            String statementRef = "";

            String currentTag = null;
            StringBuilder currentValue = new StringBuilder();
            String pendingTag61Value = null;  // :61: value awaiting :86: enrichment

            String line;
            while ((line = reader.readLine()) != null) {
                line = line.stripTrailing();
                if (line.isEmpty() || line.equals("-")) continue;

                // Detect tag start
                if (line.startsWith(":") && line.indexOf(':', 1) >= 2 && line.indexOf(':', 1) <= 4) {
                    
                    int endIdx = line.indexOf(':', 1);
                    String newTag = line.substring(1, endIdx);

                    // Process previous tag before starting new one
                    if (currentTag != null) {
                        if (pendingTag61Value != null && "86".equals(currentTag)) {
                            // :86: enriches the previous :61: transaction
                            Transaction tx = buildTransactionFromTags(
                                    pendingTag61Value, currentValue.toString(),
                                    statementRef, currency, batch, totalParsed + skipRows + 1);

                            if (tx != null) {
                                totalParsed++;
                                if (totalParsed > skipRows) {
                                    chunkBuffer.add(tx);
                                    if (chunkBuffer.size() >= STREAM_CHUNK_SIZE) {
                                        chunkConsumer.accept(chunkBuffer, skipRows + chunkBuffer.size());
                                        chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
                                    }
                                } else {
                                    skipped++;
                                }
                            }
                            pendingTag61Value = null;
                        } else if ("61".equals(currentTag) && pendingTag61Value != null && !"86".equals(newTag)) {
                            // Previous :61: had no :86: — process it alone
                            Transaction tx = buildTransactionFromTags(
                                    pendingTag61Value, null,
                                    statementRef, currency, batch, totalParsed + skipRows + 1);
                            if (tx != null) {
                                totalParsed++;
                                if (totalParsed > skipRows) {
                                    chunkBuffer.add(tx);
                                }
                            }
                            pendingTag61Value = null;
                        }
                    }

                    currentTag = newTag;
                    currentValue = new StringBuilder(line.substring(endIdx + 1));

                    // Handle specific tags
                    switch (currentTag) {
                        case "20" -> statementRef = currentValue.toString().trim();
                        case "60F", "60M" -> currency = extractCurrencyFromBalance(currentValue.toString());
                        case "61" -> pendingTag61Value = currentValue.toString();
                    }
                } else {
                    // Continuation line (multi-line :86: tags)
                    currentValue.append(" ").append(line);
                    if ("61".equals(currentTag)) {
                        pendingTag61Value = currentValue.toString();
                    }
                }
            }

            // Process final pending :61: (with or without :86:)
            if (pendingTag61Value != null) {
                String desc = "86".equals(currentTag) ? currentValue.toString() : null;
                Transaction tx = buildTransactionFromTags(
                        pendingTag61Value, desc, statementRef, currency, batch,
                        totalParsed + skipRows + 1);
                if (tx != null) {
                    totalParsed++;
                    if (totalParsed > skipRows) {
                        chunkBuffer.add(tx);
                    }
                }
            }

            if (!chunkBuffer.isEmpty()) {
                chunkConsumer.accept(chunkBuffer, skipRows + chunkBuffer.size());
            }

            log.info("MT940 parsing complete: {} transactions, {} skipped (checkpoint)",
                    totalParsed, skipped);
            return totalParsed;

        } catch (Exception e) {
            log.error("MT940 parsing failed for batch {}: {}", batch.getId(), e.getMessage());
            throw new RuntimeException("MT940 parsing failed: " + e.getMessage(), e);
        }
    }

    // ── Private Helpers ──────────────────────────────────────────

    /**
     * Build a Transaction from :61: (statement line) + optional :86: (description).
     */
    private Transaction buildTransactionFromTags(String tag61, String tag86,
                                                  String statementRef, String currency,
                                                  ReconciliationBatch batch, int lineNumber) {
        Matcher m = TAG_61_PATTERN.matcher(tag61.trim());
        if (!m.matches()) {
            log.warn("Unparseable :61: tag at line {}: '{}'", lineNumber, tag61);
            return null;
        }

        try {
            // Parse value date (YYMMDD)
            LocalDate valueDate = LocalDate.parse(m.group(1), MT940_DATE);

            // Parse D/C indicator → sign
            String dcIndicator = m.group(3);
            boolean isDebit = "D".equals(dcIndicator) || "RC".equals(dcIndicator);

            // Parse amount (comma decimal → period)
            String amountStr = m.group(5).replace(',', '.');
            BigDecimal amount = new BigDecimal(amountStr);
            if (isDebit) amount = amount.negate();

            // Extract references
            String txTypeCode = m.group(6);
            String ownerRef = m.group(7) != null ? m.group(7).trim() : "";
            String bankRef = m.group(8) != null ? m.group(8).trim() : "";
            String txRef = !ownerRef.isEmpty() ? ownerRef
                    : !bankRef.isEmpty() ? bankRef
                    : statementRef + "-" + lineNumber;

            // Parse :86: description
            String description = tag86 != null ? tag86.trim() : "";
            String counterparty = extractCounterparty(description);

            // Store raw data for audit
            Map<String, Object> rawData = new LinkedHashMap<>();
            rawData.put("_format", "MT940");
            rawData.put("_line", lineNumber);
            rawData.put("tag61", tag61.trim());
            rawData.put("tag86", description);
            rawData.put("dcIndicator", dcIndicator);
            rawData.put("txTypeCode", txTypeCode);
            rawData.put("bankRef", bankRef);
            rawData.put("statementRef", statementRef);

            return Transaction.builder()
                    .batch(batch)
                    .sourceType("BANK")
                    .transactionRef(txRef)
                    .amount(amount)
                    .currency(currency)
                    .transactionDate(valueDate)
                    .counterparty(counterparty)
                    .description(description.isEmpty() ? null : description)
                    .matchStatus(MatchStatus.UNMATCHED)
                    .rawData(rawData)
                    .build();

        } catch (Exception e) {
            log.warn("Failed to parse MT940 :61: at line {}: {}", lineNumber, e.getMessage());
            return null;
        }
    }

    /**
     * Extract currency from :60F: Opening Balance tag.
     * Format: D/C + YYMMDD + CCY + Amount  (e.g. "C230901EUR1234,56")
     */
    private String extractCurrencyFromBalance(String balanceTag) {
        // Skip D/C (1-2 chars) + date (6 chars) = currency at position 7-9
        String cleaned = balanceTag.trim();
        if (cleaned.length() >= 10) {
            int offset = (cleaned.startsWith("RC") || cleaned.startsWith("RD")) ? 2 : 
                         (cleaned.startsWith("C") || cleaned.startsWith("D") ? 1 : 0);
            return cleaned.substring(offset + 6, offset + 9);
        }
        return "USD";
    }

    /**
     * Extract counterparty from :86: description text.
     * Simple heuristic: looks for common patterns like "NAME:" prefix.
     */
    private String extractCounterparty(String description) {
        if (description == null || description.isEmpty()) return null;

        // Many banks use structured :86: with subfields like /NAME/counterparty
        if (description.contains("/NAME/")) {
            int start = description.indexOf("/NAME/") + 6;
            int end = description.indexOf("/", start);
            if (end > start) return description.substring(start, end).trim();
            return description.substring(start).trim();
        }

        // Fallback: take first 60 characters as counterparty description
        return description.length() > 60
                ? description.substring(0, 60).trim()
                : description.trim();
    }
}
