package com.finops.worker.service;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.enums.BatchStatus;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.matching.Side;
import com.finops.worker.parser.StatementFormatException;
import com.finops.worker.parser.StatementParser;
import com.finops.worker.storage.ObjectStorage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StatementImportServiceTest {

    private static final Path SAMPLES = Path.of("src/test/resources/synthetic");

    private final ObjectStorage storage = mock(ObjectStorage.class);

    @ParameterizedTest
    @ValueSource(strings = {"CAMT053/synthetic-bank-42.xml", "XLSX/synthetic-bank-42.xlsx", "MT940/synthetic-bank-42.sta", "BAI2/synthetic-bank-42.bai"})
    @DisplayName("a connection to the storage that breaks is no wrong file, the import has to be tried again")
    void brokenConnection(String sample) throws IOException {
        assertThatExceptionOfType(IOException.class).isThrownBy(() -> importOf(sample, Files.readAllBytes(SAMPLES.resolve(sample)), true))
                .withStackTraceContaining("Premature end");
    }

    @Test
    @DisplayName("the same in the middle of a long CSV")
    void brokenConnectionInCsv() {
        assertThatExceptionOfType(IOException.class).isThrownBy(() -> importOf("ledger.csv", csv("12.50"), true))
                .withStackTraceContaining("Premature end");
    }

    @Test
    @DisplayName("a file that arrives completely and is wrong is refused")
    void wrongFile() {
        assertThatExceptionOfType(StatementFormatException.class).isThrownBy(() -> importOf("ledger.csv", csv("twelve"), false))
                .withMessageContaining("Line 2");
    }

    private static byte[] csv(String amount) {
        return IntStream.range(0, 20_000).mapToObj(i -> "2026-03-01," + amount + ",EUR,\"R-" + i + "\"")
                .collect(Collectors.joining("\n", "date,amount,currency,reference\n", "\n")).getBytes(StandardCharsets.UTF_8);
    }

    /** @param breaks the last part of the file never arrives */
    private void importOf(String name, byte[] content, boolean breaks) throws IOException {
        ReconciliationBatch batch = new ReconciliationBatch();
        batch.setId(UUID.randomUUID());
        batch.setStatus(BatchStatus.PROCESSING);
        batch.setSide(Side.ERP);
        batch.setFileName(Path.of(name).getFileName().toString());
        batch.setFilePath(name);
        BatchRepository batches = mock(BatchRepository.class);
        when(batches.findById(batch.getId())).thenReturn(Optional.of(batch));
        when(storage.open(any())).thenReturn(breaks
                ? new SequenceInputStream(new ByteArrayInputStream(content, 0, content.length - 200), new Broken())
                : new ByteArrayInputStream(content));
        try (var context = new AnnotationConfigApplicationContext("com.finops.worker.parser")) {
            new StatementImportService(batches, null, storage, mock(JdbcTemplate.class), null, new JsonMapper(), null,
                    List.copyOf(context.getBeansOfType(StatementParser.class).values()), null, null).importFile(batch.getId());
        }
    }

    private static final class Broken extends InputStream {
        @Override
        public int read() throws IOException {
            throw new IOException("Premature end of the file");
        }
    }
}
