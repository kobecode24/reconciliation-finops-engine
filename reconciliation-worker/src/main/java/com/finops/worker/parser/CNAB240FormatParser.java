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
 * CNAB 240 (FEBRABAN) parser — Brazilian banking standard.
 *
 * <p><strong>Format:</strong> Fixed-width, exactly 240 characters per line.
 * Record types determined by position 8 (1 char):
 * <ul>
 *   <li>0 — File Header</li>
 *   <li>1 — Batch Header</li>
 *   <li>3 — Detail Record (segments A, B, J, P, Q, R)</li>
 *   <li>5 — Batch Trailer</li>
 *   <li>9 — File Trailer</li>
 * </ul>
 *
 * <p><strong>Segment codes (position 14):</strong>
 * A = Payment, J = Boleto, P = Receivables, Q = Beneficiary info
 *
 * <p><strong>Amount:</strong> Positions vary by segment — always in centavos
 * (BRL cents, divide by 100).
 *
 * <p><strong>Encoding:</strong> ISO-8859-1 (Latin-1) — Brazilian Portuguese characters.
 */
@Slf4j
@Component
public class CNAB240FormatParser implements FormatParser {

    private static final int STREAM_CHUNK_SIZE = 5_000;
    private static final int LINE_LENGTH = 240;
    private static final DateTimeFormatter CNAB_DATE = DateTimeFormatter.ofPattern("ddMMyyyy");
    private static final Charset CHARSET = Charset.forName("ISO-8859-1");

    @Override
    public boolean supports(String fileType) {
        return "CNAB".equalsIgnoreCase(fileType) || "CNAB240".equalsIgnoreCase(fileType);
    }

    @Override
    public String formatName() {
        return "CNAB 240 (Brazil)";
    }

    @Override
    public int amountScaleFactor() {
        return 100;  // Amounts in centavos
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
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, CHARSET))) {

            List<Transaction> chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
            int totalParsed = 0;
            int skipped = 0;
            int lineNumber = 0;
            String currency = "BRL";

            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.length() < LINE_LENGTH) continue;

                char recordType = line.charAt(7);  // Position 8 (0-indexed = 7)

                if (recordType == '3') {  // Detail record
                    char segmentCode = line.charAt(13);  // Position 14

                    // Only parse segment A (payments) and J (boletos) — primary transaction data
                    if (segmentCode == 'A' || segmentCode == 'J') {
                        Transaction tx = parseDetailRecord(line, segmentCode, currency, batch, lineNumber);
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
                }
            }

            if (!chunkBuffer.isEmpty()) {
                chunkConsumer.accept(chunkBuffer, skipRows + chunkBuffer.size());
            }

            log.info("CNAB 240 parsing complete: {} transactions, {} skipped", totalParsed, skipped);
            return totalParsed;

        } catch (Exception e) {
            log.error("CNAB 240 parsing failed for batch {}", batch.getId(), e);
            throw new RuntimeException("CNAB 240 parsing failed: " + e.getMessage(), e);
        }
    }

    private Transaction parseDetailRecord(String line, char segmentCode, String currency,
                                           ReconciliationBatch batch, int lineNumber) {
        try {
            // Segment A: Payments
            // Positions: Amount (120-134), Date (94-101), Beneficiary name (44-73)
            // Segment J: Boletos
            // Positions: Amount (153-167), Date (145-152), Barcode (18-61)

            String amountStr;
            String dateStr;
            String counterparty;
            String txRef;

            if (segmentCode == 'A') {
                amountStr = line.substring(119, 134).trim();
                dateStr = line.substring(93, 101).trim();
                counterparty = line.substring(43, 73).trim();
                txRef = line.substring(73, 93).trim();  // Document number
            } else {  // Segment J
                amountStr = line.substring(152, 167).trim();
                dateStr = line.substring(144, 152).trim();
                counterparty = line.substring(17, 61).trim();  // Barcode / cedente
                txRef = "BOLETO-" + lineNumber;
            }

            // Parse amount in centavos → divide by 100
            long centavos = Long.parseLong(amountStr);
            BigDecimal amount = BigDecimal.valueOf(centavos)
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_EVEN);

            // Parse date (ddMMyyyy)
            LocalDate txDate;
            try {
                txDate = LocalDate.parse(dateStr, CNAB_DATE);
            } catch (Exception e) {
                txDate = LocalDate.now();
            }

            Map<String, Object> rawData = new LinkedHashMap<>();
            rawData.put("_format", "CNAB240");
            rawData.put("_line", lineNumber);
            rawData.put("segmentCode", String.valueOf(segmentCode));
            rawData.put("amountCentavos", amountStr);

            return Transaction.builder()
                    .batch(batch)
                    .sourceType("BANK")
                    .transactionRef(txRef.isEmpty() ? "CNAB-" + lineNumber : txRef)
                    .amount(amount)
                    .currency(currency)
                    .transactionDate(txDate)
                    .counterparty(counterparty.isEmpty() ? null : counterparty)
                    .matchStatus(MatchStatus.UNMATCHED)
                    .rawData(rawData)
                    .build();

        } catch (Exception e) {
            log.warn("Failed to parse CNAB 240 detail at line {}: {}", lineNumber, e.getMessage());
            return null;
        }
    }
}
