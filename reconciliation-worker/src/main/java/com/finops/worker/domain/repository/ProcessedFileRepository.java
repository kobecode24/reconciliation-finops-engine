package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.ProcessedFile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Repository for the file processing registry (SHA-256 dedup).
 */
public interface ProcessedFileRepository extends JpaRepository<ProcessedFile, UUID> {

    /**
     * Check if a file with this SHA-256 hash has already been processed.
     */
    boolean existsBySha256Hash(String sha256Hash);

    /**
     * Check if a file with this exact name has been processed.
     */
    boolean existsByFileName(String fileName);
}
