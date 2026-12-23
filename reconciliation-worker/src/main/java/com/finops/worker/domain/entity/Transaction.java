package com.finops.worker.domain.entity;

import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.matching.Side;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * One version of a transaction. A correction does not change a row: it ends the row's system time
 * and adds a new row with the same {@code logicalTransactionId}. The valid time says when the
 * facts were true in the world, the system time when this system believed them.
 *
 * <p>Queries must ask for {@code systemTo = CURRENT} unless they want the history.
 */
@Entity
@Table(name = "transactions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class Transaction {

    /** End of the system time of a row that is still current. */
    public static final Instant CURRENT = Instant.parse("9999-12-31T23:59:59Z");

    @Id
    @Column(name = "row_id")
    private UUID rowId;

    @Column(name = "logical_transaction_id", nullable = false)
    private UUID logicalTransactionId;

    @Column(name = "batch_id", nullable = false)
    private UUID batchId;

    /** Position in the file. */
    @Column(name = "row_number", nullable = false)
    private int rowNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4)
    private Side side;

    /** As written in a file that holds both sides. */
    @Column(name = "source_type", length = 50)
    private String sourceType;

    @Column(name = "transaction_ref")
    private String transactionRef;

    /** Positive for money in, negative for money out. */
    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "transaction_date", nullable = false)
    private LocalDate transactionDate;

    private String counterparty;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "match_status", nullable = false, length = 50)
    @Builder.Default
    private MatchStatus matchStatus = MatchStatus.UNMATCHED;

    @Column(name = "match_group_id")
    private UUID matchGroupId;

    /** The original fields of the file. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_data", columnDefinition = "jsonb")
    private Map<String, Object> rawData;

    @Column(name = "uploaded_by", length = 100)
    private String uploadedBy;

    @Column(name = "corrected_by")
    private String correctedBy;

    @Column(name = "correction_reason", columnDefinition = "TEXT")
    private String correctionReason;

    @Version
    @Column(nullable = false)
    private Integer version;

    @Column(name = "valid_from", nullable = false)
    private Instant validFrom;

    @Column(name = "valid_to", nullable = false)
    @Builder.Default
    private Instant validTo = CURRENT;

    @Column(name = "system_from", nullable = false)
    private Instant systemFrom;

    @Column(name = "system_to", nullable = false)
    @Builder.Default
    private Instant systemTo = CURRENT;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
