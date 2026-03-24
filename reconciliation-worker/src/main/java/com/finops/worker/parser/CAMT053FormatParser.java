package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.BiConsumer;

/**
 * ISO 20022 CAMT.053 (BankToCustomerStatement) parser using <strong>StAX streaming</strong>.
 *
 * <p><strong>⚠️ JAXB is FORBIDDEN:</strong> JAXB ({@code jakarta.xml.bind}) uses
 * DOM-style unmarshalling that loads the <strong>entire</strong> XML tree into memory.
 * A 100MB CAMT.053 file would consume ~300MB+ heap. StAX processes element-by-element,
 * never loading more than the current {@code <Ntry>} element into memory.
 *
 * <p><strong>XML path mapping:</strong>
 * <pre>
 * Document
 *  └── BkToCstmrStmt
 *       ├── GrpHdr → MsgId
 *       └── Stmt (repeating)
 *            ├── Acct → Id → IBAN
 *            ├── Bal → Tp → CdOrPrtry → Cd (OPBD/CLBD) + Amt + CdtDbtInd
 *            └── Ntry (repeating) — per-transaction
 *                 ├── Amt + Ccy (amount + currency)
 *                 ├── CdtDbtInd (DBIT / CRDT)
 *                 ├── ValDt → Dt (value date)
 *                 ├── BookgDt → Dt (booking date)
 *                 ├── NtryRef (entry reference → transactionRef)
 *                 └── NtryDtls → TxDtls
 *                      ├── Refs → EndToEndId (E2E ID for matching!)
 *                      └── RmtInf → Ustrd (remittance info → description)
 * </pre>
 *
 * <p><strong>XXE Prevention:</strong> External entities and DTD processing are
 * explicitly disabled per OWASP guidelines.
 *
 * <p>Verified from ISO 20022 message definitions (camt.053.001.13, Feb 2025)
 * and Goldman Sachs CAMT.053 sample documentation.
 */
@Slf4j
@Component
public class CAMT053FormatParser implements FormatParser {

    private static final int STREAM_CHUNK_SIZE = 5_000;

    @Override
    public boolean supports(String fileType) {
        return "CAMT053".equalsIgnoreCase(fileType);
    }

    @Override
    public String formatName() {
        return "ISO 20022 CAMT.053";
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
        try {
            // ── StAX factory with XXE prevention ────────────────────
            XMLInputFactory factory = XMLInputFactory.newInstance();
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);

            XMLStreamReader reader = factory.createXMLStreamReader(input);

            List<Transaction> chunkBuffer = new ArrayList<>(STREAM_CHUNK_SIZE);
            int totalParsed = 0;
            int skipped = 0;

            // State machine for tracking current element path
            Deque<String> elementStack = new ArrayDeque<>();
            NtryContext currentNtry = null;
            String accountIBAN = "";

            while (reader.hasNext()) {
                int event = reader.next();

                switch (event) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        String localName = reader.getLocalName();
                        elementStack.push(localName);

                        if ("Ntry".equals(localName)) {
                            // Start a new transaction entry
                            currentNtry = new NtryContext();
                        }

                        // Extract currency from Amt element's Ccy attribute
                        if ("Amt".equals(localName) && currentNtry != null) {
                            String ccy = reader.getAttributeValue(null, "Ccy");
                            if (ccy != null) {
                                currentNtry.currency = ccy;
                            }
                        }
                    }

                    case XMLStreamConstants.CHARACTERS -> {
                        if (currentNtry == null && elementStack.isEmpty()) continue;

                        String text = reader.getText().trim();
                        if (text.isEmpty()) continue;

                        String current = elementStack.peek();
                        if (current == null) continue;

                        // Inside an <Ntry> context
                        if (currentNtry != null) {
                            switch (current) {
                                case "Amt" -> currentNtry.amount = text;
                                case "CdtDbtInd" -> currentNtry.cdtDbtInd = text;
                                case "NtryRef" -> currentNtry.entryRef = text;
                                case "Dt" -> {
                                    // Could be ValDt/Dt or BookgDt/Dt
                                    if (elementStack.contains("ValDt")) {
                                        currentNtry.valueDate = text;
                                    } else if (elementStack.contains("BookgDt")) {
                                        currentNtry.bookingDate = text;
                                    }
                                }
                                case "EndToEndId" -> currentNtry.endToEndId = text;
                                case "Ustrd" -> currentNtry.remittanceInfo = text;
                                case "Nm" -> {
                                    // Could be Cdtr/Nm or Dbtr/Nm (counterparty name)
                                    if (elementStack.contains("Cdtr") || elementStack.contains("Dbtr")) {
                                        currentNtry.counterpartyName = text;
                                    }
                                }
                            }
                        } else {
                            // Outside <Ntry> — capture account IBAN
                            if ("IBAN".equals(current) && elementStack.contains("Acct")) {
                                accountIBAN = text;
                            }
                        }
                    }

                    case XMLStreamConstants.END_ELEMENT -> {
                        String localName = reader.getLocalName();

                        if ("Ntry".equals(localName) && currentNtry != null) {
                            // Finalize and emit the transaction
                            Transaction tx = buildTransaction(currentNtry, accountIBAN,
                                    batch, totalParsed + skipRows + 1);
                            currentNtry = null;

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

                        if (!elementStack.isEmpty()) {
                            elementStack.pop();
                        }
                    }
                }
            }

