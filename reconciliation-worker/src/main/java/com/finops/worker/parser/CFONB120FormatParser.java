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
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.BiConsumer;

/**
 * CFONB 120 parser — French banking standard (also Morocco, Francophone Africa).
 *
 * <p><strong>Format:</strong> Fixed-width, exactly 120 characters per line.
 * Used by French banks (BNP Paribas, Société Générale, Crédit Agricole, etc.)
 *
 * <p><strong>Record types (positions 1-2):</strong>
 * <ul>
 *   <li>01 — Old balance (début de période)</li>
 *   <li>04 — Transaction (mouvement)</li>
 *   <li>05 — Additional info (complément)</li>
 *   <li>07 — New balance (fin de période)</li>
 * </ul>
 *
 * <p><strong>Amount:</strong> Positions 91-104 (14 chars), last char encodes sign:
 * {A-I} = positive (1-9), {J-R} = negative (1-9), { = +0, } = -0.
 * The sign-encoding uses EBCDIC zoned decimal convention.
 *
 * <p><strong>Encoding:</strong> ISO-8859-1 (Latin-1) or ISO-8859-15 (Latin-9)
 */
@Slf4j
@Component
public class CFONB120FormatParser implements FormatParser {

    private static final int STREAM_CHUNK_SIZE = 5_000;
    private static final int LINE_LENGTH = 120;
    private static final DateTimeFormatter CFONB_DATE = DateTimeFormatter.ofPattern("ddMMyy");
    private static final Charset CHARSET = Charset.forName("ISO-8859-1");

    @Override
    public boolean supports(String fileType) {
        return "CFONB120".equalsIgnoreCase(fileType) || "CFONB".equalsIgnoreCase(fileType);
    }

    @Override
    public String formatName() {
        return "CFONB 120 (France)";
    }

    @Override
    public int amountScaleFactor() {
        return 100;  // Amounts in centimes
    }

    @Override
    public char decimalSeparator() {
        return '\0';
    }

    @Override
    public List<Transaction> parse(InputStream input, ReconciliationBatch batch, int skipRows) {
        List<Transaction> all = new ArrayList<>();
        streamAndPersist(input, batch, skipRows, (chunk, offset) -> all.addAll(chunk));
        return all;
    }

    @Override
    public int streamAndPersist(InputStream input, ReconciliationBatch batch, int skipRows,
                                BiConsumer<List<Transaction>, Integer> chunkConsumer) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, CHARSET))) {

            List<Transaction> chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
            int totalParsed = 0;
            int skipped = 0;
            int lineNumber = 0;
            String currency = "EUR";

            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.length() < LINE_LENGTH) continue;

                String recordType = line.substring(0, 2);

                if ("04".equals(recordType)) {
                    Transaction tx = parseMovementRecord(line, currency, batch, lineNumber);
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
                } else if ("05".equals(recordType)) {
                    // Additional info — enrich previous transaction
                    if (!chunkBuffer.isEmpty()) {
                        Transaction lastTx = chunkBuffer.get(chunkBuffer.size() - 1);
                        String additionalInfo = line.substring(48, 118).trim();
                        String existing = lastTx.getDescription() != null
                                ? lastTx.getDescription() : "";
                        lastTx.setDescription((existing + " " + additionalInfo).trim());
                    }
                }
            }

            if (!chunkBuffer.isEmpty()) {
                chunkConsumer.accept(chunkBuffer, skipRows + chunkBuffer.size());
            }

            log.info("CFONB 120 parsing complete: {} transactions, {} skipped", totalParsed, skipped);
            return totalParsed;

        } catch (Exception e) {
            log.error("CFONB 120 parsing failed for batch {}", batch.getId(), e);
            throw new RuntimeException("CFONB 120 parsing failed: " + e.getMessage(), e);
        }
    }

    /**
     * Parse a type 04 (Movement/Transaction) record.
     *
     * <p>Positions (1-indexed):
     * <pre>
     * 1-2   = Record code (04)
     * 3-6   = Bank code
     * 7-11  = Internal operation code
     * 12-18 = Operation date (ddMMyy)
     * 19-20 = Reject code
     * 21-24 = Branch code (guichet)
     * 25-35 = Account number
     * 36-37 = Operation code (Banque de France)
     * 38-40 = Value date day
     * 41-48 = Reference
     * 49-79 = Label (libellé)
     * 80-81 = Value date month-year (MMYY) — combined with day
     * 82-86 = Value date MMYY (partial)
     * 91-104 = Amount (13 digits + sign char)
     * 105-120 = Not used / free
     * </pre>
     */
    private Transaction parseMovementRecord(String line, String currency,
                                             ReconciliationBatch batch, int lineNumber) {
        try {
            String dateStr = line.substring(11, 17).trim();  // Operation date ddMMyy
            String reference = line.substring(40, 48).trim();
            String label = line.substring(48, 79).trim();
            String amountField = line.substring(90, 104).trim();

            // Parse amount with EBCDIC zoned decimal sign encoding
            BigDecimal amount = parseZonedDecimalAmount(amountField);

            // Parse date
            LocalDate txDate;
            try {
                txDate = LocalDate.parse(dateStr, CFONB_DATE);
            } catch (Exception e) {
                txDate = LocalDate.now();
            }

            Map<String, Object> rawData = new LinkedHashMap<>();
            rawData.put("_format", "CFONB120");
            rawData.put("_line", lineNumber);
            rawData.put("amountRaw", amountField);
            rawData.put("operationCode", line.substring(35, 37).trim());

            return Transaction.builder()
                    .batch(batch)
                    .sourceType("BANK")
                    .transactionRef(reference.isEmpty() ? "CFONB-" + lineNumber : reference)
                    .amount(amount)
                    .currency(currency)
                    .transactionDate(txDate)
                    .counterparty(null)
                    .description(label.isEmpty() ? null : label)
                    .matchStatus(MatchStatus.UNMATCHED)
                    .rawData(rawData)
                    .build();

        } catch (Exception e) {
            log.warn("Failed to parse CFONB 120 movement at line {}: {}", lineNumber, e.getMessage());
            return null;
        }
    }

    /**
     * Parse EBCDIC zoned decimal amount.
     * Last character encodes sign:
     * {A-I} = positive (1-9), {J-R} = negative (1-9),
     * { = +0, } = -0
     */
    private BigDecimal parseZonedDecimalAmount(String amountField) {
        if (amountField == null || amountField.isEmpty()) return BigDecimal.ZERO;

        char lastChar = amountField.charAt(amountField.length() - 1);
        String numericPart = amountField.substring(0, amountField.length() - 1);
        boolean negative = false;
        int lastDigit;

        if (lastChar >= 'A' && lastChar <= 'I') {
            lastDigit = lastChar - 'A' + 1;
        } else if (lastChar >= 'J' && lastChar <= 'R') {
            lastDigit = lastChar - 'J' + 1;
            negative = true;
        } else if (lastChar == '{') {
            lastDigit = 0;
        } else if (lastChar == '}') {
            lastDigit = 0;
            negative = true;
        } else if (Character.isDigit(lastChar)) {
            // Plain digit (some implementations don't use zoned encoding)
            lastDigit = lastChar - '0';
        } else {
            lastDigit = 0;
        }

        long centimes = Long.parseLong(numericPart.trim()) * 10 + lastDigit;
        BigDecimal amount = BigDecimal.valueOf(centimes)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_EVEN);

        return negative ? amount.negate() : amount;
    }
}
