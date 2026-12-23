package com.finops.worker.report;

import com.finops.worker.matching.BreakReason;
import com.finops.worker.matching.MatchRule;
import com.finops.worker.matching.Side;
import com.finops.worker.service.RunQueries;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ExcelReportTest {

    private static final ReportData DATA = new ReportData(Mockito.mock(RunQueries.RunView.class), "Maker", null,
            List.of(), List.of(), List.of());

    @TempDir
    private Path folder;

    @Test
    @DisplayName("a million matches fit, on two sheets, and in little memory")
    void moreThanOneSheet() throws IOException {
        int lines = ExcelReport.MAX_ROWS + 10;
        UUID group = UUID.randomUUID();
        Path file = folder.resolve("large.xlsx");
        long largest;
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file))) {
            long[] most = {0};
            System.gc();
            long before = used();
            ExcelReport.write(out, DATA, Collections.emptyIterator(), IntStream.range(0, lines).mapToObj(i -> {
                if (i % 200_000 == 199_999) {
                    System.gc();
                    most[0] = Math.max(most[0], used() - before);
                }
                return new ReportData.MatchLine(group, MatchRule.EXACT, "CONFIRMED", Side.BANK, LocalDate.of(2026, 3, 1),
                        "Reference " + i, "Company " + i, new BigDecimal("12.34"), "EUR", BigDecimal.ZERO, null);
            }).iterator());
            largest = most[0];
        }
        assertThat(largest).isLessThan(30_000_000);
        try (ReadableWorkbook workbook = new ReadableWorkbook(file.toFile())) {
            assertThat(workbook.getSheets().map(org.dhatim.fastexcel.reader.Sheet::getName))
                    .containsExactly("Summary", "Open items", "Matches", "Matches 2");
            try (Stream<Row> rows = workbook.findSheet("Matches 2").orElseThrow().openStream()) {
                List<Row> last = rows.toList();
                assertThat(last).hasSize(1 + 11);
                assertThat(last.getFirst().getCellText(4)).isEqualTo("Reference");
                assertThat(last.getLast().getCellText(4)).isEqualTo("Reference " + (lines - 1));
            }
        }
    }

    @Test
    void openItemsKeepTheirTypes() throws IOException {
        Path file = folder.resolve("small.xlsx");
        try (OutputStream out = Files.newOutputStream(file)) {
            ExcelReport.write(out, DATA, List.of(new ReportData.OpenItem(Side.ERP, LocalDate.of(2026, 3, 1), 30, "INV-1",
                    "=Company & Söhne <b>", new BigDecimal("-3.50"), "EUR", BreakReason.NO_CANDIDATE, null)).iterator(), Collections.emptyIterator());
        }
        try (ReadableWorkbook workbook = new ReadableWorkbook(file.toFile());
             Stream<Row> rows = workbook.findSheet("Open items").orElseThrow().openStream()) {
            Row row = rows.toList().getLast();
            assertThat(row.getCellAsDate(1).orElseThrow().toLocalDate()).isEqualTo("2026-03-01");
            assertThat(row.getCellText(4)).isEqualTo("=Company & Söhne <b>");
            assertThat(row.getCellAsNumber(5).orElseThrow()).isEqualByComparingTo("-3.5");
        }
    }

    private static long used() {
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
}