            reader.close();

            if (!chunkBuffer.isEmpty()) {
                chunkConsumer.accept(chunkBuffer, skipRows + chunkBuffer.size());
            }

            log.info("CAMT.053 parsing complete: {} transactions, {} skipped (checkpoint)",
                    totalParsed, skipped);
            return totalParsed;

        } catch (Exception e) {
            log.error("CAMT.053 parsing failed for batch {}: {}", batch.getId(), e.getMessage());
            throw new RuntimeException("CAMT.053 parsing failed: " + e.getMessage(), e);
        }
    }

    // ── Private Helpers ──────────────────────────────────────────

    /**
     * Build a Transaction from the accumulated CAMT.053 <Ntry> context.
     */
    private Transaction buildTransaction(NtryContext ctx, String accountIBAN,
                                          ReconciliationBatch batch, int lineNumber) {
        try {
            // Parse amount (CAMT.053 uses proper decimal — no scaling needed)
            BigDecimal amount = ctx.amount != null
                    ? new BigDecimal(ctx.amount) : BigDecimal.ZERO;

            // Apply debit/credit sign
            if ("DBIT".equals(ctx.cdtDbtInd)) {
                amount = amount.negate();
            }

            // Parse date (ValDt takes precedence, fallback to BookgDt)
            String dateStr = ctx.valueDate != null ? ctx.valueDate : ctx.bookingDate;
            LocalDate txDate = dateStr != null ? LocalDate.parse(dateStr) : LocalDate.now();

            // Build reference — EndToEndId is the most useful for reconciliation
            String txRef = ctx.endToEndId != null ? ctx.endToEndId
                    : ctx.entryRef != null ? ctx.entryRef
                    : "CAMT-" + lineNumber;

            String currency = ctx.currency != null ? ctx.currency : "EUR";

            Map<String, Object> rawData = new LinkedHashMap<>();
            rawData.put("_format", "CAMT053");
            rawData.put("_line", lineNumber);
            rawData.put("entryRef", ctx.entryRef);
            rawData.put("endToEndId", ctx.endToEndId);
            rawData.put("cdtDbtInd", ctx.cdtDbtInd);
            rawData.put("accountIBAN", accountIBAN);
            rawData.put("valueDate", ctx.valueDate);
            rawData.put("bookingDate", ctx.bookingDate);

            return Transaction.builder()
                    .batch(batch)
                    .sourceType("BANK")
                    .transactionRef(txRef)
                    .amount(amount)
                    .currency(currency)
                    .transactionDate(txDate)
                    .counterparty(ctx.counterpartyName)
                    .description(ctx.remittanceInfo)
                    .matchStatus(MatchStatus.UNMATCHED)
                    .rawData(rawData)
                    .build();

        } catch (Exception e) {
            log.warn("Failed to build CAMT.053 transaction at entry {}: {}", lineNumber, e.getMessage());
            return null;
        }
    }

    /**
     * Mutable context for accumulating <Ntry> element data during StAX parsing.
     */
    private static class NtryContext {
        String amount;
        String currency;
        String cdtDbtInd;       // CRDT or DBIT
        String entryRef;         // NtryRef
        String valueDate;        // ValDt/Dt
        String bookingDate;      // BookgDt/Dt
        String endToEndId;       // Refs/EndToEndId — critical for reconciliation matching
        String remittanceInfo;   // RmtInf/Ustrd
        String counterpartyName; // Cdtr/Nm or Dbtr/Nm
    }
}
