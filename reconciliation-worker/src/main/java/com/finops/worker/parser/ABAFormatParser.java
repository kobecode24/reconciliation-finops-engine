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
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.BiConsumer;

/**
 * ABA/Cemtext parser — Australian banking standard.
 *
 * <p><strong>Format:</strong> Fixed-width, exactly 120 characters per line.
 * Originated from 1970s 120-column punch cards.
 *
 * <p><strong>Record types (position 1):</strong>
 * <ul>
 *   <li>0 — Descriptive Record (file header: remitter info, date)</li>
 *   <li>1 — Detail Record (transaction: BSB, account, amount, title)</li>
 *   <li>7 — File Total Record (hash total, net total, credit/debit totals)</li>
 * </ul>
 *
 * <p><strong>⚠️ CENTS TRAP:</strong> Amounts are unsigned integers in cents
 * WITHOUT punctuation. {@code 000000050000} = $500.00, NOT $50,000.
 * Right-justified, zero-filled. Verified from ABA File Specification Jan 2025:
 * "Show in cents without punctuation."
 *
 * <p><strong>Transaction indicator (position 19):</strong>
 * 13 = externally-initiated credit, 50 = externally-initiated debit,
 * 51 = Australian Government Security Interest, 52 = Family Allowance,
 * 53 = Pay, 54 = Pension, 55 = Allotment, 56 = Dividend, 57 = Debenture
 */
@Slf4j
@Component
public class ABAFormatParser implements FormatParser {

    private static final int STREAM_CHUNK_SIZE = 5_000;
    private static final int LINE_LENGTH = 120;
    private static final DateTimeFormatter ABA_DATE = DateTimeFormatter.ofPattern("ddMMyy");

    @Override
    public boolean supports(String fileType) {
        return "ABA".equalsIgnoreCase(fileType);
    }

    @Override
    public String formatName() {
        return "ABA/Cemtext (Australia)";
    }

    @Override
    public int amountScaleFactor() {
        return 100;  // Amounts in cents
    }

    @Override
    public char decimalSeparator() {
        return '\0';  // Integer-only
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
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.US_ASCII))) {

            List<Transaction> chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
            int totalParsed = 0;
            int skipped = 0;
            int lineNumber = 0;
            String fileDate = "";

            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.length() < LINE_LENGTH) {
                    // Pad if slightly short (some generators omit trailing spaces)
                    line = String.format("%-" + LINE_LENGTH + "s", line);
                }

                char recordType = line.charAt(0);

                switch (recordType) {
                    case '0' -> {
                        // Descriptive Record — extract processing date
                        fileDate = line.substring(74, 80).trim();
                    }
                    case '1' -> {
                        // Detail Record — transaction
                        Transaction tx = parseDetailRecord(line, fileDate, batch, lineNumber);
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
                    }
                    case '7' -> {
                        // File Total Record — validation (logged, not enforced)
                        log.debug("ABA file total record at line {}", lineNumber);
                    }
                }
            }

            if (!chunkBuffer.isEmpty()) {
                chunkConsumer.accept(chunkBuffer, skipRows + chunkBuffer.size());
            }

            log.info("ABA parsing complete: {} transactions, {} skipped", totalParsed, skipped);
            return totalParsed;

        } catch (Exception e) {
            log.error("ABA parsing failed for batch {}", batch.getId(), e);
            throw new RuntimeException("ABA parsing failed: " + e.getMessage(), e);
        }
    }

    /**
     * Parse a Type 1 (Detail) record.
     *
     * <p>Field positions (1-indexed):
     * <pre>
     * 1     = Record type (1)
     * 2-8   = BSB number (xxx-xxx)
     * 9-17  = Account number
     * 18    = Indicator (space = default)
     * 19-20 = Transaction code (13=credit, 50=debit, etc.)
     * 21-30 = Amount (cents, right-justified, zero-filled, unsigned)
     * 31-62 = Title of account (beneficiary name)
     * 63-80 = Lodgement reference
     * 81-87 = Trace BSB
     * 88-96 = Trace account number
     * 97-112 = Name of remitter
     * 113-120 = Withholding tax amount
     * </pre>
     */
    private Transaction parseDetailRecord(String line, String fileDate,
                                           ReconciliationBatch batch, int lineNumber) {
        try {
            String bsb = line.substring(1, 8).trim();
            String accountNumber = line.substring(8, 17).trim();
            String txCode = line.substring(18, 20).trim();
            String amountStr = line.substring(20, 30).trim();
            String title = line.substring(30, 62).trim();
            String reference = line.substring(62, 80).trim();
            String remitter = line.substring(96, 112).trim();

            // Parse amount in CENTS → divide by 100
            long cents = Long.parseLong(amountStr);
            BigDecimal amount = BigDecimal.valueOf(cents)
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_EVEN);

            // Apply debit sign: codes 50-57 are debits
            int txCodeNum = Integer.parseInt(txCode);
            if (txCodeNum >= 50) {
                amount = amount.negate();
            }

            // Parse date
            LocalDate txDate;
            try {
                txDate = LocalDate.parse(fileDate, ABA_DATE);
            } catch (Exception e) {
                txDate = LocalDate.now();
            }

            Map<String, Object> rawData = new LinkedHashMap<>();
            rawData.put("_format", "ABA");
            rawData.put("_line", lineNumber);
            rawData.put("bsb", bsb);
            rawData.put("accountNumber", accountNumber);
            rawData.put("txCode", txCode);
            rawData.put("amountCents", amountStr);
            rawData.put("remitter", remitter);

            return Transaction.builder()
                    .batch(batch)
                    .sourceType("BANK")
                    .transactionRef(reference.isEmpty() ? "ABA-" + lineNumber : reference)
                    .amount(amount)
                    .currency("AUD")
                    .transactionDate(txDate)
                    .counterparty(title.isEmpty() ? null : title)
                    .description(remitter.isEmpty() ? null : remitter)
                    .matchStatus(MatchStatus.UNMATCHED)
                    .rawData(rawData)
                    .build();

        } catch (Exception e) {
            log.warn("Failed to parse ABA detail at line {}: {}", lineNumber, e.getMessage());
            return null;
        }
    }
}
