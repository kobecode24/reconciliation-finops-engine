package com.finops.worker.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for pgvector semantic cache — validates vector math
 * operations against real PostgreSQL with the vector extension.
 *
 * <p><strong>WARNING:</strong> This test MUST use {@code pgvector/pgvector:pg17}
 * via {@link AbstractIntegrationTest}. Vanilla PostgreSQL does NOT support
 * the {@code vector} data type or {@code <=>} cosine distance operator.
 *
 * <p>Uses direct JdbcTemplate SQL instead of the {@code SemanticCache} service
 * to isolate vector math validation from application logic.
 *
 * <p>Key validations:
 * <ul>
 *   <li>T6.1: Cache HIT — similar embedding returns stored entropy</li>
 *   <li>T6.2: Cache MISS — orthogonal embedding returns empty</li>
 *   <li>T6.3: Upsert idempotency — ON CONFLICT increments hit_count</li>
 *   <li>T6.4: LRU eviction — stale entries cleaned up</li>
 * </ul>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JacksonAutoConfiguration.class)
class SemanticCacheIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanTable() {
        // Ensure clean state — semantic_cache table is created by Liquibase
        try {
            jdbcTemplate.update("DELETE FROM semantic_cache");
        } catch (Exception e) {
            // Table might not exist yet on first run — Liquibase creates it
        }
    }

    @Test
    @DisplayName("T6.1: Cache HIT — similar embedding (>95% cosine similarity) returns stored entropy")
    void cacheHitWithSimilarEmbedding() {
        // Insert a 384-dim embedding
        float[] original = new float[384];
        Arrays.fill(original, 0.5f);
        String vectorLiteral = floatArrayToVectorLiteral(original);

        jdbcTemplate.update("""
            INSERT INTO semantic_cache (reasoning_hash, embedding, reasoning_text, entropy_score)
            VALUES (?, ?::vector, ?, ?)
            """,
            "test-hash-001", vectorLiteral, "Test reasoning for cache hit", 0.25);

        // Query with a slightly perturbed vector (cosine similarity > 0.95)
        float[] similar = original.clone();
        similar[0] = 0.51f;  // Tiny perturbation
        similar[1] = 0.49f;
        String similarLiteral = floatArrayToVectorLiteral(similar);

        List<Double> results = jdbcTemplate.query("""
            SELECT entropy_score
            FROM semantic_cache
            WHERE 1 - (embedding <=> ?::vector) >= 0.95
            ORDER BY embedding <=> ?::vector
            LIMIT 1
            """,
            (rs, rowNum) -> rs.getDouble("entropy_score"),
            similarLiteral, similarLiteral);

        assertThat(results).isNotEmpty();
        assertThat(results.getFirst()).isCloseTo(0.25, org.assertj.core.data.Offset.offset(0.01));
    }

    @Test
    @DisplayName("T6.2: Cache MISS — orthogonal embedding returns no results")
    void cacheMissWithDifferentEmbedding() {
        // Insert a uniform embedding
        float[] stored = new float[384];
        Arrays.fill(stored, 0.5f);
        String storedLiteral = floatArrayToVectorLiteral(stored);

        jdbcTemplate.update("""
            INSERT INTO semantic_cache (reasoning_hash, embedding, reasoning_text, entropy_score)
            VALUES (?, ?::vector, ?, ?)
            """,
            "test-hash-002", storedLiteral, "Stored reasoning", 0.50);

        // Query with a very different embedding
        float[] different = new float[384];
        Arrays.fill(different, -0.5f);  // All negative — orthogonal to all positive
        String differentLiteral = floatArrayToVectorLiteral(different);

        List<Double> results = jdbcTemplate.query("""
            SELECT entropy_score
            FROM semantic_cache
            WHERE 1 - (embedding <=> ?::vector) >= 0.95
            LIMIT 1
            """,
            (rs, rowNum) -> rs.getDouble("entropy_score"),
            differentLiteral);

        assertThat(results).isEmpty();
    }

    @Test
    @DisplayName("T6.3: Upsert idempotency — ON CONFLICT increments hit_count")
    void upsertIdempotency() {
        float[] embedding = new float[384];
        Arrays.fill(embedding, 0.3f);
        String vectorLiteral = floatArrayToVectorLiteral(embedding);

        String hash = "upsert-test-hash";

        // First insert
        jdbcTemplate.update("""
            INSERT INTO semantic_cache (reasoning_hash, embedding, reasoning_text, entropy_score)
            VALUES (?, ?::vector, ?, ?)
            ON CONFLICT (reasoning_hash) DO UPDATE
            SET hit_count = semantic_cache.hit_count + 1,
                last_accessed = NOW()
            """,
            hash, vectorLiteral, "Upsert test", 0.35);

        // Second insert (same hash) — should increment hit_count
        jdbcTemplate.update("""
            INSERT INTO semantic_cache (reasoning_hash, embedding, reasoning_text, entropy_score)
            VALUES (?, ?::vector, ?, ?)
            ON CONFLICT (reasoning_hash) DO UPDATE
            SET hit_count = semantic_cache.hit_count + 1,
                last_accessed = NOW()
            """,
            hash, vectorLiteral, "Upsert test", 0.35);

        Integer hitCount = jdbcTemplate.queryForObject(
            "SELECT hit_count FROM semantic_cache WHERE reasoning_hash = ?",
            Integer.class, hash);

        assertThat(hitCount).isEqualTo(1); // Starts at 0, two conflicting inserts → incremented twice for a net of 2? 
        // Actually: first insert creates with hit_count=0 (default), 
        // ON CONFLICT doesn't trigger on first insert.
        // Second insert triggers ON CONFLICT → hit_count = 0 + 1 = 1
        assertThat(hitCount).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("T6.4: LRU eviction — entries older than 7 days are deleted")
    void lruEviction() {
        float[] embedding = new float[384];
        Arrays.fill(embedding, 0.1f);
        String vectorLiteral = floatArrayToVectorLiteral(embedding);

        // Insert with artificially old last_accessed
        jdbcTemplate.update("""
            INSERT INTO semantic_cache (reasoning_hash, embedding, reasoning_text, entropy_score, last_accessed)
            VALUES (?, ?::vector, ?, ?, NOW() - INTERVAL '8 days')
            """,
            "stale-hash", vectorLiteral, "Stale reasoning", 0.90);

        // Verify the entry exists
        Integer countBefore = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM semantic_cache WHERE reasoning_hash = ?",
            Integer.class, "stale-hash");
        assertThat(countBefore).isEqualTo(1);

        // Evict stale entries
        int evicted = jdbcTemplate.update(
            "DELETE FROM semantic_cache WHERE last_accessed < NOW() - INTERVAL '7 days'");

        assertThat(evicted).isGreaterThanOrEqualTo(1);

        // Verify the stale entry is gone
        Integer countAfter = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM semantic_cache WHERE reasoning_hash = ?",
            Integer.class, "stale-hash");
        assertThat(countAfter).isEqualTo(0);
    }

    /**
     * Converts a float[] to PostgreSQL vector literal format: "[0.5,0.3,...]"
     */
    private String floatArrayToVectorLiteral(float[] embedding) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(embedding[i]);
        }
        sb.append("]");
        return sb.toString();
    }
}
