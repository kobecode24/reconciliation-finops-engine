package com.finops.audit.archive;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.GZIPOutputStream;

/**
 * Keeps recent months in the database and moves older ones to object storage, where they stay for
 * the full retention time. Also creates the partitions for the coming months.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditRetentionService {

    private static final int MONTHS_AHEAD = 3;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectStore store;

    @Value("${audit.online-months}")
    private int onlineMonths;

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "${audit.retention.cron}", zone = "UTC")
    public void createPartitions() {
        jdbc.query("SELECT audit_create_partitions(current_date, ?)", rs -> { }, MONTHS_AHEAD);
    }

    @Scheduled(cron = "${audit.retention.cron}", zone = "UTC")
    public void archiveOldMonths() {
        List<LocalDate> months = jdbc.queryForList("SELECT audit_months_to_archive(?)", LocalDate.class, onlineMonths);
        for (LocalDate month : months) {
            archive(month);
        }
    }

    private void archive(LocalDate month) {
        Path file = null;
        try {
            file = Files.createTempFile("audit-", ".jsonl.gz");
            String sha256 = export(month, file);
            // The hash is in the name: if a run failed after the upload, the next one does not
            // collide with the locked object
            String key = "archive/%s-%s.jsonl.gz".formatted(month.toString().substring(0, 7), sha256.substring(0, 12));
            store.put(key, file);
            jdbc.query("SELECT audit_drop_month(?, ?, ?)", rs -> { }, month, key, sha256);
            log.info("Archived audit log of {} to {}", month, key);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not archive the audit log of " + month, e);
        } finally {
            deleteQuietly(file);
        }
    }

    private String export(LocalDate month, Path file) throws IOException {
        MessageDigest sha256 = sha256();
        try (OutputStream out = new DigestOutputStream(Files.newOutputStream(file), sha256);
             BufferedWriter writer = new BufferedWriter(
                     new OutputStreamWriter(new GZIPOutputStream(out), StandardCharsets.UTF_8))) {
            // Inside a transaction PostgreSQL streams the rows instead of loading the whole month
            transaction.executeWithoutResult(status -> jdbc.query(connection -> {
                var statement = connection.prepareStatement("SELECT line FROM audit_export_month(?)");
                statement.setFetchSize(1000);
                statement.setObject(1, month);
                return statement;
            }, rs -> {
                try {
                    writer.write(rs.getString(1));
                    writer.write('\n');
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }));
        }
        return HexFormat.of().formatHex(sha256.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM has it
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            if (file != null) Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Could not delete {}: {}", file, e.getMessage());
        }
    }
}
