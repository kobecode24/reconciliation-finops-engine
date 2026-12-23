package com.finops.worker.pdf;

import com.finops.worker.parser.StatementFormatException;
import com.finops.worker.pdf.SampleStatement.Layout;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfStatementReaderTest {

    private static final int SCANS = Integer.getInteger("pdf.scans", 1);

    private final PdfStatementReader reader = new PdfStatementReader(new TextRecognition("tesseract", "eng+deu+fra+spa+por"));

    @ParameterizedTest
    @EnumSource(Layout.class)
    @DisplayName("statements that a bank printed are read completely, without a person")
    void printed(Layout layout) throws IOException {
        for (int seed = 0; seed < 20; seed++) {
            SampleStatement sample = SampleStatement.print(layout, seed);
            StatementDraft draft = reader.read(sample.pdf());
            assertThat(draft.rows()).as("%s %d", layout, seed).allSatisfy(row -> assertThat(row.doubt()).isNull());
            assertThat(draft.doubts()).isEmpty();
            assertThat(rows(draft)).isEqualTo(sample.rows());
            assertThat(draft.scanned()).isFalse();
        }
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    @DisplayName("a bad scan is either read without a mistake or goes to a person")
    void scanned(Layout layout) throws IOException {
        Assumptions.assumeTrue(tesseractIsInstalled(), "Tesseract is not installed");
        int certain = 0;
        int right = 0;
        int all = 0;
        for (int seed = 0; seed < SCANS; seed++) {
            SampleStatement sample = SampleStatement.print(layout, 100 + seed);
            StatementDraft draft = reader.read(sample.scan(seed));
            assertThat(draft.scanned()).isTrue();
            List<Object> expected = sample.rows().stream().<Object>map(row -> List.of(row.date(), row.amount())).toList();
            List<Object> read = draft.rows().stream().filter(row -> row.date() != null && row.amount() != null)
                    .<Object>map(row -> List.of(row.date(), row.amount())).toList();
            all += expected.size();
            right += (int) expected.stream().filter(read::contains).count();
            if (draft.isCertain()) {
                certain++;
                assertThat(read).as("%s %d", layout, seed).isEqualTo(expected);
            }
        }
        System.out.printf("%s: %d of %d rows right, %d of %d scans without a person%n", layout, right, all, certain, SCANS);
        assertThat(right).isGreaterThan(all * 9 / 10);
    }

    @Test
    void damagedFile() {
        assertThatThrownBy(() -> reader.read("%PDF-1.7 broken".getBytes())).isInstanceOf(StatementFormatException.class)
                .hasMessage("The PDF is damaged");
    }

    private static List<SampleStatement.Row> rows(StatementDraft draft) {
        return draft.rows().stream().map(row -> new SampleStatement.Row(row.date(), row.text(), row.amount())).toList();
    }

    private static boolean tesseractIsInstalled() {
        try {
            return new ProcessBuilder("tesseract", "--version").start().waitFor() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
