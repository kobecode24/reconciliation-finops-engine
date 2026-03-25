package com.finops.worker.service;

import com.pgvector.PGvector;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Semantic Cache — pgvector-based similarity cache for AI reasoning deduplication.
 *
 * <p><strong>Boss-Level Trap #2 (Fact-Checked):</strong>
 * JDBC does NOT support {@code float[]} → {@code vector} casting natively.
 * Sending {@code Arrays.toString(embedding)} or raw {@code float[]} to a
 * PreparedStatement causes {@code PSQLException: column 'embedding' is of
 * type vector but expression is of type character varying}.
 *
 * <p><strong>FIX:</strong> Uses {@code com.pgvector:pgvector:0.1.6} which provides
 * the {@link PGvector} wrapper class. This class implements the proper JDBC
 * type registration required by the vector extension.
 *
 * @see <a href="https://github.com/pgvector/pgvector-java">pgvector-java GitHub</a>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SemanticCache {

    private final JdbcTemplate jdbcTemplate;

    /** Cosine similarity threshold: 0.95 = 95% similar reasoning */
    private static final double SIMILARITY_THRESHOLD = 0.95;

    /**
     * Look up cached entropy score by embedding similarity.
     *
     * @param embedding 384-dimensional float array from MiniLM-L6-v2
     * @return cached entropy score if similar reasoning exists, empty otherwise
     */
    public Optional<Double> findSimilar(float[] embedding) {
        try {
            // ═══ Boss-Level Trap #2 FIX: PGvector wrapper instead of raw float[] ═══
            PGvector vector = new PGvector(embedding);

            List<Double> results = jdbcTemplate.query(
                """
                SELECT entropy_score
                FROM semantic_cache
                WHERE 1 - (embedding <=> ?::vector) >= ?
                ORDER BY embedding <=> ?::vector
                LIMIT 1
                """,
                (rs, rowNum) -> rs.getDouble("entropy_score"),
                vector, SIMILARITY_THRESHOLD, vector
            );

            if (!results.isEmpty()) {
                // Update hit count and last accessed
                jdbcTemplate.update(
                    """
                    UPDATE semantic_cache
                    SET hit_count = hit_count + 1, last_accessed = NOW()
                    WHERE 1 - (embedding <=> ?::vector) >= ?
                    LIMIT 1
                    """,
                    vector, SIMILARITY_THRESHOLD
                );
                log.debug("Semantic cache HIT: entropy={}", results.getFirst());
                return Optional.of(results.getFirst());
            }

            log.debug("Semantic cache MISS");
            return Optional.empty();

        } catch (Exception e) {
            log.warn("Semantic cache lookup failed (graceful degradation): {}", e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Store a new reasoning + embedding + entropy score in the cache.
     *
     * @param reasoning    AI reasoning text
     * @param embedding    384-dimensional float array
     * @param entropyScore computed semantic entropy
     */
    public void store(String reasoning, float[] embedding, double entropyScore) {
        try {
            String hash = sha256(reasoning);
            PGvector vector = new PGvector(embedding);

            jdbcTemplate.update(
                """
                INSERT INTO semantic_cache (reasoning_hash, embedding, reasoning_text, entropy_score)
                VALUES (?, ?::vector, ?, ?)
                ON CONFLICT (reasoning_hash) DO UPDATE
                SET hit_count = semantic_cache.hit_count + 1,
                    last_accessed = NOW()
                """,
                hash, vector, reasoning, entropyScore
            );

            log.debug("Semantic cache STORE: hash={}, entropy={}", hash.substring(0, 8), entropyScore);
        } catch (Exception e) {
            log.warn("Semantic cache store failed (non-fatal): {}", e.getMessage());
        }
    }

    /**
     * Evict stale cache entries (unused for > 7 days).
     *
     * @return number of evicted entries
     */
    public int evictStale() {
        return jdbcTemplate.update(
            "DELETE FROM semantic_cache WHERE last_accessed < NOW() - INTERVAL '7 days'"
        );
    }

    private String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }
}
