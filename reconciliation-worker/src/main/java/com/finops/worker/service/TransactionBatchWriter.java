package com.finops.worker.service;

import com.finops.worker.domain.entity.Transaction;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * High-performance JDBC batch writer for Transaction entities.
 *
 * <p><strong>Change 7 — JdbcTemplate Bypass of Hibernate PersistenceContext:</strong>
 * This service completely bypasses Hibernate's first-level cache by communicating
 * directly with the JDBC driver via {@code PreparedStatement.addBatch()}. There is
 * no managed state, no dirty checking, no proxy generation. As a result:
 * <ul>
 *   <li>{@code EntityManager.flush()} is structurally obsolete — nothing to synchronize.</li>
 *   <li>{@code EntityManager.clear()} is mathematically meaningless — nothing to detach.</li>
 * </ul>
 *
 * <p><strong>Idempotency via Deterministic UUIDv5:</strong>
 * Instead of {@code UUID.randomUUID()} (which defeats conflict detection on retry),
 * this writer generates UUIDv5 (SHA-1) from immutable business columns:
 * {@code batch_id + source_type + transaction_ref + amount + transaction_date}.
 * Same CSV payload → same UUID on every Temporal retry → PostgreSQL's
 * {@code ON CONFLICT (id) DO NOTHING} silently absorbs duplicates.
 *
 * <p><strong>Performance:</strong> Combined with {@code reWriteBatchedInserts=true},
 * the JDBC driver rewrites batched statements into a single multi-row
 * {@code INSERT ... VALUES (...), (...), (...)}, yielding 2-3x additional throughput.
 *
 * @see <a href="https://tools.ietf.org/html/rfc4122#section-4.3">RFC 4122 §4.3 — UUIDv5</a>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TransactionBatchWriter {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    /**
     * Fixed namespace UUID for FinOps transaction identity generation.
     * This is the RFC 4122 DNS namespace — used as the salt for SHA-1 hashing.
     */
    private static final UUID FINOPS_NAMESPACE =
            UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");

    /**
     * Idempotent INSERT with ON CONFLICT DO NOTHING.
     * <p>When Temporal retries after a worker crash, the deterministic UUIDv5
     * will collide with the existing row's primary key, and PostgreSQL will
     * silently skip the duplicate without throwing a constraint violation.
     */
    private static final String INSERT_SQL = """
        INSERT INTO transactions (row_id, logical_transaction_id, batch_id,
                                  source_type, transaction_ref,
                                  amount, currency, transaction_date,
                                  counterparty, description, match_status,
                                  raw_data, created_at, valid_from, uploaded_by)
        VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
        ON CONFLICT (row_id) DO NOTHING
        """;

    /**
     * Persists a batch of transactions using raw JDBC batch execution.
     *
     * <p>Each transaction receives a deterministic UUIDv5 derived from its
     * immutable business columns. The ON CONFLICT clause ensures idempotency
     * during Temporal activity retries.
     *
     * @param transactions the parsed transactions to persist
     */
    public void batchInsert(List<Transaction> transactions) {
        if (transactions.isEmpty()) {
            return;
        }

        jdbcTemplate.batchUpdate(INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                Transaction tx = transactions.get(i);

                // CRITICAL: Deterministic UUIDv5 — same CSV row = same UUID on every retry
                UUID deterministicId = generateDeterministicId(tx);

                ps.setObject(1, deterministicId.toString());                          // row_id (PK)
                ps.setObject(2, tx.getLogicalTransactionId() != null
                        ? tx.getLogicalTransactionId().toString()
                        : deterministicId.toString());                                // logical_transaction_id
                ps.setObject(3, tx.getBatch().getId().toString());                    // batch_id
                ps.setString(4, tx.getSourceType());                                  // source_type
                ps.setString(5, tx.getTransactionRef());                              // transaction_ref
                ps.setBigDecimal(6, tx.getAmount());                                  // amount
                ps.setString(7, tx.getCurrency());                                    // currency
                ps.setObject(8, java.sql.Date.valueOf(tx.getTransactionDate()));       // transaction_date
                ps.setString(9, tx.getCounterparty());                                // counterparty
                ps.setString(10, tx.getDescription());                                // description
                ps.setString(11, tx.getMatchStatus().name());                         // match_status
                ps.setString(12, serializeRawData(tx));                               // raw_data
                ps.setTimestamp(13, Timestamp.from(
                        tx.getCreatedAt() != null ? tx.getCreatedAt() : Instant.now())); // created_at
                ps.setTimestamp(14, Timestamp.from(
                        tx.getValidFrom() != null ? tx.getValidFrom()
                                : tx.getTransactionDate().atStartOfDay(
                                        java.time.ZoneOffset.UTC).toInstant()));      // valid_from
                ps.setString(15, tx.getUploadedBy() != null ? tx.getUploadedBy()
                        : tx.getBatch().getUploadedBy());                             // uploaded_by (SoD)
            }

            @Override
            public int getBatchSize() {
                return transactions.size();
            }
        });

        log.debug("JDBC batch inserted {} transactions (ON CONFLICT DO NOTHING)",
                transactions.size());
    }

    /**
     * Generates a deterministic UUIDv5 (SHA-1) from immutable business columns.
     *
     * <p>The hash payload is: {@code batch_id|source_type|transaction_ref|amount|transaction_date}
     * <p>The same row of the same batch always produces the same UUID, regardless of which
     * Temporal worker processes it or how many retries occur. The batch ID is part of the
     * hash so that the same row in a different batch is stored instead of being silently
     * skipped by {@code ON CONFLICT DO NOTHING}.
     *
     * <p><strong>IMPORTANT:</strong> Java's {@code UUID.nameUUIDFromBytes()} generates
     * UUIDv3 (MD5), NOT UUIDv5 (SHA-1). This method implements RFC 4122 §4.3 UUIDv5
     * correctly using SHA-1.
     *
     * @param tx the transaction to generate a deterministic ID for
     * @return a UUIDv5 that is identical for identical business payloads
     */
    UUID generateDeterministicId(Transaction tx) {
        String payload = tx.getBatch().getId() + "|"
                + tx.getSourceType() + "|"
                + tx.getTransactionRef() + "|"
                + tx.getAmount().toPlainString() + "|"
                + tx.getTransactionDate().toString();

        return uuidV5(FINOPS_NAMESPACE, payload);
    }

    /**
     * RFC 4122 §4.3 — UUIDv5 (SHA-1 Name-Based UUID).
     *
     * <p>Java's standard library only provides {@code UUID.nameUUIDFromBytes()} which
     * implements UUIDv3 (MD5). This method implements the correct UUIDv5 algorithm:
     * <ol>
     *   <li>Convert the namespace UUID to 16 bytes (MSB + LSB)</li>
     *   <li>Concatenate namespace bytes + name bytes</li>
     *   <li>Hash with SHA-1 (produces 20 bytes)</li>
     *   <li>Take the first 16 bytes</li>
     *   <li>Set version bits to 5 (byte 6: xxxx → 0101)</li>
     *   <li>Set variant bits to RFC 4122 (byte 8: xx → 10)</li>
     * </ol>
     *
     * @param namespace the namespace UUID (salt)
     * @param name      the name string to hash
     * @return a UUIDv5 that is deterministic for the same namespace + name
     */
    static UUID uuidV5(UUID namespace, String name) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");

            // Step 1-2: Digest namespace UUID bytes + name bytes
            ByteBuffer nsBytes = ByteBuffer.wrap(new byte[16]);
            nsBytes.putLong(namespace.getMostSignificantBits());
            nsBytes.putLong(namespace.getLeastSignificantBits());
            sha1.update(nsBytes.array());
            sha1.update(name.getBytes(StandardCharsets.UTF_8));

            byte[] hash = sha1.digest(); // 20 bytes from SHA-1

            // Step 5: Set version to 5 — clear bits 4-7 of byte 6, then set to 0101
            hash[6] &= 0x0F;
            hash[6] |= 0x50; // Version 5

            // Step 6: Set variant to RFC 4122 — clear bits 6-7 of byte 8, then set to 10
            hash[8] &= 0x3F;
            hash[8] |= (byte) 0x80; // Variant 10xxxxxx

            // Step 4: Take first 16 bytes and construct UUID
            ByteBuffer buf = ByteBuffer.wrap(hash, 0, 16);
            return new UUID(buf.getLong(), buf.getLong());

        } catch (NoSuchAlgorithmException e) {
            // SHA-1 is guaranteed by the Java specification — this cannot happen
            throw new RuntimeException("SHA-1 not available", e);
        }
    }

    /**
     * Serializes the rawData map to a JSON string for the JSONB column.
     */
    private String serializeRawData(Transaction tx) {
        if (tx.getRawData() == null) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(tx.getRawData());
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize rawData for tx={}, using empty JSON", tx.getTransactionRef());
            return "{}";
        }
    }
}
