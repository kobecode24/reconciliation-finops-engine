package com.finops.worker.integration;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.parser.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Layer 4: End-to-End pipeline test — FormatDetector → FormatParser → Transactions.
 *
 * <p>Tests the full chain: detect format from header → select parser → parse → validate output.
 * Pure in-memory, no DB needed.
 *
 * <p><strong>Refinement #5:</strong> For XML formats (CAMT.053), use ByteArrayInputStream
 * from pre-loaded bytes. Non-streaming parsers (CSV, text-based) don't have this issue.
 */
@DisplayName("FormatParser Pipeline — E2E Detection → Parsing")
class FormatParserPipelineIntegrationTest {

    private FormatDetector detector;
    private MT940FormatParser mt940Parser;
    private BAI2FormatParser bai2Parser;
    private CAMT053FormatParser camt053Parser;
    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() {
        detector = new FormatDetector();
        mt940Parser = new MT940FormatParser();
        bai2Parser = new BAI2FormatParser();
        camt053Parser = new CAMT053FormatParser();

        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(java.util.UUID.randomUUID());
    }

    @Test
    @DisplayName("MT940 pipeline: detect → MT940FormatParser → parse → 1 transaction")
    void testMT940Pipeline() {
        String mt940 = """
                :20:TESTPIPELINE001
                :25:BANKUS33/123456789
                :28C:1/1
                :60F:C250319USD50000,00
                :61:250320C10000,00S103PREF001
                :86:Pipeline test credit
                :62F:C250320USD60000,00
                """;
        byte[] bytes = mt940.getBytes(StandardCharsets.ISO_8859_1);

        // Detect
        String format = detector.detect(bytes, "statement.mt940");
        assertThat(format).isEqualTo("MT940");
        assertThat(mt940Parser.supports(format)).isTrue();

        // Parse
        List<Transaction> txns = mt940Parser.parse(new ByteArrayInputStream(bytes), batch, 0);
        assertThat(txns).hasSize(1);
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("10000.00");
        assertThat(txns.get(0).getCurrency()).isEqualTo("USD");
    }

    @Test
    @DisplayName("BAI2 pipeline: detect → BAI2FormatParser → parse → 1 transaction (cents ÷ 100)")
    void testBAI2Pipeline() {
        String bai2 = """
                01,ORIGBANK,DESTBANK,250320,1200,1,80/
                02,DESTBANK,ORIGBANK,1,250320,USD,2/
                03,123456789,USD,010,5000000,,,/
                16,191,5000000,,BANKREF,CUSTREF,Pipeline wire/
                49,5000000,1/
                98,5000000,1,1/
                99,5000000,1,1,1/
                """;
        byte[] bytes = bai2.getBytes(StandardCharsets.US_ASCII);

        String format = detector.detect(bytes, "report.bai2");
        assertThat(format).isEqualTo("BAI2");
        assertThat(bai2Parser.supports(format)).isTrue();

        List<Transaction> txns = bai2Parser.parse(new ByteArrayInputStream(bytes), batch, 0);
        assertThat(txns).hasSize(1);
        // CENTS TRAP: 5000000 ÷ 100 = $50,000.00
        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("50000.00");
    }

    @Test
    @DisplayName("CAMT.053 pipeline: detect → CAMT053FormatParser → parse → 2 entries")
    void testCAMT053Pipeline() {
        // Refinement #5: Use byte[] for StAX — fresh ByteArrayInputStream per parse
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08">
                  <BkToCstmrStmt>
                    <GrpHdr><MsgId>PIPELINE-001</MsgId></GrpHdr>
                    <Stmt>
                      <Acct><Id><IBAN>DE89370400440532013000</IBAN></Id></Acct>
                      <Ntry>
                        <Amt Ccy="EUR">2500.00</Amt>
                        <CdtDbtInd>CRDT</CdtDbtInd>
                        <ValDt><Dt>2025-03-20</Dt></ValDt>
                        <NtryRef>P-NTRY-001</NtryRef>
                      </Ntry>
                      <Ntry>
                        <Amt Ccy="EUR">750.00</Amt>
                        <CdtDbtInd>DBIT</CdtDbtInd>
                        <ValDt><Dt>2025-03-20</Dt></ValDt>
                        <NtryRef>P-NTRY-002</NtryRef>
                      </Ntry>
                    </Stmt>
                  </BkToCstmrStmt>
                </Document>
                """;
        byte[] xmlBytes = xml.getBytes(StandardCharsets.UTF_8);

        String format = detector.detect(xmlBytes, "statement.xml");
        assertThat(format).isEqualTo("CAMT053");
        assertThat(camt053Parser.supports(format)).isTrue();

        // Fresh ByteArrayInputStream (Refinement #5)
        List<Transaction> txns = camt053Parser.parse(new ByteArrayInputStream(xmlBytes), batch, 0);
        assertThat(txns).hasSize(2);

        assertThat(txns.get(0).getAmount()).isEqualByComparingTo("2500.00");
        assertThat(txns.get(1).getAmount()).isEqualByComparingTo("-750.00");
    }

    @Test
    @DisplayName("CSV fallback: unknown format detected as CSV")
    void testCSVFallbackDetection() {
        String csv = "source_type,reference,amount,date\nBANK,REF-001,100.50,2025-03-20";
        byte[] bytes = csv.getBytes(StandardCharsets.UTF_8);

        String format = detector.detect(bytes, "transactions.csv");
        assertThat(format).isEqualTo("CSV");
    }

    @Test
    @DisplayName("XLSX detection: PK zip signature")
    void testXLSXDetection() {
        byte[] header = new byte[512];
        header[0] = 0x50;  // P
        header[1] = 0x4B;  // K
        String format = detector.detect(header, "data.xlsx");
        assertThat(format).isEqualTo("XLSX");
    }
}
