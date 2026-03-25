--liquibase formatted sql
--changeset finops:016-create-semantic-cache

-- ═══════════════════════════════════════════════════════════════
--  Phase 4: Semantic Entropy — Vector Similarity Cache
--  Uses pgvector extension for embedding storage and IVFFlat indexing.
--
--  Boss-Level Trap #2 (Fact-Checked): pgvector JDBC integration
--  requires com.pgvector:pgvector:0.1.6 + PGvector wrapper objects.
--  Raw float[] or Arrays.toString() causes PSQLException.
-- ═══════════════════════════════════════════════════════════════

-- Enable pgvector extension (requires pgvector/pgvector:pg17 Docker image)
CREATE EXTENSION IF NOT EXISTS vector;

-- Semantic cache table: stores AI reasoning embeddings for deduplication
CREATE TABLE IF NOT EXISTS semantic_cache (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reasoning_hash  VARCHAR(64)  NOT NULL UNIQUE,    -- SHA-256 of AI reasoning text
    embedding       vector(384)  NOT NULL,           -- MiniLM-L6-v2 output dimension
    reasoning_text  TEXT         NOT NULL,            -- original AI reasoning for audit
    entropy_score   DECIMAL(10,6),                   -- computed semantic entropy
    hit_count       INTEGER      NOT NULL DEFAULT 0, -- cache hit counter for LRU analysis
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    last_accessed   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- IVFFlat index: approximate nearest neighbor search (lists=100 for 10K+ rows)
-- Cosine distance: best for normalized text embeddings
CREATE INDEX IF NOT EXISTS idx_semantic_cache_embedding
ON semantic_cache USING ivfflat (embedding vector_cosine_ops) WITH (lists = 100);

-- B-tree index for hash lookups
CREATE INDEX IF NOT EXISTS idx_semantic_cache_hash ON semantic_cache (reasoning_hash);

-- Partial index for LRU eviction (entries accessed > 7 days ago)
CREATE INDEX IF NOT EXISTS idx_semantic_cache_lru
ON semantic_cache (last_accessed) WHERE last_accessed < NOW() - INTERVAL '7 days';

COMMENT ON TABLE semantic_cache IS 'Phase 4: Semantic entropy cache — pgvector cosine similarity (Boss-Level Trap #2)';
