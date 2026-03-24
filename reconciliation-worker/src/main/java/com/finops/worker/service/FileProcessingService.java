package com.finops.worker.service;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.parser.FormatDetector;
import com.finops.worker.parser.FormatParser;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Downloads batch files from MinIO and delegates parsing to the correct
 * {@link FormatParser} implementation based on auto-detected file format.
 *
 * <p><strong>Phase 2 Refactoring:</strong> This class was previously a monolithic
 * service containing all CSV and XLSX parsing logic. It has been refactored into
 * a <strong>dispatcher</strong> that:
 * <ol>
 *   <li>Downloads the file from MinIO</li>
 *   <li>Sniffs the first 512 bytes via {@link FormatDetector}</li>
 *   <li>Selects the correct {@link FormatParser} from the Spring-discovered list</li>
 *   <li>Delegates parsing to the selected parser</li>
 * </ol>
 *
 * <p>All format-specific parsing logic now lives in dedicated parser classes:
 * {@code CsvFormatParser}, {@code XlsxFormatParser}, {@code MT940FormatParser},
 * {@code BAI2FormatParser}, {@code CAMT053FormatParser}.
 *
 * <p><strong>Backward Compatibility:</strong> The public API ({@link #processFile}
 * and {@link #streamAndPersist}) remains unchanged — all callers (especially
 * {@code ReconciliationActivitiesImpl}) are unaffected.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileProcessingService {

    private static final int HEADER_SNIFF_SIZE = 512;

    private final MinioClient minioClient;
    private final FormatDetector formatDetector;
    private final List<FormatParser> parsers;  // Spring auto-discovers all implementations

    @Value("${minio.bucket}")
    private String bucket;

    /**
     * Downloads a file from MinIO and parses it into Transaction entities.
     * Format is auto-detected from file content (header sniffing).
     *
     * @param batch    the batch containing the MinIO object key
     * @param skipRows number of data rows to skip (checkpoint resumption)
     * @return list of parsed transactions
     */
    public List<Transaction> processFile(ReconciliationBatch batch, int skipRows) {
        String objectKey = batch.getFilePath();
        log.info("Processing file: bucket={}, key={}, skipRows={}", bucket, objectKey, skipRows);

        try (InputStream stream = downloadFromMinIO(objectKey)) {
            // BufferedInputStream supports mark/reset for header sniffing
            BufferedInputStream buffered = new BufferedInputStream(stream, HEADER_SNIFF_SIZE + 1024);
            String format = detectFormat(buffered, batch.getFileName());

            FormatParser parser = findParser(format);
            log.info("Dispatching to parser: {} ({})", parser.formatName(), format);

            return parser.parse(buffered, batch, skipRows);

        } catch (Exception e) {
            log.error("Failed to process file: key={}", objectKey, e);
            throw new RuntimeException("File processing failed for batch " + batch.getId(), e);
        }
    }

    /**
     * Streams file contents through chunk-based parser — flat-memory processing.
     * Format is auto-detected from file content (header sniffing).
     *
     * @param batch         the batch containing the MinIO object key
     * @param skipRows      number of data rows to skip (checkpoint)
     * @param chunkConsumer callback receiving (chunk, absoluteOffset) per flush
     * @return total number of rows successfully parsed
     */
    public int streamAndPersist(ReconciliationBatch batch, int skipRows,
                                BiConsumer<List<Transaction>, Integer> chunkConsumer) {
        String objectKey = batch.getFilePath();
        log.info("Streaming file: bucket={}, key={}, skipRows={}", bucket, objectKey, skipRows);

        try (InputStream stream = downloadFromMinIO(objectKey)) {
            BufferedInputStream buffered = new BufferedInputStream(stream, HEADER_SNIFF_SIZE + 1024);
            String format = detectFormat(buffered, batch.getFileName());

            FormatParser parser = findParser(format);
            log.info("Dispatching to streaming parser: {} ({})", parser.formatName(), format);

            return parser.streamAndPersist(buffered, batch, skipRows, chunkConsumer);

        } catch (Exception e) {
            log.error("Failed to stream file: key={}", objectKey, e);
            throw new RuntimeException("File streaming failed for batch " + batch.getId(), e);
        }
    }

    // ── Private Helpers ──────────────────────────────────────────

    private InputStream downloadFromMinIO(String objectKey) throws Exception {
        return minioClient.getObject(
                GetObjectArgs.builder()
                        .bucket(bucket)
                        .object(objectKey)
                        .build());
    }

    /**
     * Sniff the first 512 bytes of the stream to detect format.
     * Uses mark/reset on BufferedInputStream to avoid consuming data.
     */
    private String detectFormat(BufferedInputStream buffered, String fileName) throws Exception {
        buffered.mark(HEADER_SNIFF_SIZE + 1024);
        byte[] header = new byte[HEADER_SNIFF_SIZE];
        int bytesRead = buffered.read(header);
        buffered.reset();

        if (bytesRead <= 0) {
            log.warn("Empty file, falling back to extension-based detection");
            return formatDetector.detect(new byte[0], fileName);
        }

        byte[] actualHeader = bytesRead < HEADER_SNIFF_SIZE
                ? java.util.Arrays.copyOf(header, bytesRead) : header;

        return formatDetector.detect(actualHeader, fileName);
    }

    /**
     * Find the parser that supports the detected format.
     *
     * @throws UnsupportedOperationException if no parser supports the format
     */
    private FormatParser findParser(String format) {
        return parsers.stream()
                .filter(p -> p.supports(format))
                .findFirst()
                .orElseThrow(() -> new UnsupportedOperationException(
                        "No parser registered for format: " + format
                        + ". Available parsers: " + parsers.stream()
                                .map(FormatParser::formatName)
                                .toList()));
    }
}
