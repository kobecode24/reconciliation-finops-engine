package com.finops.worker.parser;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Auto-detects file format by inspecting the first 512 bytes (header sniffing).
 *
 * <p>Detection is ordered by specificity — most distinctive signatures first.
 * Falls back to CSV if no other format matches.
 *
 * <p><strong>Detection logic:</strong>
 * <ol>
 *   <li>PK zip signature (bytes 0x50 0x4B) → XLSX</li>
 *   <li>Starts with "&lt;?xml" + contains "BkToCstmrStmt" → CAMT.053</li>
 *   <li>Starts with ":20:" → MT940</li>
 *   <li>Starts with "01," → BAI2</li>
 *   <li>Starts with "01REMESSA" or "02RETORNO" → CNAB 240/400</li>
 *   <li>Default → CSV (most permissive)</li>
 * </ol>
 */
@Slf4j
@Service
public class FormatDetector {

    /** XLSX files are ZIP archives — PK signature at bytes 0-1 */
    private static final byte[] XLSX_MAGIC = {0x50, 0x4B};

    /**
     * Detect the format from the first 512 bytes of the file.
     *
     * @param header512   first 512 bytes of the file
     * @param fileName    original filename (for extension-based fallback)
     * @return format identifier: "MT940", "BAI2", "CAMT053", "XLSX", "CSV"
     */
    public String detect(byte[] header512, String fileName) {
        if (header512 == null || header512.length == 0) {
            return resolveFromExtension(fileName);
        }

        // ── Binary format: XLSX (ZIP/PK signature) ──────────────────
        if (header512.length >= 2
                && header512[0] == XLSX_MAGIC[0]
                && header512[1] == XLSX_MAGIC[1]) {
            log.info("Format detected: XLSX (PK zip signature)");
            return "XLSX";
        }

        // ── Text-based formats: convert to string for pattern matching ──
        String headerText = new String(header512).trim();

        // CAMT.053: XML with ISO 20022 namespace
        if (headerText.startsWith("<?xml")
                && headerText.contains("BkToCstmrStmt")) {
            log.info("Format detected: CAMT053 (ISO 20022 XML)");
            return "CAMT053";
        }

        // MT940: SWIFT FIN starts with :20: tag
        if (headerText.startsWith(":20:")
                || headerText.startsWith("{1:")   // SWIFT envelope
                || headerText.contains("\n:20:")) {  // May have envelope prefix
            log.info("Format detected: MT940 (SWIFT FIN tags)");
            return "MT940";
        }

        // BAI2: starts with "01," (file header record)
        if (headerText.startsWith("01,")) {
            log.info("Format detected: BAI2 (record code 01)");
            return "BAI2";
        }

        // CNAB 240/400: Brazilian banking format
        if (headerText.startsWith("01REMESSA") || headerText.startsWith("02RETORNO")) {
            log.info("Format detected: CNAB (Brazilian banking)");
            return "CNAB";
        }

        // NACHA/ACH: 94-char fixed-width, starts with record type 1 (File Header)
        // File header: pos 1 = '1', pos 2-3 = '01' (priority code)
        if (headerText.length() >= 94 && headerText.charAt(0) == '1'
                && headerText.substring(1, 3).equals("01")) {
            log.info("Format detected: NACHA (ACH record type 1)");
            return "NACHA";
        }

        // Extract first line once for fixed-width formats
        String firstLine = headerText.contains("\n")
                ? headerText.substring(0, headerText.indexOf('\n')).trim() : headerText;

        // CFONB 120: French banking — 120-char fixed-width
        // Sniffing exact record types: 01 (old balance), 04 (operation), 06/07 (new balance)
        boolean isCfonb = firstLine.startsWith("01") || firstLine.startsWith("04") || firstLine.startsWith("06") || firstLine.startsWith("07");
        if (firstLine.length() >= 120 && isCfonb && !firstLine.contains(",")) {
            log.info("Format detected: CFONB120 (French banking)");
            return "CFONB120";
        }

        // ABA/Cemtext: 120-char fixed-width, starts with '0' (Descriptive Record)
        // Fallback for generic 0-prefixed 120-char files
        if (firstLine.length() >= 120 && firstLine.charAt(0) == '0'
                && !firstLine.contains(",") && !firstLine.contains("\t")) {
            log.info("Format detected: ABA (120-char fixed-width, type 0)");
            return "ABA";
        }

        // ── Fallback: extension-based ───────────────────────────────
        String extensionFormat = resolveFromExtension(fileName);
        log.info("Format detected by extension fallback: {} (file: {})", extensionFormat, fileName);
        return extensionFormat;
    }

    /**
     * Resolve format from file extension as a last resort.
     */
    private String resolveFromExtension(String fileName) {
        if (fileName == null) return "CSV";

        String lower = fileName.toLowerCase();
        if (lower.endsWith(".xlsx") || lower.endsWith(".xls")) return "XLSX";
        if (lower.endsWith(".sta") || lower.endsWith(".mt940") || lower.endsWith(".940")) return "MT940";
        if (lower.endsWith(".bai") || lower.endsWith(".bai2")) return "BAI2";
        if (lower.endsWith(".xml") || lower.endsWith(".camt053")) return "CAMT053";
        if (lower.endsWith(".ret") || lower.endsWith(".rem")) return "CNAB";
        if (lower.endsWith(".aba") || lower.endsWith(".cemtext")) return "ABA";
        if (lower.endsWith(".ach") || lower.endsWith(".nacha")) return "NACHA";
        if (lower.endsWith(".cfonb") || lower.endsWith(".afb")) return "CFONB120";

        return "CSV"; // Most permissive fallback
    }
}
