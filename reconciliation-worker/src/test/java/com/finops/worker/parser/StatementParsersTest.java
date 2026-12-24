package com.finops.worker.parser;

import org.dhatim.fastexcel.Workbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Every format with a small file that follows the published specification. */
class StatementParsersTest {

    @Nested
    class Csv {
        private final CsvParser parser = new CsvParser(new EncodingDetector());

        @Test
        void columnsAreFoundByName() {
            Result result = parse(parser, """
                    Date;Invoice Number;Customer;Amount;CCY
                    2026-03-01;INV-1;Müller GmbH;1.234,56;eur
                    2026-03-02;;"Smith; Jones";(10,00);EUR
                    """);

            ParsedRow first = result.rows.getFirst();
            assertThat(first.reference()).isEqualTo("INV-1");
            assertThat(first.amount()).isEqualByComparingTo("1234.56");
            assertThat(first.currency()).isEqualTo("EUR");
            assertThat(first.date()).isEqualTo("2026-03-01");
            assertThat(first.counterparty()).isEqualTo("Müller GmbH");
            assertThat(first.raw()).containsEntry("Invoice Number", "INV-1");
            assertThat(result.rows.get(1).reference()).isNull();
            assertThat(result.rows.get(1).amount()).isEqualByComparingTo("-10");
            assertThat(result.rows.get(1).counterparty()).isEqualTo("Smith; Jones");
        }

        @Test
        void debitAndCreditColumns() {
            Result result = parse(parser, """
                    date,debit,credit
                    2026-03-01,5.00,
                    2026-03-01,-5.00,
                    2026-03-01,,7.00
                    """);
            assertThat(result.amounts()).containsExactly("-5.00", "-5.00", "7.00");
        }

        @Test
        @DisplayName("amounts without a sign, and a column that says where the money went, as ING writes them")
        void directionInAColumn() {
            String file = """
                    "Datum";"Naam / Omschrijving";"Rekening";"Tegenrekening";"Code";"Af Bij";"Bedrag (EUR)"
                    "20260301";"Huur";"NL00INGB0000000000";"";"IC";"Af";"700,00"
                    "20260302";"Klant";"NL00INGB0000000000";"";"OV";"Bij";"1.250,50"
                    """;
            assertThat(parse(parser, file).amounts()).containsExactly("-700.00", "1250.50");
            assertThat(parse(parser, "date,amount,Debit/Credit\n2026-03-01,-5,D\n2026-03-01,5,CR\n").amounts()).containsExactly("-5", "5");
            assertThatThrownBy(() -> parse(parser, file.replace("\"Bij\"", "\"\""))).isInstanceOf(StatementFormatException.class)
                    .hasMessageContaining("'Af Bij' should say debit or credit");
        }

        @Test
        @DisplayName("25/04/2026 shows how 03/04/2026 before it has to be read")
        void orderOfTheDates() {
            assertThat(parse(parser, "date,amount\n03/04/2026,1\n2/4/26,2\n25/04/2026,3\n").rows).extracting(ParsedRow::date)
                    .containsExactly(LocalDate.of(2026, 4, 3), LocalDate.of(2026, 4, 2), LocalDate.of(2026, 4, 25));
            assertThat(parse(parser, "date,amount\n03/04/2026,1\n04/25/2026,2\n").rows).extracting(ParsedRow::date)
                    .containsExactly(LocalDate.of(2026, 3, 4), LocalDate.of(2026, 4, 25));
            assertThatThrownBy(() -> parse(parser, "date,amount\n25/04/2026,1\n04/25/2026,2\n"))
                    .isInstanceOf(StatementFormatException.class).hasMessageStartingWith("Line 3: Invalid date");
        }

        @Test
        @DisplayName("1.234,56 shows how 1.500 before and after it has to be read, and nothing else is guessed")
        void unclearAmounts() {
            assertThat(parse(parser, "date;amount\n2026-03-01;1.500\n2026-03-01;7\n2026-03-01;1.234,56\n2026-03-01;-2.000\n").amounts())
                    .containsExactly("1500", "7", "1234.56", "-2000");
            assertThat(parse(parser, "date;debit;credit\n2026-03-01;1,500;\n2026-03-01;;12.50\n").amounts()).containsExactly("-1500", "12.50");
            assertThatThrownBy(() -> parse(parser, "date;amount\n2026-03-01;7\n2026-03-01;1.500\n2026-03-01;250\n"))
                    .isInstanceOf(StatementFormatException.class).hasMessageStartingWith("Line 3: The amount '1.500' can be read in two ways");
            assertThatThrownBy(() -> parse(parser, "date;amount\n2026-03-01;12,50\n2026-03-01;12.50\n"))
                    .isInstanceOf(StatementFormatException.class).hasMessageStartingWith("Line 3: The amount '12.50' has its decimals behind '.'");
        }

