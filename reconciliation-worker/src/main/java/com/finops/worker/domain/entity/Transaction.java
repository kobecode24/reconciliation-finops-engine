package com.finops.worker.domain.entity;

import com.finops.worker.domain.enums.MatchStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * JPA entity mapping to the transactions table.
 * DECIMAL(19,4) precision for financial amounts — exact base-10 arithmetic.
 * JSONB raw_data preserves the original CSV/XLSX row for auditability.
 */
@Entity
@Table(name = "transactions")
@Getter @Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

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

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();
}
