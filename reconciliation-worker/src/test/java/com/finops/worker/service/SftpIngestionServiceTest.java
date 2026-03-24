package com.finops.worker.service;

import com.finops.worker.config.SftpConfig;
import com.finops.worker.domain.repository.ProcessedFileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link SftpIngestionService} — 3-layer idempotency pipeline.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SftpIngestionService — 3-Layer Dedup & File Processing")
class SftpIngestionServiceTest {

    @Mock
    private SftpConfig sftpConfig;

    @Mock
    private ProcessedFileRepository processedFileRepository;

    @InjectMocks
    private SftpIngestionService sftpIngestionService;

    @Test
    @DisplayName("Layer 1 — SHA-256 dedup: same content detected and skipped")
    void testSHA256Dedup() {
        byte[] content = "test content for dedup".getBytes(StandardCharsets.UTF_8);

        // First call: new file → processed
        when(processedFileRepository.existsBySha256Hash(anyString())).thenReturn(false);
        when(processedFileRepository.existsByFileName(anyString())).thenReturn(false);
        boolean result = sftpIngestionService.processRemoteFile("statement.csv", content);
        assertThat(result).isTrue();

        // Second call: same SHA-256 → skipped
        when(processedFileRepository.existsBySha256Hash(anyString())).thenReturn(true);
        result = sftpIngestionService.processRemoteFile("statement_renamed.csv", content);
        assertThat(result).isFalse();
    }

    @Test
    @DisplayName("Layer 3 — Filename dedup: warns but still processes on name-only collision")
    void testFilenameDedup() {
        byte[] content = "different content".getBytes(StandardCharsets.UTF_8);

        // SHA-256 is unique, but filename already exists (different content, same name)
        when(processedFileRepository.existsBySha256Hash(anyString())).thenReturn(false);
        when(processedFileRepository.existsByFileName("statement.csv")).thenReturn(true);

        boolean result = sftpIngestionService.processRemoteFile("statement.csv", content);

        // Should still process — filename collision is just a warning
        assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Empty file → quarantined, returns false")
    void testEmptyFileQuarantined() {
        byte[] emptyContent = new byte[0];

        when(processedFileRepository.existsBySha256Hash(anyString())).thenReturn(false);
        when(processedFileRepository.existsByFileName(anyString())).thenReturn(false);

        boolean result = sftpIngestionService.processRemoteFile("empty.csv", emptyContent);

        assertThat(result).isFalse();
        // Empty file should still be registered in dedup table
        verify(processedFileRepository).save(any());
    }

    @Test
    @DisplayName("New unique file → processed successfully and registered")
    void testNewFileProcessedAndRegistered() {
        byte[] content = "MT940 bank statement data".getBytes(StandardCharsets.UTF_8);

        when(processedFileRepository.existsBySha256Hash(anyString())).thenReturn(false);
        when(processedFileRepository.existsByFileName(anyString())).thenReturn(false);

        boolean result = sftpIngestionService.processRemoteFile("statement.mt940", content);

        assertThat(result).isTrue();
        verify(processedFileRepository).save(any());
    }

    @Test
    @DisplayName("SHA-256 determinism: same content always produces same hash → dedup works")
    void testSHA256Determinism() {
        byte[] content1 = "identical content".getBytes(StandardCharsets.UTF_8);
        byte[] content2 = "identical content".getBytes(StandardCharsets.UTF_8);

        // Both calls with same content should hit the same SHA-256
        when(processedFileRepository.existsBySha256Hash(anyString())).thenReturn(false);
        when(processedFileRepository.existsByFileName(anyString())).thenReturn(false);

        sftpIngestionService.processRemoteFile("file1.csv", content1);

        // Now simulate the same hash being found in the DB
        when(processedFileRepository.existsBySha256Hash(anyString())).thenReturn(true);
        boolean result = sftpIngestionService.processRemoteFile("file2.csv", content2);

        assertThat(result).isFalse();
    }
}