        @Test
        @DisplayName("an unclear date and an unclear amount wait for each other")
        void unclearDateAndAmount() {
            Result result = parse(parser, "date;amount\n03/04/2026;1.500\n25/04/2026;7\n01/04/2026;0,50\n02/04/2026;8\n");
            assertThat(result.amounts()).containsExactly("1500", "7", "0.50", "8");
            assertThat(result.rows.getFirst().date()).isEqualTo("2026-04-03");
        }

        @Test
        @DisplayName("a file does not wait for ever in the memory for an amount that shows the decimals")
        void waitsOnlySoLong() {
            String rows = "2026-03-01;7\n";
            String start = "date;amount\n2026-03-01;1.500\n";
            String end = "2026-03-01;0,50\n";
            assertThat(parse(parser, start + rows.repeat(TableReader.MAX_WAIT_FOR_AMOUNT - 1) + end).rows).hasSize(TableReader.MAX_WAIT_FOR_AMOUNT + 1);
            assertThatThrownBy(() -> parse(parser, start + rows.repeat(TableReader.MAX_WAIT_FOR_AMOUNT) + end)).hasMessageStartingWith("Line 2: The amount '1.500'");
        }

        @Test
        void headerInTheLanguageOfTheBankAndFurtherDown() {
            ParsedRow row = parse(parser, """
                    Konto;1234567;;;
                    ;;;;
                    Buchungstag;Beguenstigter/Zahlungspflichtiger;Verwendungszweck;Betrag;Währung
                    02.03.26;Müller GmbH;Rechnung 1;-1.017,22;EUR
                    ;;;;
                    """).rows.getFirst();
            assertThat(row).extracting(ParsedRow::counterparty, ParsedRow::description, ParsedRow::currency, ParsedRow::date)
                    .containsExactly("Müller GmbH", "Rechnung 1", "EUR", LocalDate.of(2026, 3, 2));
            assertThat(row.amount()).isEqualByComparingTo("-1017.22");
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "2026-03-01,abc,USD         | Line 3: Unable to parse amount",
                "2026-03-01,,USD            | Line 3: The column 'amount' is empty",
                "2026-02-30,1.00,USD        | Line 3: Invalid date",
                "03/04/2026,1.00,USD        | Line 3: Ambiguous date",
                ",1.00,USD                  | Line 3: The date is empty",
                "2026-03-01,1.00,DOLLAR     | Line 3: Invalid currency"})
        @DisplayName("an unreadable row fails the file and names the line")
        void unreadableRow(String row, String message) {
            assertThatThrownBy(() -> parse(parser, "date,amount,currency\n2026-03-01,1.00,USD\n" + row.strip() + "\n"))
                    .isInstanceOf(StatementFormatException.class).hasMessageStartingWith(message);
        }

        @Test
        void headerIsRequired() {
            assertThatThrownBy(() -> parse(parser, "BANK,REF1,100.00\n"))
                    .isInstanceOf(StatementFormatException.class).hasMessageContaining("header");
            assertThatThrownBy(() -> parse(parser, "")).isInstanceOf(StatementFormatException.class);
        }

