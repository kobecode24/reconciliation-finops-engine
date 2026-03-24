package com.finops.worker.testutil;

import java.io.BufferedWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Synthetic data generator for creating realistic CSV test files.
 *
 * <p>Generates transaction data with configurable complexity:
 * <ul>
 *   <li><b>Simple mode (default):</b> 1:1 BANK↔ERP pairs with configurable match rate</li>
 *   <li><b>Topology mode:</b> 1:Many aggregation, settlement delays, text degradation, processing fees</li>
 * </ul>
 *
 * <h3>Performance</h3>
 * Uses {@link StringBuilder} instead of {@link String#format} to avoid GC pressure.
 * At 50M rows, String.format() creates hundreds of millions of short-lived objects
 * in Eden space. StringBuilder reuses a single buffer with setLength(0) per row.
 *
 * <h3>Usage (CLI):</h3>
 * <pre>
 *   java SyntheticDataGenerator 10000 0.85 /tmp/test-data.csv
 *   java SyntheticDataGenerator 10000 0.85 /tmp/test-data.csv --topology
 * </pre>
 *
 * <h3>Usage (programmatic):</h3>
 * <pre>
 *   SyntheticDataGenerator.generate(Path.of("test.csv"), 1000, 0.90);
 *   SyntheticDataGenerator.generateWithTopology(Path.of("test.csv"), 1000, 0.70);
 * </pre>
 */
public class SyntheticDataGenerator {

    private static final String[] COUNTERPARTIES = {
            "ACME Corp", "Globex Inc", "Soylent Corp", "Initech",
            "Umbrella Corp", "Cyberdyne Systems", "Stark Industries",
            "Wayne Enterprises", "Oscorp", "Pied Piper"
    };

    private static final String[] CURRENCIES = {"USD", "EUR", "GBP", "MAD", "JPY"};

    private static final String CSV_HEADER =
            "transaction_ref,source_type,amount,currency,transaction_date,counterparty,description";

    // ── Simple Mode: 1:1 BANK↔ERP Pairs ──────────────────────────────

    /**
     * Generates a synthetic CSV file with 1:1 BANK↔ERP transaction pairs.
     * Uses StringBuilder for zero-allocation row formatting.
     *
     * @param outputPath path for the output CSV file
     * @param rowCount   total number of rows to generate
     * @param matchRate  percentage of BANK transactions that get a matching ERP row (0.0 - 1.0)
     * @return the output path
     */
    public static Path generate(Path outputPath, int rowCount, double matchRate) throws IOException {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        LocalDate baseDate = LocalDate.of(2026, 1, 1);
        StringBuilder sb = new StringBuilder(256);

        try (BufferedWriter writer = Files.newBufferedWriter(outputPath)) {
            writer.write(CSV_HEADER);
            writer.newLine();

            int written = 0;
            while (written < rowCount) {
                String ref = generateRef(rng);
                BigDecimal amount = randomAmount(rng);
                String currency = CURRENCIES[rng.nextInt(CURRENCIES.length)];
                LocalDate date = baseDate.plusDays(rng.nextInt(90));
                String counterparty = COUNTERPARTIES[rng.nextInt(COUNTERPARTIES.length)];

                // Write BANK row (StringBuilder — no GC pressure from String.format)
                sb.setLength(0);
                sb.append(ref).append(",BANK,")
                  .append(amount).append(',').append(currency).append(',')
                  .append(date).append(',').append(counterparty)
                  .append(",Bank statement import");
                writer.write(sb.toString());
                writer.newLine();
                written++;

                if (written >= rowCount) break;

                // Conditionally write matching or unmatched ERP row
                sb.setLength(0);
                if (rng.nextDouble() < matchRate) {
                    sb.append(ref).append("-ERP,ERP,")
                      .append(amount).append(',').append(currency).append(',')
                      .append(date).append(',').append(counterparty)
                      .append(",ERP ledger entry");
                } else {
                    sb.append(generateRef(rng)).append(",ERP,")
                      .append(randomAmount(rng)).append(',').append(currency).append(',')
                      .append(baseDate.plusDays(rng.nextInt(90))).append(',').append(counterparty)
                      .append(",ERP unmatched entry");
                }
                writer.write(sb.toString());
                writer.newLine();
                written++;
            }
        }

        return outputPath;
    }

    // ── Topology Mode: Real-World Financial Anomalies ────────────────

    /**
     * Generates synthetic data with real-world financial topology:
     * <ul>
     *   <li><b>1:Many Aggregation:</b> N ERP invoices → 1 bank settlement (sum - fee)</li>
     *   <li><b>Settlement Delay:</b> Bank date = ERP date + 1-3 business days (skip weekends)</li>
     *   <li><b>Text Degradation:</b> Counterparty names truncated/fuzzed (drop vowels, add routing codes)</li>
     *   <li><b>Processing Fees:</b> Bank amount = ERP amount × (1 - interchange rate)</li>
     * </ul>
     *
     * @param outputPath path for the output CSV file
     * @param rowCount   approximate total rows (actual may vary due to aggregation groups)
     * @param matchRate  percentage of groups that are matchable (0.0 - 1.0)
     * @return the output path
     */
    public static Path generateWithTopology(Path outputPath, int rowCount, double matchRate) throws IOException {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        LocalDate baseDate = LocalDate.of(2026, 1, 1);
        StringBuilder sb = new StringBuilder(256);

        try (BufferedWriter writer = Files.newBufferedWriter(outputPath)) {
            writer.write(CSV_HEADER);
            writer.newLine();

            int written = 0;
            while (written < rowCount) {
                // Decide topology type for this group
                int topologyType = rng.nextInt(4); // 0=simple, 1=aggregation, 2=delay, 3=degradation

                switch (topologyType) {
                    case 0 -> written += writeSimplePair(writer, sb, rng, baseDate, matchRate);
                    case 1 -> written += writeAggregationGroup(writer, sb, rng, baseDate, matchRate);
                    case 2 -> written += writeSettlementDelayPair(writer, sb, rng, baseDate, matchRate);
                    case 3 -> written += writeDegradedPair(writer, sb, rng, baseDate, matchRate);
                }
            }
        }

        return outputPath;
    }

    // ── Topology Writers ─────────────────────────────────────────────

    /**
     * Simple 1:1 pair (backward compatible with basic matching).
     */
    private static int writeSimplePair(BufferedWriter writer, StringBuilder sb,
                                        ThreadLocalRandom rng, LocalDate baseDate,
                                        double matchRate) throws IOException {
        String ref = generateRef(rng);
        BigDecimal amount = randomAmount(rng);
        String currency = CURRENCIES[rng.nextInt(CURRENCIES.length)];
        LocalDate date = baseDate.plusDays(rng.nextInt(90));
        String counterparty = COUNTERPARTIES[rng.nextInt(COUNTERPARTIES.length)];

        writeRow(writer, sb, ref, "BANK", amount, currency, date, counterparty, "Bank statement import");

        if (rng.nextDouble() < matchRate) {
            writeRow(writer, sb, ref + "-ERP", "ERP", amount, currency, date, counterparty, "ERP ledger entry");
        } else {
            writeRow(writer, sb, generateRef(rng), "ERP", randomAmount(rng), currency,
                    baseDate.plusDays(rng.nextInt(90)), counterparty, "ERP unmatched entry");
        }
        return 2;
    }

    /**
     * 1:Many Aggregation — N ERP invoices settle into 1 bank payment (sum minus processing fee).
     * Tests subset-sum matching algorithms.
     *
     * Example: 3 invoices ($100 + $250 + $50) → 1 settlement ($390.25 after 2.5% fee)
     */
    private static int writeAggregationGroup(BufferedWriter writer, StringBuilder sb,
                                              ThreadLocalRandom rng, LocalDate baseDate,
                                              double matchRate) throws IOException {
        int invoiceCount = rng.nextInt(2, 6); // 2-5 invoices per settlement
        String groupRef = generateRef(rng);
        String currency = CURRENCIES[rng.nextInt(CURRENCIES.length)];
        LocalDate erpDate = baseDate.plusDays(rng.nextInt(90));
        String counterparty = COUNTERPARTIES[rng.nextInt(COUNTERPARTIES.length)];

        // Write N ERP invoice rows
        BigDecimal totalAmount = BigDecimal.ZERO;
        List<BigDecimal> invoiceAmounts = new ArrayList<>();
        for (int i = 0; i < invoiceCount; i++) {
            BigDecimal amt = randomAmount(rng);
            invoiceAmounts.add(amt);
            totalAmount = totalAmount.add(amt);

            writeRow(writer, sb, groupRef + "-INV" + (i + 1), "ERP", amt, currency,
                    erpDate, counterparty, "Invoice " + (i + 1) + " of " + invoiceCount);
        }

        // Write 1 BANK settlement row (sum minus interchange fee)
        if (rng.nextDouble() < matchRate) {
            BigDecimal feeRate = BigDecimal.valueOf(rng.nextDouble() * 0.03 + 0.01)
                    .setScale(4, RoundingMode.HALF_UP); // 1-4% fee
            BigDecimal settlementAmount = totalAmount.multiply(BigDecimal.ONE.subtract(feeRate))
                    .setScale(4, RoundingMode.HALF_UP);
            LocalDate bankDate = addBusinessDays(erpDate, rng.nextInt(1, 4));

            writeRow(writer, sb, groupRef + "-STTL", "BANK", settlementAmount, currency,
                    bankDate, degradeText(counterparty, rng),
                    "Settlement: " + invoiceCount + " invoices, fee=" + feeRate);
        } else {
            writeRow(writer, sb, generateRef(rng), "BANK", randomAmount(rng), currency,
                    baseDate.plusDays(rng.nextInt(90)), counterparty, "Unmatched bank deposit");
        }

        return invoiceCount + 1;
    }

    /**
     * Settlement Delay — Bank date = ERP date + 1-3 business days (skip weekends).
     * Tests window-based date matching queries.
     */
    private static int writeSettlementDelayPair(BufferedWriter writer, StringBuilder sb,
                                                  ThreadLocalRandom rng, LocalDate baseDate,
                                                  double matchRate) throws IOException {
        String ref = generateRef(rng);
        BigDecimal amount = randomAmount(rng);
        String currency = CURRENCIES[rng.nextInt(CURRENCIES.length)];
        LocalDate erpDate = baseDate.plusDays(rng.nextInt(90));
        String counterparty = COUNTERPARTIES[rng.nextInt(COUNTERPARTIES.length)];

        // ERP row with original date
        writeRow(writer, sb, ref + "-ERP", "ERP", amount, currency, erpDate, counterparty,
                "ERP entry (original date)");

        if (rng.nextDouble() < matchRate) {
            // Bank row with settlement delay (1-3 business days, skip weekends)
            LocalDate bankDate = addBusinessDays(erpDate, rng.nextInt(1, 4));
            writeRow(writer, sb, ref, "BANK", amount, currency, bankDate, counterparty,
                    "Bank settlement (delayed " + erpDate.until(bankDate).getDays() + " days)");
        } else {
            writeRow(writer, sb, generateRef(rng), "BANK", randomAmount(rng), currency,
                    baseDate.plusDays(rng.nextInt(90)), counterparty, "Unmatched bank entry");
        }
        return 2;
    }

    /**
     * Text Degradation — Counterparty names are fuzzed to test Levenshtein/trigram matching.
     * Applies: vowel dropping, truncation at 35 chars, routing code appending.
     *
     * Example: "ACME Corp" → "ACM CRP/RTG-0042"
     */
    private static int writeDegradedPair(BufferedWriter writer, StringBuilder sb,
                                          ThreadLocalRandom rng, LocalDate baseDate,
                                          double matchRate) throws IOException {
        String ref = generateRef(rng);
        BigDecimal amount = randomAmount(rng);
        String currency = CURRENCIES[rng.nextInt(CURRENCIES.length)];
        LocalDate date = baseDate.plusDays(rng.nextInt(90));
        String counterparty = COUNTERPARTIES[rng.nextInt(COUNTERPARTIES.length)];

        // ERP row with clean counterparty name
        writeRow(writer, sb, ref + "-ERP", "ERP", amount, currency, date, counterparty,
                "ERP entry (clean name)");

        if (rng.nextDouble() < matchRate) {
            // Bank row with degraded counterparty name
            String degraded = degradeText(counterparty, rng);
            writeRow(writer, sb, ref, "BANK", amount, currency, date, degraded,
                    "Bank entry (degraded: " + counterparty + " → " + degraded + ")");
        } else {
            writeRow(writer, sb, generateRef(rng), "BANK", randomAmount(rng), currency,
                    baseDate.plusDays(rng.nextInt(90)), counterparty, "Unmatched bank entry");
        }
        return 2;
    }

    // ── Utility Methods ──────────────────────────────────────────────

    /**
     * Writes a single CSV row using StringBuilder (zero GC pressure).
     */
    private static void writeRow(BufferedWriter writer, StringBuilder sb,
                                  String ref, String source, BigDecimal amount,
                                  String currency, LocalDate date,
                                  String counterparty, String description) throws IOException {
        sb.setLength(0);
        sb.append(ref).append(',')
          .append(source).append(',')
          .append(amount).append(',')
          .append(currency).append(',')
          .append(date).append(',')
          .append(counterparty).append(',')
          .append(description);
        writer.write(sb.toString());
        writer.newLine();
    }

    /**
     * Generates a short transaction reference (8 hex chars).
     * Uses ThreadLocalRandom (lock-free) instead of UUID.randomUUID() (synchronized SecureRandom).
     */
    private static String generateRef(ThreadLocalRandom rng) {
        return "TXN-" + Long.toHexString(rng.nextLong()).substring(0, 8).toUpperCase();
    }

    /**
     * Generates a random amount between $1.00 and $100,000.00 with 4 decimal places.
     */
    private static BigDecimal randomAmount(ThreadLocalRandom rng) {
        return BigDecimal.valueOf(rng.nextDouble() * 99_999 + 1)
                .setScale(4, RoundingMode.HALF_UP);
    }

    /**
     * Advances a date by N business days, skipping weekends.
     * Used for settlement delay simulation.
     */
    static LocalDate addBusinessDays(LocalDate from, int days) {
        LocalDate result = from;
        int added = 0;
        while (added < days) {
            result = result.plusDays(1);
            if (result.getDayOfWeek() != DayOfWeek.SATURDAY
                    && result.getDayOfWeek() != DayOfWeek.SUNDAY) {
                added++;
            }
        }
        return result;
    }

    /**
     * Degrades text to simulate real-world bank statement counterparty name mutations.
     * Applies one or more of: vowel removal, truncation, routing code appending.
     *
     * Example: "Stark Industries" → "STRK NDSTRS/RTG-7291"
     */
    static String degradeText(String text, ThreadLocalRandom rng) {
        String result = text;

        // 70% chance: drop vowels
        if (rng.nextDouble() < 0.7) {
            result = result.replaceAll("[aeiouAEIOU]", "");
        }

        // 50% chance: truncate at 15 chars
        if (rng.nextDouble() < 0.5 && result.length() > 15) {
            result = result.substring(0, 15);
        }

        // 60% chance: append routing code
        if (rng.nextDouble() < 0.6) {
            result = result + "/RTG-" + String.format("%04d", rng.nextInt(10000));
        }

        // Always uppercase (bank systems typically normalize to uppercase)
        return result.toUpperCase();
    }

    // ── CLI Entry Point ──────────────────────────────────────────────

    /**
     * CLI entry point for standalone use.
     * Args: {@code <rowCount> <matchRate> <outputPath> [--topology]}
     */
    public static void main(String[] args) throws IOException {
        int rows = args.length > 0 ? Integer.parseInt(args[0]) : 10_000;
        double rate = args.length > 1 ? Double.parseDouble(args[1]) : 0.85;
        Path output = args.length > 2 ? Path.of(args[2]) : Path.of("synthetic-transactions.csv");
        boolean topology = args.length > 3 && "--topology".equals(args[3]);

        long startNs = System.nanoTime();

        Path result;
        if (topology) {
            result = generateWithTopology(output, rows, rate);
        } else {
            result = generate(output, rows, rate);
        }

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000;
        long fileSize = Files.size(result);

        System.out.printf("Generated %,d rows at %s (match rate: %.0f%%, mode: %s)%n",
                rows, result, rate * 100, topology ? "topology" : "simple");
        System.out.printf("File size: %,.1f KB, Time: %,d ms%n",
                fileSize / 1024.0, elapsedMs);
    }
}
