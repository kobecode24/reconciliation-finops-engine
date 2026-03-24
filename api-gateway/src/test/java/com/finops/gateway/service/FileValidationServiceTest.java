package com.finops.gateway.service;

import com.finops.gateway.exception.FileValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for FileValidationService — no Spring context needed.
 * Uses mocked FilePart (WebFlux) instead of MockMultipartFile (MVC).
 */
class FileValidationServiceTest {

    private FileValidationService service;

    @BeforeEach
    void setUp() {
        service = new FileValidationService();
    }

    /**
     * Helper to create a mocked FilePart with the given filename and content type.
     */
    private FilePart mockFilePart(String filename, String contentType) {
        FilePart filePart = mock(FilePart.class);
        when(filePart.filename()).thenReturn(filename);

        HttpHeaders headers = new HttpHeaders();
        if (contentType != null) {
            headers.setContentType(MediaType.parseMediaType(contentType));
        }
        when(filePart.headers()).thenReturn(headers);
        when(filePart.content()).thenReturn(Flux.empty());

        return filePart;
    }

    @Nested
    @DisplayName("File Validation")
    class FileValidation {

        @Test
        @DisplayName("should accept valid CSV file")
        void shouldAcceptValidCsv() {
            FilePart filePart = mockFilePart("transactions.csv", "text/csv");
            service.validate(filePart);
            // No exception = success
        }

        @Test
        @DisplayName("should accept valid XLSX file")
        void shouldAcceptValidXlsx() {
            FilePart filePart = mockFilePart("transactions.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            service.validate(filePart);
        }

        @Test
        @DisplayName("should reject null file")
        void shouldRejectNullFile() {
            assertThatThrownBy(() -> service.validate(null))
                    .isInstanceOf(FileValidationException.class)
                    .hasMessageContaining("required");
        }

        @Test
        @DisplayName("should reject unsupported extension")
        void shouldRejectUnsupportedExtension() {
            FilePart filePart = mockFilePart("data.pdf", "application/pdf");

            assertThatThrownBy(() -> service.validate(filePart))
                    .isInstanceOf(FileValidationException.class)
                    .hasMessageContaining("Unsupported file extension");
        }

        @Test
        @DisplayName("should reject file without extension")
        void shouldRejectFileWithoutExtension() {
            FilePart filePart = mockFilePart("noextension", "text/csv");

            assertThatThrownBy(() -> service.validate(filePart))
                    .isInstanceOf(FileValidationException.class)
                    .hasMessageContaining("valid extension");
        }
    }

    @Nested
    @DisplayName("File Type Extraction")
    class FileTypeExtraction {

        @Test
        @DisplayName("should extract CSV type")
        void shouldExtractCsvType() {
            assertThat(service.extractFileType("report.csv")).isEqualTo("CSV");
        }

        @Test
        @DisplayName("should extract XLSX type")
        void shouldExtractXlsxType() {
            assertThat(service.extractFileType("report.xlsx")).isEqualTo("XLSX");
        }

        @Test
        @DisplayName("should normalize XLS to XLSX")
        void shouldNormalizeXls() {
            assertThat(service.extractFileType("report.xls")).isEqualTo("XLSX");
        }

        @Test
        @DisplayName("should return UNKNOWN for null filename")
        void shouldReturnUnknownForNull() {
            assertThat(service.extractFileType(null)).isEqualTo("UNKNOWN");
        }
    }
}
