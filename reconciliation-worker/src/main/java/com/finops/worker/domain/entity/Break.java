package com.finops.worker.domain.entity;

import com.finops.worker.domain.enums.BreakStatus;
import com.finops.worker.matching.BreakReason;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** An open item somebody has to look at. Created in bulk by {@code BreakRepository}. */
@Entity
@Table(name = "breaks")
@Getter
@Setter
@NoArgsConstructor
public class Break {

    @Id
    private UUID id;

    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;

    /** The last run that tried to match the item. */
    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private BreakReason reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private BreakStatus status;

    private String assignee;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "closed_by")
    private String closedBy;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "close_note", columnDefinition = "TEXT")
    private String closeNote;

    @Version
    @Column(nullable = false)
    private Integer version;
}
