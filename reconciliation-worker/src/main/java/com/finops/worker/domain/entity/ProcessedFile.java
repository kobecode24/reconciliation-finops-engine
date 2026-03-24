package com.finops.worker.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * File processing registry entity — prevents duplicate ingestion.
 *
 * <p>Stores the SHA-256 hash of every processed file. Before downloading
 * a new file from SFTP, the hash is checked against this table.
 * If a match is found, the file is skipped (idempotent ingestion).
 */
@Entity
@Table(name = "processed_files")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProcessedFile {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "file_name", nullable = false, length = 500)
    private String fileName;

    @Column(name = "sha256_hash", nullable = false, unique = true, length = 64)
    private String sha256Hash;

    @Column(name = "file_size_bytes", nullable = false)
    private long fileSizeBytes;

    @Column(nullable = false, length = 100)
    @Builder.Default
    private String source = "SFTP";

    @Column(name = "processed_at", nullable = false)
    @Builder.Default
    private LocalDateTime processedAt = LocalDateTime.now();

    @Column(name = "batch_id")
    private UUID batchId;
}
