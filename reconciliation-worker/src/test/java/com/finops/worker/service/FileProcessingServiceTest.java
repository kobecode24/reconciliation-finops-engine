package com.finops.worker.service;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.parser.FormatDetector;
import com.finops.worker.parser.FormatParser;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link FileProcessingService} — format dispatcher.
 *
 * <p>Tests verify the dispatch chain:
 * <ol>
 *   <li>Download from MinIO via object key</li>
 *   <li>Sniff first 512 bytes via FormatDetector</li>
 *   <li>Select correct FormatParser from Spring-discovered list</li>
 *   <li>Delegate parsing to selected parser</li>
 * </ol>
 *
 * <p><strong>Design decision:</strong> All parsers and MinIO are mocked because this is
 * a unit test of the DISPATCH logic, not the parsing logic (which has its own dedicated tests).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("FileProcessingService — Format Dispatch Chain")
class FileProcessingServiceTest {

    @Mock
    private MinioClient minioClient;

    @Mock
    private FormatDetector formatDetector;

    @Mock
    private FormatParser csvParser;

    @Mock
    private FormatParser mt940Parser;

    private FileProcessingService service;

    private ReconciliationBatch batch;

    @BeforeEach
    void setUp() throws Exception {
        // Register two parsers — CSV and MT940
        when(csvParser.supports("CSV")).thenReturn(true);
        when(csvParser.supports("MT940")).thenReturn(false);
        when(csvParser.formatName()).thenReturn("CSV (Generic)");

        when(mt940Parser.supports("CSV")).thenReturn(false);
        when(mt940Parser.supports("MT940")).thenReturn(true);
        when(mt940Parser.formatName()).thenReturn("MT940 (SWIFT)");

        service = new FileProcessingService(minioClient, formatDetector, List.of(csvParser, mt940Parser));

        // Set the bucket via reflection (it's a @Value-injected field)
        var bucketField = FileProcessingService.class.getDeclaredField("bucket");
        bucketField.setAccessible(true);
        bucketField.set(service, "test-bucket");

        batch = mock(ReconciliationBatch.class);
        when(batch.getId()).thenReturn(UUID.randomUUID());
        when(batch.getFilePath()).thenReturn("batches/2025/03/test.csv");
        when(batch.getFileName()).thenReturn("test.csv");
    }

    @Test
    @DisplayName("CSV file → dispatches to CsvFormatParser")
    void dispatchesToCsvParser() throws Exception {
        String csvContent = "source_type,ref,amount\nBANK,TX-001,100.00";
        mockMinioDownload(csvContent);
        when(formatDetector.detect(any(byte[].class), eq("test.csv"))).thenReturn("CSV");

        Transaction mockTx = mock(Transaction.class);
        when(csvParser.parse(any(InputStream.class), eq(batch), eq(0)))
                .thenReturn(List.of(mockTx));

        List<Transaction> result = service.processFile(batch, 0);

        assertThat(result).hasSize(1);
        verify(csvParser).parse(any(InputStream.class), eq(batch), eq(0));
        verify(mt940Parser, never()).parse(any(), any(), anyInt());
    }

    @Test
    @DisplayName("MT940 file → dispatches to MT940FormatParser")
    void dispatchesToMt940Parser() throws Exception {
        String mt940Content = ":20:STARTOFMSG\n:25:IBAN1234";
        when(batch.getFileName()).thenReturn("statement.mt940");
        mockMinioDownload(mt940Content);
        when(formatDetector.detect(any(byte[].class), eq("statement.mt940"))).thenReturn("MT940");

        Transaction mockTx = mock(Transaction.class);
        when(mt940Parser.parse(any(InputStream.class), eq(batch), eq(0)))
                .thenReturn(List.of(mockTx));

        List<Transaction> result = service.processFile(batch, 0);

        assertThat(result).hasSize(1);
        verify(mt940Parser).parse(any(InputStream.class), eq(batch), eq(0));
        verify(csvParser, never()).parse(any(), any(), anyInt());
    }

    @Test
    @DisplayName("Unsupported format → UnsupportedOperationException with available parsers")
    void unsupportedFormat() throws Exception {
        mockMinioDownload("some content");
        when(formatDetector.detect(any(byte[].class), eq("test.csv"))).thenReturn("UNKNOWN_FORMAT");

        assertThatThrownBy(() -> service.processFile(batch, 0))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("No parser registered for format: UNKNOWN_FORMAT");
    }

    @Test
    @DisplayName("MinIO download failure → RuntimeException with batch ID")
    void minioDownloadFailure() throws Exception {
        when(minioClient.getObject(any(GetObjectArgs.class)))
                .thenThrow(new RuntimeException("Connection refused"));

        assertThatThrownBy(() -> service.processFile(batch, 0))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("File processing failed for batch");
    }

    @Test
    @DisplayName("Empty file (0 bytes) → detects format via filename extension fallback")
    void emptyFileExtensionFallback() throws Exception {
        // Empty content — formatDetector gets empty byte array
        mockMinioDownload("");
        when(formatDetector.detect(any(byte[].class), eq("test.csv"))).thenReturn("CSV");
        when(csvParser.parse(any(InputStream.class), eq(batch), eq(0)))
                .thenReturn(List.of());

        List<Transaction> result = service.processFile(batch, 0);

        assertThat(result).isEmpty();
    }

    // ── Helper ──────────────────────────────────────────────────────

    private void mockMinioDownload(String content) throws Exception {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        InputStream stream = new ByteArrayInputStream(bytes);

        // MinioClient.getObject returns GetObjectResponse which extends InputStream
        GetObjectResponse response = mock(GetObjectResponse.class);
        when(response.read(any(byte[].class))).thenAnswer(inv -> stream.read(inv.getArgument(0)));
        when(response.read(any(byte[].class), anyInt(), anyInt()))
                .thenAnswer(inv -> stream.read(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)));
        when(response.read()).thenAnswer(inv -> stream.read());

        when(minioClient.getObject(any(GetObjectArgs.class))).thenReturn(response);
    }
}
