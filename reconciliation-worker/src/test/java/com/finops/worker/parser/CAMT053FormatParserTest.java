package com.finops.worker.parser;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link CAMT053FormatParser} — ISO 20022 XML parser using StAX.
 *
 * <p><strong>Refinement #5:</strong> Each test uses a fresh {@code ByteArrayInputStream}
 * from pre-loaded bytes. StAX consumes the stream — EOF on second pass.
 */
@DisplayName("CAMT053FormatParser — ISO 20022 XML Parsing")
class CAMT053FormatParserTest {

    private CAMT053FormatParser parser;
    private ReconciliationBatch batch;

    /** Pre-loaded sample XML — fresh ByteArrayInputStream per test (Refinement #5) */
    private byte[] sampleXmlBytes;

    @BeforeEach
    void setUp() {
        parser = new CAMT053FormatParser();
        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(java.util.UUID.randomUUID());

        // Build a minimal valid CAMT.053 with 2 entries (credit + debit)
        sampleXmlBytes = buildSampleCamt053().getBytes(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("supports('CAMT053') = true, supports('CSV') = false")
    void testSupportsMethod() {
        assertThat(parser.supports("CAMT053")).isTrue();
        assertThat(parser.supports("camt053")).isTrue();
        assertThat(parser.supports("CSV")).isFalse();
    }

    @Test
    @DisplayName("formatName returns 'ISO 20022 CAMT.053'")
    void testFormatName() {
        assertThat(parser.formatName()).isEqualTo("ISO 20022 CAMT.053");
    }

    @Test
    @DisplayName("Parse sample XML → 2 entries (credit + debit)")
    void testParseSampleFile() {
        List<Transaction> txns = parse(sampleXmlBytes);
        assertThat(txns).hasSize(2);
    }

    @Test
    @DisplayName("Credit entry: CdtDbtInd=CRDT → positive amount")
    void testCreditEntry() {
        List<Transaction> txns = parse(sampleXmlBytes);
        Transaction credit = txns.stream()
                .filter(tx -> tx.getAmount().signum() > 0).findFirst().orElse(null);
        assertThat(credit).isNotNull();
        assertThat(credit.getAmount()).isEqualByComparingTo("15000.00");
    }

    @Test
    @DisplayName("Debit entry: CdtDbtInd=DBIT → negative amount")
    void testDebitEntry() {
        List<Transaction> txns = parse(sampleXmlBytes);
        Transaction debit = txns.stream()
                .filter(tx -> tx.getAmount().signum() < 0).findFirst().orElse(null);
        assertThat(debit).isNotNull();
        assertThat(debit.getAmount()).isEqualByComparingTo("-5000.00");
    }

    @Test
    @DisplayName("EndToEndId extracted from Refs/EndToEndId")
    void testEndToEndIdExtraction() {
        List<Transaction> txns = parse(sampleXmlBytes);
        assertThat(txns).anySatisfy(tx ->
                assertThat(tx.getTransactionRef()).isEqualTo("E2E-INV-2025-001"));
    }

    @Test
    @DisplayName("Currency extracted from Amt/@Ccy attribute")
    void testCurrencyExtraction() {
        List<Transaction> txns = parse(sampleXmlBytes);
        assertThat(txns).allSatisfy(tx ->
                assertThat(tx.getCurrency()).isEqualTo("EUR"));
    }

    @Test
    @DisplayName("XXE Prevention: DOCTYPE with SYSTEM entity must not load")
    void testXXEPrevention() {
        String xxeXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE foo [
                  <!ENTITY xxe SYSTEM "file:///etc/passwd">
                ]>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08">
                  <BkToCstmrStmt>
                    <Stmt>
                      <Ntry>
                        <Amt Ccy="EUR">100.00</Amt>
                        <CdtDbtInd>CRDT</CdtDbtInd>
                        <NtryRef>&xxe;</NtryRef>
                      </Ntry>
                    </Stmt>
                  </BkToCstmrStmt>
                </Document>
                """;

        // StAX with SUPPORT_DTD=false should either ignore or throw — must NOT load /etc/passwd
        assertThatThrownBy(() -> parse(xxeXml.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("CAMT.053 parsing failed");
    }

    // ── Helpers ─────────────────────────────────────────────────────

    private List<Transaction> parse(byte[] xmlBytes) {
        InputStream is = new ByteArrayInputStream(xmlBytes);
        return parser.parse(is, batch, 0);
    }

    private String buildSampleCamt053() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08">
                  <BkToCstmrStmt>
                    <GrpHdr><MsgId>MSG-2025-001</MsgId></GrpHdr>
                    <Stmt>
                      <Acct><Id><IBAN>DE89370400440532013000</IBAN></Id></Acct>
                      <Ntry>
                        <Amt Ccy="EUR">15000.00</Amt>
                        <CdtDbtInd>CRDT</CdtDbtInd>
                        <ValDt><Dt>2025-03-20</Dt></ValDt>
                        <NtryRef>NTRY-001</NtryRef>
                        <NtryDtls><TxDtls>
                          <Refs><EndToEndId>E2E-INV-2025-001</EndToEndId></Refs>
                          <RmtInf><Ustrd>Invoice payment INV-2025-001</Ustrd></RmtInf>
                        </TxDtls></NtryDtls>
                      </Ntry>
                      <Ntry>
                        <Amt Ccy="EUR">5000.00</Amt>
                        <CdtDbtInd>DBIT</CdtDbtInd>
                        <ValDt><Dt>2025-03-20</Dt></ValDt>
                        <NtryRef>NTRY-002</NtryRef>
                        <NtryDtls><TxDtls>
                          <Refs><EndToEndId>E2E-PAY-2025-002</EndToEndId></Refs>
                          <RmtInf><Ustrd>Vendor payment</Ustrd></RmtInf>
                        </TxDtls></NtryDtls>
                      </Ntry>
                    </Stmt>
                  </BkToCstmrStmt>
                </Document>
                """;
    }
}
