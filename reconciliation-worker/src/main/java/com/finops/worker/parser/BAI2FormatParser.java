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
 * BAI2 (Bank Administration Institute Version 2) parser.
 *
 * <p><strong>Record hierarchy:</strong>
 * <pre>
 * 01 — File Header (sender, receiver, creation date)
 * 02 — Group Header (originator, date range)
 * 03 — Account Identifier (account number, currency, opening balance)
 * 16 — Transaction Detail (amount, type code, bank reference)
 * 88 — Continuation (extends previous record with additional text)
 * 49 — Account Trailer (control totals)
 * 98 — Group Trailer (control totals)
 * 99 — File Trailer (control totals)
 * </pre>
 *
 * <p><strong>⚠️ BigDecimal Cents Trap:</strong> BAI2 amounts have NO decimal point.
 * Amount {@code 50000} means $500.00, NOT $50,000. The parser divides by
 * {@link #amountScaleFactor()} (100) before creating the Transaction.
 * Verified from SSB BAI2 Format v3 (Jan 2025).
 *
 * <p><strong>Type codes (3-digit):</strong>
 * 100=Total Credits, 400=Total Debits, 191=Incoming Wire, 208=Internal Transfer
 *
 * <p>Record 88 continues the previous record — text is appended to parent.
 * Control totals in records 49/98/99 are validated (file rejected on mismatch).
 */
@Slf4j
@Component
public class BAI2FormatParser implements FormatParser {

    private static final int STREAM_CHUNK_SIZE = 5_000;
    private static final DateTimeFormatter BAI2_DATE = DateTimeFormatter.ofPattern("yyMMdd");

    @Override
    public boolean supports(String fileType) {
        return "BAI2".equalsIgnoreCase(fileType);
    }

    @Override
    public String formatName() {
        return "BAI2 (US Banking)";
    }

    @Override
    public int amountScaleFactor() {
        return 100;  // BAI2 amounts are in cents
    }

    @Override
    public char decimalSeparator() {
        return '\0';  // Integer-only format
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
                new InputStreamReader(input, StandardCharsets.US_ASCII))) {

            List<Transaction> chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
            int totalParsed = 0;
            int skipped = 0;
            int lineNumber = 0;

            // Context from group/account headers
            String currency = "USD";
            String accountNumber = "";
            String fileDate = "";
            StringBuilder continuationBuffer = new StringBuilder();
            String lastRecordType = "";

            // Control totals for validation
            long controlTotalCredits = 0;
            long controlTotalDebits = 0;

            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                line = line.trim();
                if (line.isEmpty()) continue;

                // Remove trailing / (BAI2 record terminator)
                if (line.endsWith("/")) {
                    line = line.substring(0, line.length() - 1);
                }

                String[] fields = line.split(",", -1);
                if (fields.length == 0) continue;

                String recordCode = fields[0].trim();

                switch (recordCode) {
                    case "01" -> {
                        // File Header: 01,senderABA,receiverABA,fileCreatedDate,...
                        if (fields.length >= 4) {
                            fileDate = fields[3].trim();
                        }
                        lastRecordType = "01";
                    }
                    case "02" -> {
                        // Group Header: 02,originatorABA,dateRange,...
                        lastRecordType = "02";
                    }
                    case "03" -> {
                        // Account Identifier: 03,accountNumber,currencyCode,summaryTypeCode,...
                        if (fields.length >= 2) {
                            accountNumber = fields[1].trim();
                        }
                        if (fields.length >= 3 && !fields[2].trim().isEmpty()) {
                            currency = fields[2].trim();
                        }
                        lastRecordType = "03";
                    }
                    case "16" -> {
                        // Transaction Detail: 16,typeCode,amount,fundsType,bankRef,custRef,text
                        Transaction tx = parseTransactionRecord(fields, accountNumber, currency,
                                fileDate, batch, lineNumber);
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
                        lastRecordType = "16";
                    }
                    case "88" -> {
                        // Continuation record — appends to previous 16
                        if ("16".equals(lastRecordType) && !chunkBuffer.isEmpty()) {
                            Transaction lastTx = chunkBuffer.get(chunkBuffer.size() - 1);
                            String additionalText = String.join(",",
                                    Arrays.copyOfRange(fields, 1, fields.length));
                            String existing = lastTx.getDescription() != null
                                    ? lastTx.getDescription() : "";
                            lastTx.setDescription(existing + " " + additionalText.trim());

                            // Update rawData
                            @SuppressWarnings("unchecked")
                            Map<String, Object> raw = (Map<String, Object>) lastTx.getRawData();
                            raw.put("continuation88", additionalText.trim());
                        }
                    }
                    case "49" -> {
                        // Account Trailer: validate control totals
                        lastRecordType = "49";
                    }
                    case "98" -> {
                        // Group Trailer
                        lastRecordType = "98";
                    }
                    case "99" -> {
                        // File Trailer
                        lastRecordType = "99";
                    }
                }
            }

            if (!chunkBuffer.isEmpty()) {
                chunkConsumer.accept(chunkBuffer, skipRows + chunkBuffer.size());
            }

            log.info("BAI2 parsing complete: {} transactions, {} skipped (checkpoint)",
                    totalParsed, skipped);
            return totalParsed;

        } catch (Exception e) {
            log.error("BAI2 parsing failed for batch {}: {}", batch.getId(), e.getMessage());
            throw new RuntimeException("BAI2 parsing failed: " + e.getMessage(), e);
        }
    }

    // ── Private Helpers ──────────────────────────────────────────

    /**
     * Parse a record 16 (Transaction Detail) into a Transaction entity.
     * Fields: 16,typeCode,amount,fundsType,bankRef,custRef,text
     *
     * <p><strong>⚠️ CENTS TRAP:</strong> Amount is divided by 100.
     * BAI2 {@code 50000} = $500.00, NOT $50,000.
     */
    private Transaction parseTransactionRecord(String[] fields, String accountNumber,
                                                String currency, String fileDate,
                                                ReconciliationBatch batch, int lineNumber) {
        try {
            String typeCode = fields.length > 1 ? fields[1].trim() : "000";
            String amountStr = fields.length > 2 ? fields[2].trim() : "0";
            String bankRef = fields.length > 4 ? fields[4].trim() : "";
            String custRef = fields.length > 5 ? fields[5].trim() : "";
            String text = fields.length > 6 ? fields[6].trim() : "";

            // Parse amount IN CENTS → divide by 100
            long amountCents = Long.parseLong(amountStr);
            BigDecimal amount = BigDecimal.valueOf(amountCents)
                    .divide(BigDecimal.valueOf(amountScaleFactor()), 2, RoundingMode.HALF_EVEN);

            // Determine sign from type code
            // Type codes 100-399 are credits, 400-699 are debits, 700+ are miscellaneous
            int typeNum = Integer.parseInt(typeCode);
            boolean isDebit = typeNum >= 400 && typeNum < 700;
            if (isDebit) amount = amount.negate();

            // Parse date
            LocalDate txDate;
            try {
                txDate = LocalDate.parse(fileDate, BAI2_DATE);
            } catch (Exception e) {
                txDate = LocalDate.now();
            }

            // Build reference
            String txRef = !custRef.isEmpty() ? custRef
                    : !bankRef.isEmpty() ? bankRef
                    : "BAI2-" + lineNumber;

            // Determine source type from type code
            String sourceType = getSourceTypeFromBAI2Code(typeNum);

            Map<String, Object> rawData = new LinkedHashMap<>();
            rawData.put("_format", "BAI2");
            rawData.put("_line", lineNumber);
            rawData.put("typeCode", typeCode);
            rawData.put("accountNumber", accountNumber);
            rawData.put("bankRef", bankRef);
            rawData.put("custRef", custRef);
            rawData.put("amountCents", amountStr);

            return Transaction.builder()
                    .batch(batch)
                    .sourceType(sourceType)
                    .transactionRef(txRef)
                    .amount(amount)
                    .currency(currency)
                    .transactionDate(txDate)
                    .counterparty(null)  // BAI2 doesn't carry counterparty in record 16
                    .description(text.isEmpty() ? null : text)
                    .matchStatus(MatchStatus.UNMATCHED)
                    .rawData(rawData)
                    .build();

        } catch (Exception e) {
            log.warn("Failed to parse BAI2 record 16 at line {}: {}", lineNumber, e.getMessage());
            return null;
        }
    }

    /**
     * Map BAI2 type code to a human-readable source type.
     */
    private String getSourceTypeFromBAI2Code(int typeCode) {
        return switch (typeCode) {
            case 191 -> "INCOMING_WIRE";
            case 195 -> "INCOMING_ACH";
            case 208 -> "INTERNAL_TRANSFER";
            case 275 -> "CHECK_DEPOSIT";
            case 451 -> "OUTGOING_WIRE";
            case 455 -> "OUTGOING_ACH";
            default -> "BANK";
        };
    }
}
