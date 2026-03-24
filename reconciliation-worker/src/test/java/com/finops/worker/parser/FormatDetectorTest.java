package com.finops.worker.parser;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link FormatDetector} — the 512-byte header sniffer that
 * auto-detects file formats for the parser SPI dispatch.
 *
 * <p>Tests every detection path: PK zip, XML namespace, SWIFT tags,
 * record codes, fixed-width patterns, and extension fallback.
 */
@DisplayName("FormatDetector — File Format Auto-Detection")
class FormatDetectorTest {

    private FormatDetector detector;

    @BeforeEach
    void setUp() {
        detector = new FormatDetector();
    }

    // ── Binary Format ───────────────────────────────────────────────

    @Test
    @DisplayName("XLSX: PK zip signature (0x50 0x4B) → 'XLSX'")
    void testXlsxDetection() {
        byte[] header = new byte[512];
        header[0] = 0x50; // P
        header[1] = 0x4B; // K
        assertThat(detector.detect(header, "data.xlsx")).isEqualTo("XLSX");
    }

    // ── XML-based Format ────────────────────────────────────────────

    @Test
    @DisplayName("CAMT.053: <?xml with BkToCstmrStmt → 'CAMT053'")
    void testCamt053Detection() {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:camt.053.001.08\">\n" +
                "  <BkToCstmrStmt></BkToCstmrStmt></Document>";
        byte[] header = xml.getBytes(StandardCharsets.UTF_8);
        assertThat(detector.detect(header, "statement.xml")).isEqualTo("CAMT053");
    }

    // ── SWIFT/FIN Formats ───────────────────────────────────────────

    @Test
    @DisplayName("MT940: starts with ':20:' → 'MT940'")
    void testMT940Detection() {
        String mt940 = ":20:STMT250320\n:25:BANKUS33/123456\n:28C:1/1\n:60F:C250319USD50000,00";
        byte[] header = mt940.getBytes(StandardCharsets.UTF_8);
        assertThat(detector.detect(header, "statement.sta")).isEqualTo("MT940");
    }

    @Test
    @DisplayName("MT940 envelope: starts with '{1:F01' → 'MT940'")
    void testMT940EnvelopeDetection() {
        String envelope = "{1:F01BANKUS33AXXX0000000000}{2:O940}{4:\n:20:STMT250320";
        byte[] header = envelope.getBytes(StandardCharsets.UTF_8);
        assertThat(detector.detect(header, "msg.fin")).isEqualTo("MT940");
    }

    // ── US Banking Formats ──────────────────────────────────────────

    @Test
    @DisplayName("BAI2: starts with '01,' → 'BAI2'")
    void testBAI2Detection() {
        String bai2 = "01,ORIGBANK,DESTBANK,250320,1200,1,80/\n02,DESTBANK,ORIGBANK,1,250320,USD,2/";
        byte[] header = bai2.getBytes(StandardCharsets.UTF_8);
        assertThat(detector.detect(header, "report.bai2")).isEqualTo("BAI2");
    }

    // ── Brazilian Format ────────────────────────────────────────────

    @Test
    @DisplayName("CNAB: starts with '01REMESSA' → 'CNAB'")
    void testCNABDetection() {
        String cnab = "01REMESSA01COBRANCA       000000000123400001EMPRESA TESTE";
        byte[] header = cnab.getBytes(StandardCharsets.UTF_8);
        assertThat(detector.detect(header, "pagamentos.rem")).isEqualTo("CNAB");
    }

    // ── US ACH Format ───────────────────────────────────────────────

    @Test
    @DisplayName("NACHA: 94-char starting with '101' → 'NACHA'")
    void testNACHADetection() {
        // Record type '1', priority code '01', then padded to at least 94 chars
        StringBuilder nacha = new StringBuilder("101");
        while (nacha.length() < 94) nacha.append(' ');
        byte[] header = nacha.toString().getBytes(StandardCharsets.UTF_8);
        assertThat(detector.detect(header, "payments.ach")).isEqualTo("NACHA");
    }

    // ── Australian Format ───────────────────────────────────────────

    @Test
    @DisplayName("ABA: 120-char starting with '0' (no comma/tab) → 'ABA'")
    void testABADetection() {
        // Record type '0' (Descriptive Record), padded to 120 chars, no commas
        StringBuilder aba = new StringBuilder("0");
        // Fill with spaces/digits to reach 120 chars — no commas or tabs
        while (aba.length() < 120) aba.append(' ');
        byte[] header = aba.toString().getBytes(StandardCharsets.UTF_8);
        assertThat(detector.detect(header, "payments.aba")).isEqualTo("ABA");
    }

    // ── French Format ───────────────────────────────────────────────

    @Test
    @DisplayName("CFONB120: 120-char starting with '01' (no comma) → 'CFONB120'")
    void testCFONBDetection() {
        // Record type '01' (old balance), padded to 120 chars
        StringBuilder cfonb = new StringBuilder("01");
        while (cfonb.length() < 120) cfonb.append('0');
        byte[] header = cfonb.toString().getBytes(StandardCharsets.UTF_8);
        assertThat(detector.detect(header, "releve.cfonb")).isEqualTo("CFONB120");
    }

    // ── Extension Fallback ──────────────────────────────────────────

    @Test
    @DisplayName("Extension fallback: null header + 'file.mt940' → 'MT940'")
    void testExtensionFallback() {
        assertThat(detector.detect(null, "file.mt940")).isEqualTo("MT940");
    }

    @Test
    @DisplayName("Extension fallback: null header + 'file.aba' → 'ABA'")
    void testExtensionFallbackABA() {
        assertThat(detector.detect(null, "transactions.aba")).isEqualTo("ABA");
    }

    @Test
    @DisplayName("Extension fallback: null header + 'file.nacha' → 'NACHA'")
    void testExtensionFallbackNACHA() {
        assertThat(detector.detect(null, "batch.nacha")).isEqualTo("NACHA");
    }

    @Test
    @DisplayName("Extension fallback: null header + 'file.cfonb' → 'CFONB120'")
    void testExtensionFallbackCFONB() {
        assertThat(detector.detect(null, "releve.cfonb")).isEqualTo("CFONB120");
    }

    // ── Default ─────────────────────────────────────────────────────

    @Test
    @DisplayName("No match → 'CSV' (most permissive fallback)")
    void testDefaultCSV() {
        // Plain text that doesn't match any specific format
        String csv = "source_type,reference,amount,date\nBANK,REF-001,100.50,2025-03-20";
        byte[] header = csv.getBytes(StandardCharsets.UTF_8);
        assertThat(detector.detect(header, "transactions.csv")).isEqualTo("CSV");
    }

    @Test
    @DisplayName("Empty header + null filename → 'CSV'")
    void testEmptyHeaderNullFilename() {
        assertThat(detector.detect(new byte[0], null)).isEqualTo("CSV");
    }
}