        @ParameterizedTest
        @CsvSource({"25/03/2026,2026-03-25", "03/25/2026,2026-03-25", "5/5/2026,2026-05-05", "25.3.2026,2026-03-25",
                "20260325,2026-03-25", "2026-03-25T10:00:00Z,2026-03-25"})
        void dateFormats(String text, LocalDate expected) {
            assertThat(parse(parser, "date,amount\n" + text + ",1\n").rows.getFirst().date()).isEqualTo(expected);
        }
    }

    @Nested
    class Xlsx {
        private final XlsxParser parser = new XlsxParser();

        @Test
        void datesAndNumbersAsExcelStoresThem() throws IOException {
            var out = new ByteArrayOutputStream();
            try (var workbook = new Workbook(out, "test", "1.0")) {
                var sheet = workbook.newWorksheet("s");
                String[] header = {"reference", "transaction_date", "amount", "currency"};
                for (int i = 0; i < header.length; i++) sheet.value(0, i, header[i]);
                sheet.value(1, 0, "INV-1");
                sheet.value(1, 1, LocalDate.of(2026, 3, 1));
                sheet.style(1, 1).format("yyyy-mm-dd").set();
                sheet.value(1, 2, 1234.5);
                sheet.value(1, 3, "EUR");
                sheet.value(3, 0, "INV-2"); // row 3 stays empty
                sheet.value(3, 1, "2026-03-02");
                sheet.value(3, 2, "-1,000.00");
            }
            Result result = parse(parser, out.toByteArray());

            assertThat(result.amounts()).containsExactly("1234.5", "-1000.00");
            assertThat(result.rows).extracting(ParsedRow::date)
                    .containsExactly(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 2));
        }

        @Test
        @DisplayName("a number of Excel is never unclear, and says nothing about amounts that are text")
        void numbersAndTexts() throws IOException {
            var out = new ByteArrayOutputStream();
            try (var workbook = new Workbook(out, "test", "1.0")) {
                var sheet = workbook.newWorksheet("s");
                sheet.value(0, 0, "date");
                sheet.value(0, 1, "amount");
                Object[] amounts = {1.125, "1.500", 12.5, "1.234,56"};
                for (int i = 0; i < amounts.length; i++) {
                    sheet.value(i + 1, 0, "2026-03-01");
                    if (amounts[i] instanceof Double number) sheet.value(i + 1, 1, number);
                    else sheet.value(i + 1, 1, (String) amounts[i]);
                }
            }
            assertThat(parse(parser, out.toByteArray()).amounts()).containsExactly("1.125", "1500", "12.5", "1234.56");
        }

        @Test
        void incompleteFileIsRefusedWithAMessage() throws IOException {
            byte[] file = Files.readAllBytes(
                    Path.of("src/test/resources/synthetic/XLSX/synthetic-bank-42.xlsx"));
            for (byte[] content : List.of(Arrays.copyOf(file, file.length / 2), "PK no zip".getBytes())) {
                assertThatThrownBy(() -> parse(parser, content))
                        .isInstanceOf(StatementFormatException.class).hasMessageContaining("Excel");
            }
        }
    }

    @Nested
    class Mt940 {
        private final Mt940Parser parser = new Mt940Parser();

        /** Field :61: as banks send it: entry date, funds code, N type codes, own and bank reference. */
        private static final String STATEMENT = """
                {1:F01BANKDEFFXXXX0000000000}{2:I940CUSTDEFFXXXXN}{4:
                :20:STARTUMS
                :25:10020030/1234567
                :28C:5/1
                :60F:C260301EUR1000,00
                :61:2603020302CR250,5NTRFINV-1//BANK1
                supplementary
                :86:166?00SEPA?20Invoice INV-1?32MUELLER ?33GMBH
                :61:260303D100,NMSCNONREF//BANK2
                :86:/BENM//NAME/ACME BV/REMI/rent
                :61:260303RC50,00S103CHG
                :62F:C260303EUR1100,50
                -}
                """;

        @Test
        void movementsAndBalances() {
            Result result = parse(parser, STATEMENT);

            assertThat(result.amounts()).containsExactly("250.5", "-100", "-50.00");
            assertThat(result.rows).extracting(ParsedRow::reference).containsExactly("INV-1", "BANK2", "CHG");
            assertThat(result.rows).extracting(ParsedRow::counterparty).containsExactly("MUELLER GMBH", "ACME BV", null);
            assertThat(result.rows).extracting(ParsedRow::currency).containsOnly("EUR");
            assertThat(result.rows.getFirst().date()).isEqualTo("2026-03-02");
            assertThat(result.events).startsWith("open 1000.00").endsWith("close 1100.50");
        }

        @Test
        void intermediateBalancesOfAMultiPageStatementAreNotCountedTwice() {
            Result result = parse(parser, """
                    :60F:C260301EUR100,00
                    :61:260302C10,00NTRFA
                    :62M:C260302EUR110,00
                    -
                    :60M:C260302EUR110,00
                    :61:260302C5,00NTRFB
                    :62F:C260302EUR115,00
                    """);
            assertThat(result.events).containsExactly(
                    "open 100.00", "row 10.00", "close 110.00", "open 110.00", "row 5.00", "close 115.00");
        }

        @Test
        void missingPage() {
            assertRefused("""
                    :60F:C260301EUR100,00
                    :62M:C260302EUR100,00
                    -
                    :60M:C260302EUR110,00
                    :62F:C260302EUR110,00
                    """, "A page is missing");
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                ":60F:C260301EUR1,00|no closing balance",
                ":62F:C260301EUR1,00|Closing balance without an opening balance",
                ":34F:EUR0,/:61:260302C1,00NTRFA|MT942"})
        void incompleteStatement(String lines, String message) {
            assertRefused(lines.replace('/', '\n'), message);
        }

        @Test
        void whatBanksMakeOfTheMovementLine() {
            Result result = parse(parser, """
                    :60F:C260201EUR0,00
                    :61:260227    DD1,00NMSCNONREF//
                    :61:2602270227C2,00 NTRFNONREF//BANK-1
                    :61:260227C3,00NOV NONREF
                    :61:2602300301C4,00N024NONREF
                    :61:260227C000000000005,00N0601234567890      T-MOBILE BV
                    :86:FACTUUR 1
                    :86:EN NOG WAT
                    :62F:C260301EUR13,00
                    """);
            assertThat(result.amounts()).containsExactly("-1.00", "2.00", "3.00", "4.00", "5.00");
            assertThat(result.rows).extracting(ParsedRow::reference)
                    .containsExactly(null, "BANK-1", null, null, "1234567890");
            assertThat(result.rows.get(3).date()).isEqualTo("2026-02-28"); // 30 days in every month
            assertThat(result.rows.getLast().counterparty()).isEqualTo("T-MOBILE BV");
            assertThat(result.rows.getLast().description()).isEqualTo("FACTUUR 1 EN NOG WAT");
        }

        @Test
        void referenceAndNameInTheText() {
            Result result = parse(parser, """
                    :60F:C260201EUR0,00
                    :61:260227C1,00NTRFNONREF//BANK-1
                    :86:166?00GUTSCHRIFT?20EREF+INV-4?212 KREF+X1SVWZ+Rechnung?32Muster
                    mann GmbH
                    :61:260227C1,00NTRFKREF+
                    :86:166?00GUTSCHRIFT?20EREF+NOTPROVIDED?21KREF+PAY-7?22SVWZ+Rest
                    :26:37 Uhr
                    :61:260227C1,00N051NONREF
                    :NS:01Rechnung 12
                    02vom Mai
                    15Muster AG
                    :62F:C260301EUR3,00
                    """);
            assertThat(result.rows).extracting(ParsedRow::reference).containsExactly("INV-42", "PAY-7", null);
            assertThat(result.rows).extracting(ParsedRow::counterparty).containsExactly("Mustermann GmbH", null, "Muster AG");
            assertThat(result.rows.get(1).description()).isEqualTo("EREF+NOTPROVIDEDKREF+PAY-7SVWZ+Rest:26:37 Uhr");
            assertThat(result.rows.getLast().description()).isEqualTo("Rechnung 12 vom Mai");
        }

        private void assertRefused(String content, String message) {
            assertThatThrownBy(() -> parse(parser, content))
                    .isInstanceOf(StatementFormatException.class).hasMessageContaining(message);
        }

        @ParameterizedTest
        @ValueSource(strings = {":61:garbage", ":61:260230C1,00NTRFA", ":61:260302X1,00NTRFA"})
        void unreadableMovement(String line) {
            assertThatThrownBy(() -> parse(parser, ":60F:C260301EUR1,00\n" + line + "\n"))
                    .isInstanceOf(StatementFormatException.class).hasMessageStartingWith("Line 2");
        }
    }

    @Nested
    class Camt {
        private final CamtParser parser = new CamtParser();

        @ParameterizedTest
        @CsvSource({"camt.053.001.02,BkToCstmrStmt,Stmt", "camt.053.001.08,BkToCstmrStmt,Stmt",
                "camt.053.001.13,BkToCstmrStmt,Stmt", "camt.052.001.08,BkToCstmrAcctRpt,Rpt",
                "camt.054.001.08,BkToCstmrDbtCdtNtfctn,Ntfctn"})
        void allMessagesAndVersions(String schema, String root, String statement) {
            boolean old = schema.endsWith("02");
            String status = old ? "<Sts>BOOK</Sts>" : "<Sts><Cd>BOOK</Cd></Sts>";
            String debtor = old ? "<Dbtr><Nm>Payer &amp; Co</Nm></Dbtr>" : "<Dbtr><Pty><Nm>Payer &amp; Co</Nm></Pty></Dbtr>";
            Result result = parse(parser, """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Document xmlns="urn:iso:std:iso:20022:tech:xsd:%s"><%s><%s>
                      <Bal><Tp><CdOrPrtry><Cd>OPBD</Cd></CdOrPrtry></Tp><Amt Ccy="EUR">100.00</Amt><CdtDbtInd>CRDT</CdtDbtInd></Bal>
                      <Bal><Tp><CdOrPrtry><Cd>CLBD</Cd></CdOrPrtry></Tp><Amt Ccy="EUR">140.00</Amt><CdtDbtInd>CRDT</CdtDbtInd></Bal>
                      <Ntry>
                        <Amt Ccy="EUR">50.00</Amt><CdtDbtInd>CRDT</CdtDbtInd>%s
                        <BookgDt><Dt>2026-03-03</Dt></BookgDt><ValDt><Dt>2026-03-02</Dt></ValDt>
                        <NtryDtls><TxDtls>
                          <Refs><EndToEndId>INV-1</EndToEndId></Refs>
                          <AmtDtls><TxAmt><Amt Ccy="USD">55.00</Amt></TxAmt></AmtDtls><CdtDbtInd>DBIT</CdtDbtInd>
                          <RltdPties>%s<Cdtr><Nm>Ourselves</Nm></Cdtr></RltdPties>
                          <RmtInf><Ustrd>Invoice</Ustrd><Ustrd>one</Ustrd></RmtInf>
                        </TxDtls></NtryDtls>
                      </Ntry>
                      <Ntry>
                        <NtryRef>N2</NtryRef><Amt Ccy="EUR">10.00</Amt><CdtDbtInd>DBIT</CdtDbtInd>%s
                        <BookgDt><DtTm>2026-03-03T10:00:00+01:00</DtTm></BookgDt>
                        <NtryDtls><TxDtls><Refs><EndToEndId>NOTPROVIDED</EndToEndId></Refs></TxDtls></NtryDtls>
                      </Ntry>
                      <Ntry><Amt Ccy="EUR">999.00</Amt><CdtDbtInd>CRDT</CdtDbtInd>%s</Ntry>
                    </%s></%s></Document>
                    """.formatted(schema, root, statement, status, debtor, status,
                    status.replace("BOOK", "PDNG"), statement, root));

            assertThat(result.amounts()).containsExactly("50.00", "-10.00"); // pending entry ignored
            ParsedRow first = result.rows.getFirst();
            assertThat(first.currency()).isEqualTo("EUR");
            assertThat(first.reference()).isEqualTo("INV-1");
            assertThat(first.counterparty()).isEqualTo("Payer & Co");
            assertThat(first.description()).isEqualTo("Invoice one");
            assertThat(first.date()).isEqualTo("2026-03-02");
            assertThat(result.rows.get(1).reference()).isEqualTo("N2");
            assertThat(result.rows.get(1).date()).isEqualTo("2026-03-03");
            if (statement.equals("Stmt")) {
                assertThat(result.events).containsExactly("open 100.00", "row 50.00", "row -10.00", "close 140.00");
            }
        }

        /** One booking of 30.00 for two payments, and one of 5.00 that comes back. */
        private String batch(String second) {
            return """
                    <Document><BkToCstmrStmt><Stmt>
                      <Ntry><NtryRef>BOOKING</NtryRef><Amt Ccy="CHF">30.00</Amt><CdtDbtInd>CRDT</CdtDbtInd>
                        <BookgDt><Dt>2026-03-03</Dt></BookgDt>
                        <NtryDtls>
                          <TxDtls><Refs><EndToEndId>THEIRS</EndToEndId></Refs><Amt Ccy="CHF">10.00</Amt>
                            <RltdPties><Dbtr><Nm>One</Nm></Dbtr></RltdPties>
                            <RmtInf><Strd><CdtrRefInf><Ref>210000000003139471430009017</Ref></CdtrRefInf></Strd></RmtInf></TxDtls>
                          <TxDtls><Refs><EndToEndId>E2E-2</EndToEndId></Refs>%s
                            <RltdPties><Dbtr><Pty><Nm>Two</Nm></Pty></Dbtr></RltdPties></TxDtls>
                        </NtryDtls></Ntry>
                      <Ntry><Amt Ccy="CHF">5.00</Amt><CdtDbtInd>CRDT</CdtDbtInd><RvslInd>true</RvslInd>
                        <BookgDt><Dt>2026-03-03</Dt></BookgDt>
                        <NtryDtls><TxDtls><RltdPties><Dbtr><Nm>Ourselves</Nm></Dbtr><Cdtr><Nm>Supplier</Nm></Cdtr></RltdPties>
                        </TxDtls></NtryDtls></Ntry>
                    </Stmt></BkToCstmrStmt></Document>""".formatted(second);
        }

        @Test
        void eachPaymentOfABatchIsARow() {
            Result result = parse(parser, batch("<AmtDtls><TxAmt><Amt Ccy=\"CHF\">20.00</Amt></TxAmt></AmtDtls>"));
            assertThat(result.amounts()).containsExactly("10.00", "20.00", "5.00");
            assertThat(result.rows).extracting(ParsedRow::reference)
                    .containsExactly("210000000003139471430009017", "E2E-2", null);
            assertThat(result.rows).extracting(ParsedRow::counterparty).containsExactly("One", "Two", "Supplier");
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "<Amt Ccy=\"CHF\">19.00</Amt>", "<Amt Ccy=\"EUR\">20.00</Amt>"})
        void batchWithoutAllAmountsStaysOneRow(String second) {
            Result result = parse(parser, batch(second));
            assertThat(result.amounts()).containsExactly("30.00", "5.00");
            assertThat(result.rows.getFirst().reference()).isEqualTo("BOOKING");
            assertThat(result.rows.getFirst().counterparty()).isNull();
            assertThat(result.rows.getFirst().description()).isEqualTo("210000000003139471430009017");
        }

        @ParameterizedTest
        @CsvSource({"OPBD,CLBD,ITBD", "OPBD,ITBD,CLAV", "PRCD,CLBD,OPAV", "ITBD,CLBD,CLAV", "ITBD,ITBD,CLAV"})
        void balancesOfAPage(String first, String second, String third) {
            String balance = "<Bal><Tp><CdOrPrtry><Cd>%s</Cd></CdOrPrtry></Tp><Amt>%s</Amt><CdtDbtInd>CRDT</CdtDbtInd></Bal>";
            Result result = parse(parser, "<Document><Stmt>" + balance.formatted(first, "1") + balance.formatted(second, "2")
                    + balance.formatted(third, "9") + "</Stmt></Document>");
            assertThat(result.events).containsExactly("open 1", "close 2");
        }

        @Test
        void missingEntries() {
            String statement = "<Document><Stmt>%s<TxsSummry><TtlNtries><NbOfNtries>2</NbOfNtries></TtlNtries></TxsSummry></Stmt></Document>";
            assertThatThrownBy(() -> parse(parser, statement.formatted("")))
                    .isInstanceOf(StatementFormatException.class).hasMessageContaining("should have 2 entries, but has 0");
            // The others are in the next message
            assertThat(parse(parser, statement.formatted("<StmtPgntn><PgNb>1</PgNb><LastPgInd>false</LastPgInd></StmtPgntn>")).rows).isEmpty();
        }

        @Test
        void externalEntitiesAreNotRead() {
            assertThatThrownBy(() -> parse(parser, """
                    <?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]>
                    <Document><BkToCstmrStmt><Stmt><Ntry><NtryRef>&e;</NtryRef></Ntry></Stmt></BkToCstmrStmt></Document>
                    """)).isInstanceOf(StatementFormatException.class);
        }

        @ParameterizedTest
        @ValueSource(strings = {"<html/>", "<a><b></a>", "<Stmt><Ntry><Sts>BOOK</Sts></Ntry></Stmt>"})
        void otherXmlIsRefused(String xml) {
            assertThatThrownBy(() -> parse(parser, xml)).isInstanceOf(StatementFormatException.class);
        }
    }

    @Nested
    class Bai2 {
        private final Bai2Parser parser = new Bai2Parser();

        @Test
        void fundsTypesContinuationsAndBalances() {
            Result result = parse(parser, """
                    01,BANK,CUST,260305,0800,1,,,2/
                    02,CUST,BANK,1,260304,,USD,2/
                    03,123456,,010,100000,,,015,/
                    49,0,1/
                    03,123456,,010,100000,,/
                    88,015,142550,,/
                    16,142,50000,V,260305,,BREF1,CREF1,Payment, with comma
                    88,and more/
                    16,475,10000,S,10000,0,0,BREF2,,Check/
                    16,195,2550,D,2,0,1000,1,1550,BREF3,CREF3/
                    49,305100,7/
                    98,305100,1,9/
                    99,305100,1,11/
                    """.replace("03,123456,,010,100000,,,015,/\n49,0,1/\n", ""));

            assertThat(result.amounts()).containsExactly("500.00", "-100.00", "25.50");
            assertThat(result.rows).extracting(ParsedRow::reference).containsExactly("CREF1", "BREF2", "CREF3");
            assertThat(result.rows.getFirst().description()).isEqualTo("Payment, with comma and more");
            assertThat(result.rows.getFirst().date()).isEqualTo("2026-03-04"); // as-of date, not file date
            assertThat(result.events).startsWith("open 1000.00").endsWith("close 1425.50");
        }

        @Test
        void currencyWithoutDecimals() {
            assertThat(parse(parser, "02,A,B,1,260304,,JPY,2/\n03,1,JPY/\n16,142,500,Z,B,C,T/\n").amounts())
                    .containsExactly("500");
        }
    }

    @Nested
    class Cfonb {
        private final Cfonb120Parser parser = new Cfonb120Parser();

        @Test
        void overpunchedAmounts() {
            Result result = parse(parser, String.join("\n",
                    line(120, 1, "01", 17, "EUR2", 22, "00012345678", 35, "280226", 91, "0000000010000{"),
                    line(120, 1, "04", 17, "EUR2", 35, "020326", 43, "030326", 49, "VIR ACME", 82, "0000001",
                            91, "0000000001234E", 105, "INV-1"),
                    line(120, 1, "05", 46, "LIB", 49, "Invoice 1"),
                    line(120, 1, "04", 17, "EUR2", 35, "030326", 49, "PRLV", 82, "0000002", 91, "0000000000500}"),
                    line(120, 1, "07", 17, "EUR2", 35, "030326", 91, "0000000010734E")));

            assertThat(result.amounts()).containsExactly("123.45", "-50.00");
            assertThat(result.rows).extracting(ParsedRow::reference).containsExactly("INV-1", "0000002");
            assertThat(result.rows.getFirst().date()).isEqualTo("2026-03-02");
            assertThat(result.rows.getFirst().description()).isEqualTo("VIR ACME Invoice 1");
            assertThat(result.events).startsWith("open 1000.00").endsWith("close 1073.45");
        }
    }

    @Nested
    class Cnab {
        private final Cnab240Parser parser = new Cnab240Parser();

        @Test
        void statement() {
            Result result = parse(parser, String.join("\n",
                    line(240, 1, "001", 8, "0"),
                    line(240, 8, "1E", 143, "28022026", 151, "000000000000100000", 169, "C"),
                    line(240, 8, "3", 14, "E", 143, "02032026", 151, "000000000000012345", 169, "C", 177, "PIX ACME", 202, "INV-1"),
                    line(240, 8, "3", 14, "E", 143, "03032026", 151, "000000000000005000", 169, "D", 177, "TARIFA"),
                    line(240, 8, "5", 60, "000000000000107345", 78, "C", 79, "03032026"),
                    line(240, 8, "9")));

            assertThat(result.amounts()).containsExactly("123.45", "-50.00");
            assertThat(result.rows.getFirst().reference()).isEqualTo("INV-1");
            assertThat(result.rows.getFirst().date()).isEqualTo("2026-03-02");
            assertThat(result.events).startsWith("open 1000.00").endsWith("close 1073.45");
        }

        @Test
        void paymentsAreMoneyOut() {
            Result result = parse(parser, String.join("\n",
                    line(240, 8, "1C"),
                    line(240, 8, "3", 14, "A", 44, "Fornecedor ABC", 74, "PAG-1", 94, "02032026", 120, "000000005000000"),
                    line(240, 8, "3", 14, "B"),
                    line(240, 8, "3", 14, "J", 62, "Cedente", 145, "03032026", 153, "000000000001000", 183, "PAG-2"),
                    line(240, 8, "3", 14, "J", 18, "52"), line(240, 8, "9", 24, "000006")));

            assertThat(result.amounts()).containsExactly("-50000.00", "-10.00");
            assertThat(result.rows).extracting(ParsedRow::counterparty).containsExactly("Fornecedor ABC", "Cedente");
            assertThat(result.rows).extracting(ParsedRow::reference).containsExactly("PAG-1", "PAG-2");
        }
    }

    @Nested
    class Nacha {
        private final NachaParser parser = new NachaParser();
        private final String batch = line(94, 1, "5200ACME PAYMENTS", 51, "PPD", 70, "260302");

        @Test
        void creditsDebitsAndAddenda() {
            Result result = parse(parser, String.join("\n",
                    line(94, 1, "101"), batch,
                    line(94, 1, "622", 4, "091000019", 13, "123456", 30, "0000050000", 40, "EMP-1", 55, "John Smith", 79, "1", 80, "091000010000001"),
                    line(94, 1, "705", 4, "INVOICE 42"),
                    line(94, 1, "627", 30, "0000001000", 80, "091000010000002"),
                    line(94, 1, "623", 30, "0000000000", 80, "091000010000003"),
                    line(94, 1, "8200"), line(94, 1, "9000001"), "9".repeat(94)));

            assertThat(result.amounts()).containsExactly("500.00", "-10.00"); // the prenote carries no money
            ParsedRow first = result.rows.getFirst();
            assertThat(first.reference()).isEqualTo("091000010000001");
            assertThat(first.counterparty()).isEqualTo("John Smith");
            assertThat(first.description()).isEqualTo("ACME PAYMENTS INVOICE 42");
            assertThat(first.date()).isEqualTo("2026-03-02");
        }

        @Test
        void missingLines() {
            String entry = line(94, 1, "622", 30, "0000050000", 80, "091000010000001");
            String batchEnd = line(94, 1, "8200", 5, "000001", 21, "000000000000", 33, "000000050000");
            String fileEnd = line(94, 1, "9000001", 14, "00000001", 32, "000000000000", 44, "000000050000");
            assertThat(parse(parser, String.join("\n", batch, entry, batchEnd, fileEnd)).amounts()).containsExactly("500.00");
            assertThat(parse(parser, batch + entry + batchEnd + fileEnd).amounts()).containsExactly("500.00"); // no line breaks
            assertRefused("should have 000001 entries, but has 2", batch, entry, entry, batchEnd, fileEnd);
            assertRefused("should have 000001 entries, but has 0", batch, batchEnd, fileEnd);
            assertRefused("no control record (type 8)", batch, entry, fileEnd);
            assertRefused("no control record (type 9)", batch, entry, batchEnd);
        }

        private void assertRefused(String message, String... lines) {
            assertThatThrownBy(() -> parse(parser, String.join("\n", lines)))
                    .isInstanceOf(StatementFormatException.class).hasMessageContaining(message);
        }

        @Test
        void internationalBatchesAreRefused() {
            assertThatThrownBy(() -> parse(parser, line(94, 1, "5200", 51, "IAT", 70, "260302")))
                    .isInstanceOf(StatementFormatException.class).hasMessageContaining("IAT");
        }
    }

    @Nested
    class Aba {
        @Test
        void paymentsAndCollections() {
            Result result = parse(new AbaParser(), String.join("\n",
                    line(120, 1, "0", 19, "01CBA", 75, "020326"),
                    line(120, 1, "1062-000", 9, "12345678", 19, "50", 21, "0000012345", 31, "John Smith", 63, "INV-1", 97, "ACME"),
                    line(120, 1, "1062-000", 19, "13", 21, "0000000500", 31, "Jane", 63, "SUB-1"),
                    line(120, 1, "7999-999")));

            assertThat(result.amounts()).containsExactly("-123.45", "5.00");
            assertThat(result.rows).extracting(ParsedRow::reference).containsExactly("INV-1", "SUB-1");
            assertThat(result.rows.getFirst().counterparty()).isEqualTo("John Smith");
        }
    }

    @Nested
    class Totals {
        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "49,5000,2/;98,5000,1,4/;99,5000,1,6/|should have 2 lines, but has 3",
                "49,4000,3/;98,5000,1,5/;99,5000,1,7/|should have 4000 as total",
                "98,5000,1,5/;99,5000,1,7/|no trailer (record 49)",
                "49,5000,3/;98,5000,2,5/;99,5000,1,7/|should have 2 accounts",
                "49,5000,3/;98,5000,1,5/;99,5000,1,8/|should have 8 lines, but has 7",
                "49,5000,3/;98,5000,1,5/|no trailer (record 99)"})
        void bai2(String end, String message) {
            String file = "01,B,C,260305,0800,1,,,2/;02,C,B,1,260304,,USD,2/;03,1,,010,1000,,,,040,1000,,/;16,142,3000,Z,B,C,T/;";
            assertThat(parse(new Bai2Parser(), (file + "49,5000,3/;98,5000,1,5/;99,5000,1,7/").replace(';', '\n')).amounts())
                    .containsExactly("30.00");
            assertThatThrownBy(() -> parse(new Bai2Parser(), (file + end).replace(';', '\n')))
                    .isInstanceOf(StatementFormatException.class).hasMessageContaining(message);
        }

        @Test
        void bai2TestFile() {
            assertThatThrownBy(() -> parse(new Bai2Parser(), "02,C,B,4,260304,,USD,2/"))
                    .isInstanceOf(StatementFormatException.class).hasMessageContaining("marked this file as a test");
        }

        @Test
        void aba() {
            String header = line(120, 1, "0", 19, "01CBA", 75, "020326");
            String payment = line(120, 1, "1062-000", 19, "50", 21, "0000012345", 31, "John Smith");
            String total = line(120, 1, "7999-999", 21, "0000012345", 31, "0000012345", 41, "0000000000", 75, "000001");
            assertThat(parse(new AbaParser(), header + "\r" + payment + "\r" + total + "\rEnd-Of-File").amounts()).containsExactly("-123.45");
            assertThatThrownBy(() -> parse(new AbaParser(), String.join("\n", header, payment, payment, total)))
                    .isInstanceOf(StatementFormatException.class).hasMessageContaining("should have 000001 records, but has 2");
            assertThatThrownBy(() -> parse(new AbaParser(), String.join("\n", header, payment)))
                    .isInstanceOf(StatementFormatException.class).hasMessageContaining("type 7");
        }

        @Test
        void paidBoletos() {
            String title = line(240, 1, "001", 8, "3", 14, "T", 16, "06", 38, "NOSSO-1", 59, "DOC-1", 149, "Cliente");
            String money = line(240, 1, "001", 8, "3", 14, "U", 16, "06", 78, "000000000010000", 93, "000000000009900",
                    138, "01032026", 146, "02032026");
            String santander = line(240, 1, "033", 8, "3", 14, "T", 16, "17", 41, "NOSSO-2", 55, "DOC-2", 144, "Fulano");
            String notPaid = title.replace("T 06", "T 02");
            Result result = parse(new Cnab240Parser(), String.join("\n", title, money, santander, money, notPaid, money,
                    line(240, 8, "9", 24, "000007")));
            assertThat(result.amounts()).containsExactly("99.00", "99.00"); // the bank keeps its fee
            assertThat(result.rows).extracting(ParsedRow::reference).containsExactly("DOC-1", "DOC-2");
            assertThat(result.rows).extracting(ParsedRow::counterparty).containsExactly("Cliente", "Fulano");
            assertThat(result.rows.getFirst().date()).isEqualTo("2026-03-02");
        }

        @Test
        void bothEncodingsInOneFile() throws IOException {
            var content = new ByteArrayOutputStream();
            String row = "2026-03-01;1,00;Müller\n";
            content.write("\uFEFFdate;amount;name\n".getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < 1000; i++) {
                content.write("2026-03-01;1,00;Miller\n".getBytes(StandardCharsets.UTF_8));
            }
            content.write(row.getBytes(StandardCharsets.UTF_8));
            content.write(row.getBytes(StandardCharsets.ISO_8859_1));
            Result result = parse(new CsvParser(new EncodingDetector()), content.toByteArray());
            assertThat(result.rows).hasSize(1002);
            assertThat(result.rows.subList(1000, 1002)).extracting(ParsedRow::counterparty).containsOnly("Müller");
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────

    /** Builds a fixed-width line from pairs of 1-based position and text. */
    private static String line(int width, Object... parts) {
        StringBuilder line = new StringBuilder(" ".repeat(width));
        for (int i = 0; i < parts.length; i += 2) {
            int start = (int) parts[i] - 1;
            String text = (String) parts[i + 1];
            line.replace(start, start + text.length(), text);
        }
        return line.toString();
    }

    private static Result parse(StatementParser parser, String content) {
        Charset charset = parser instanceof CsvParser || parser instanceof CamtParser
                ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1;
        return parse(parser, content.getBytes(charset));
    }

    private static Result parse(StatementParser parser, byte[] content) {
        Result result = new Result();
        try {
            parser.parse(new BufferedInputStream(new ByteArrayInputStream(content)), result);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return result;
    }

    private static class Result implements StatementSink {
        final List<ParsedRow> rows = new ArrayList<>();
        final List<String> events = new ArrayList<>();

        List<String> amounts() {
            return rows.stream().map(row -> row.amount().toPlainString()).toList();
        }

        @Override
        public void opening(BigDecimal balance) {
            events.add("open " + balance.toPlainString());
        }

        @Override
        public void row(ParsedRow row) {
            rows.add(row);
            events.add("row " + row.amount().toPlainString());
        }

        @Override
        public void closing(BigDecimal balance) {
            events.add("close " + balance.toPlainString());
        }
    }
}
