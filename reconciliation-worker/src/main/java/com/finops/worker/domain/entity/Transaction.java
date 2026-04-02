package com.finops.worker.domain.entity;

import com.finops.worker.domain.enums.MatchStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * JPA entity mapping to the transactions table.
 *
 * <p><strong>Phase 2 — Bitemporal Entity:</strong>
 * <ul>
 *   <li>{@code row_id} is the TRUE database PK (surrogate)</li>
 *   <li>{@code logicalTransactionId} groups all versions of the same business entity</li>
 *   <li>{@code @SQLRestriction} filters ALL JPA queries to current versions only</li>
 *   <li>For historical queries, use {@code HistoricalTransaction} (no restriction)</li>
 * </ul>
 *
 * <p><strong>Execution Trap #1 (Fact-Checked):</strong> Hibernate L1 cache is
 * {@code Map<@Id, Entity>}. If 3 corrections create 3 rows with same id,
 * L1 cache silently overwrites versions. Surrogate {@code row_id} prevents this.
 */
@Entity
@Table(name = "transactions")
@SQLRestriction("system_to = TIMESTAMP WITH TIME ZONE '9999-12-31T23:59:59Z'")  // Viral query prevention (Report 1)
@Getter @Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Transaction {

    // ── Surrogate PK (Execution Trap #1) ─────────────────────────────
    /** True database PK — each version has a unique row_id */
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "row_id")
    private UUID rowId;

    /** Logical entity ID — groups all versions of the same business transaction */
    @Column(name = "logical_transaction_id")
    private UUID logicalTransactionId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "batch_id", nullable = false)
    private ReconciliationBatch batch;

    @Column(name = "source_type", nullable = false, length = 50)
    private String sourceType;

    @Column(name = "transaction_ref", nullable = false)
    private String transactionRef;

    /**
     * DECIMAL(19,4) — exact financial precision.
     * Supports up to 999 trillion with 4 decimal places for basis points.
     */
    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    @Builder.Default
    private String currency = "USD";

    @Column(name = "transaction_date", nullable = false)
    private LocalDate transactionDate;

    private String counterparty;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "match_status", nullable = false, length = 50)
    @Builder.Default
    private MatchStatus matchStatus = MatchStatus.UNMATCHED;

    @Column(name = "matched_with_id")
    private UUID matchedWithId;

    @Column(name = "match_confidence", precision = 5, scale = 2)
    private BigDecimal matchConfidence;

    /**
     * Original CSV/XLSX row data preserved as JSONB.
     * GIN indexed with jsonb_path_ops for efficient containment queries.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_data", columnDefinition = "jsonb")
    private Map<String, Object> rawData;

    // ── AI Audit Columns (COSO Compliance) ──────────────────────────────
    /** AI chain-of-thought — immutable audit evidence for SOX 404 */
    @Column(name = "ai_reasoning", columnDefinition = "TEXT")
    private String aiReasoning;

    /** Exact model version with quantization: "qwen3:4b-q4_K_M-2507" (ITGC program change tracking) */
    @Column(name = "ai_model", length = 100)
    private String aiModel;

    /** HITL approval timestamp — when a human analyst approved/rejected the AI suggestion */
    @Column(name = "approved_at")
    private Instant approvedAt;

    /** HITL approver identity — SSO User ID of the analyst who reviewed the suggestion */
    @Column(name = "approved_by", length = 100)
    private String approvedBy;

    /** HITL review rationale — human-written audit justification for approve/reject decision */
    @Column(name = "review_rationale", columnDefinition = "TEXT")
    private String reviewRationale;

    /** Rejection reason — required when status transitions to REJECTED */
    @Column(name = "rejection_reason", columnDefinition = "TEXT")
    private String rejectionReason;

    // ── Phase 1: Maker/Checker SoD ──────────────────────────────────────
    /** Keycloak subject ID of the batch uploader — for SoD four-eyes validation */
    @Column(name = "uploaded_by", length = 100)
    private String uploadedBy;

    /**
     * JPA Optimistic Lock — TOCTOU race condition prevention (Report 1).
     *
     * <p>If two checkers try to approve the same transaction simultaneously,
     * the second will get {@code StaleObjectStateException} instead of
     * silently overwriting the first approval. This is critical for SOX 404
     * because it prevents concurrent mutations of audit-relevant state.
     */
    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Integer version = 0;

    // ── Phase 2: Bitemporality (SQL:2011) ────────────────────────────────
    /** When the fact became true in the real world */
    @Column(name = "valid_from", nullable = false)
    @Builder.Default
    private Instant validFrom = Instant.now();

    /** When the fact stopped being true (infinity = still current) */
    @Column(name = "valid_to", nullable = false)
    @Builder.Default
    private Instant validTo = Instant.parse("9999-12-31T23:59:59Z");

    /** When our system first recorded this version */
    @Column(name = "system_from", nullable = false)
    @Builder.Default
    private Instant systemFrom = Instant.now();

    /** When our system superseded this version (infinity = still current) */
    @Column(name = "system_to", nullable = false)
    @Builder.Default
    private Instant systemTo = Instant.parse("9999-12-31T23:59:59Z");

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();
}
