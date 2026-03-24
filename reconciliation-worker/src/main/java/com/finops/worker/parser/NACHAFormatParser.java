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
 * NACHA ACH parser — US Automated Clearing House standard.
 *
 * <p><strong>Format:</strong> Fixed-width ASCII, exactly 94 characters per line.
 * Block size = 10 records. Uses enveloped/nested structure.
 *
 * <p><strong>Record types (position 1):</strong>
 * <ul>
 *   <li>1 — File Header</li>
 *   <li>5 — Batch Header (company name, effective date, SEC code)</li>
 *   <li>6 — Entry Detail (routing, account, amount, name, trace)</li>
 *   <li>7 — Entry Detail Addenda (additional info)</li>
 *   <li>8 — Batch Control (hash totals, entry count, dollar totals)</li>
 *   <li>9 — File Control (batch count, block count, totals)</li>
 * </ul>
 *
 * <p><strong>⚠️ CENTS TRAP:</strong> Amount field is 10 digits, right-justified,
 * unsigned, in cents. {@code 0000050000} = $500.00.
 *
 * <p><strong>Transaction code (positions 2-3 of entry detail):</strong>
 * 22 = checking credit, 27 = checking debit,
 * 32 = savings credit, 37 = savings debit
 */
@Slf4j
@Component
public class NACHAFormatParser implements FormatParser {

    private static final int STREAM_CHUNK_SIZE = 5_000;
    private static final int LINE_LENGTH = 94;
    private static final DateTimeFormatter NACHA_DATE = DateTimeFormatter.ofPattern("yyMMdd");

    @Override
    public boolean supports(String fileType) {
        return "NACHA".equalsIgnoreCase(fileType) || "ACH".equalsIgnoreCase(fileType);
    }

    @Override
    public String formatName() {
        return "NACHA ACH (US)";
    }

    @Override
    public int amountScaleFactor() {
        return 100;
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
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.US_ASCII))) {

            List<Transaction> chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
            int totalParsed = 0;
            int skipped = 0;
            int lineNumber = 0;
            String companyName = "";
            String effectiveDate = "";

            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.length() < LINE_LENGTH) continue;

                char recordType = line.charAt(0);

                switch (recordType) {
                    case '5' -> {
                        // Batch Header — extract company name and effective date
                        companyName = line.substring(4, 20).trim();
                        effectiveDate = line.substring(69, 75).trim();
                    }
                    case '6' -> {
                        // Entry Detail — transaction
                        Transaction tx = parseEntryDetail(line, companyName, effectiveDate,
                                batch, lineNumber);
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
                        // Addenda — enriches previous entry detail
                        if (!chunkBuffer.isEmpty()) {
                            Transaction lastTx = chunkBuffer.get(chunkBuffer.size() - 1);
                            String addendaInfo = line.substring(3, 83).trim();
                            String existing = lastTx.getDescription() != null
                                    ? lastTx.getDescription() : "";
                            lastTx.setDescription((existing + " " + addendaInfo).trim());
                        }
                    }
                }
            }

            if (!chunkBuffer.isEmpty()) {
                chunkConsumer.accept(chunkBuffer, skipRows + chunkBuffer.size());
            }

            log.info("NACHA parsing complete: {} transactions, {} skipped", totalParsed, skipped);
            return totalParsed;

        } catch (Exception e) {
            log.error("NACHA parsing failed for batch {}", batch.getId(), e);
            throw new RuntimeException("NACHA parsing failed: " + e.getMessage(), e);
        }
    }

    /**
     * Parse a Type 6 (Entry Detail) record.
     *
     * <p>Field positions (1-indexed):
     * <pre>
     * 1     = Record type (6)
     * 2-3   = Transaction code (22=credit, 27=debit, 32=savings credit, 37=savings debit)
     * 4-12  = Receiving DFI routing number
     * 13    = Check digit
     * 14-30 = DFI account number
     * 31-40 = Amount (cents, 10 digits, right-justified, zero-filled)
     * 41-55 = Individual ID number
     * 56-77 = Individual name
     * 78-79 = Discretionary data
     * 80    = Addenda record indicator
     * 81-94 = Trace number
     * </pre>
     */
    private Transaction parseEntryDetail(String line, String companyName, String effectiveDate,
                                          ReconciliationBatch batch, int lineNumber) {
        try {
            String txCode = line.substring(1, 3).trim();
            String routingNumber = line.substring(3, 12).trim();
            String accountNumber = line.substring(13, 30).trim();
            String amountStr = line.substring(30, 40).trim();
            String individualId = line.substring(40, 55).trim();
            String individualName = line.substring(55, 77).trim();
            String traceNumber = line.substring(80, 94).trim();

            // Parse amount in CENTS → divide by 100
            long cents = Long.parseLong(amountStr);
            BigDecimal amount = BigDecimal.valueOf(cents)
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_EVEN);

            // Determine debit/credit from transaction code
            int txCodeNum = Integer.parseInt(txCode);
            boolean isDebit = txCodeNum == 27 || txCodeNum == 37;
            if (isDebit) amount = amount.negate();

            // Parse effective entry date
            LocalDate txDate;
            try {
                txDate = LocalDate.parse(effectiveDate, NACHA_DATE);
            } catch (Exception e) {
                txDate = LocalDate.now();
            }

            Map<String, Object> rawData = new LinkedHashMap<>();
            rawData.put("_format", "NACHA");
            rawData.put("_line", lineNumber);
            rawData.put("txCode", txCode);
            rawData.put("routingNumber", routingNumber);
            rawData.put("accountNumber", accountNumber);
            rawData.put("amountCents", amountStr);
            rawData.put("traceNumber", traceNumber);
            rawData.put("companyName", companyName);

            return Transaction.builder()
                    .batch(batch)
                    .sourceType("BANK")
                    .transactionRef(traceNumber.isEmpty() ? "ACH-" + lineNumber : traceNumber)
                    .amount(amount)
                    .currency("USD")
                    .transactionDate(txDate)
                    .counterparty(individualName.isEmpty() ? null : individualName)
                    .description(companyName)
                    .matchStatus(MatchStatus.UNMATCHED)
                    .rawData(rawData)
                    .build();

        } catch (Exception e) {
            log.warn("Failed to parse NACHA entry at line {}: {}", lineNumber, e.getMessage());
            return null;
        }
    }
}
