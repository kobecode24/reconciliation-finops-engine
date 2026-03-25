package com.finops.worker.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * Read-only bitemporal entity — bypasses {@code @SQLRestriction} to see ALL versions.
 *
 * <p>Used exclusively by time-travel queries (TransactionHistoryController) to
 * retrieve the full correction history of a logical transaction.
 *
 * <p><strong>Execution Trap #1 (Fact-Checked):</strong> Each row has a unique
 * {@code row_id} — no L1 cache collision even when multiple versions share the
 * same {@code logical_transaction_id}.
 *
 * @see Transaction
 */
@Entity
@Table(name = "transactions")
@Immutable  // Read-only — no INSERT/UPDATE/DELETE allowed via this entity
@Getter
public class HistoricalTransaction {

    @Id
    @Column(name = "row_id")
    private UUID rowId;

    @Column(name = "logical_transaction_id")
    private UUID logicalTransactionId;

    @Column(name = "source_type", length = 50)
    private String sourceType;

    @Column(name = "transaction_ref")
    private String transactionRef;

    @Column(precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(length = 3)
    private String currency;

    @Column(name = "transaction_date")
    private LocalDate transactionDate;

    private String counterparty;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "match_status", length = 50)
    private String matchStatus;

    @Column(name = "match_confidence", precision = 5, scale = 2)
    private BigDecimal matchConfidence;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_data", columnDefinition = "jsonb")
    private Map<String, Object> rawData;

    // ── Bitemporal Columns ──────────────────────────────────────────
    @Column(name = "valid_from")
    private Instant validFrom;

    @Column(name = "valid_to")
    private Instant validTo;

    @Column(name = "system_from")
    private Instant systemFrom;

    @Column(name = "system_to")
    private Instant systemTo;

    // ── Audit Columns ───────────────────────────────────────────────
    @Column(name = "ai_reasoning", columnDefinition = "TEXT")
    private String aiReasoning;

    @Column(name = "ai_model", length = 100)
    private String aiModel;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "approved_by", length = 100)
    private String approvedBy;

    @Column(name = "review_rationale", columnDefinition = "TEXT")
    private String reviewRationale;

    @Column(name = "uploaded_by", length = 100)
    private String uploadedBy;

    @Column(name = "created_at")
    private Instant createdAt;
}
