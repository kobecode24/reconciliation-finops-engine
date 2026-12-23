package com.finops.worker.domain.entity;

import com.finops.worker.domain.enums.GroupStatus;
import com.finops.worker.matching.MatchRule;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Transactions of both sides that belong together. The members are in {@code match_group_members}. */
@Entity
@Table(name = "match_groups")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MatchGroup {

    @Id
    private UUID id;

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MatchRule rule;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private GroupStatus status;

    /** Bank amount minus ERP amount. */
    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal residual;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false)
    private boolean discrepancy;

    @Column(nullable = false)
    private int confidence;

    /** Why it was proposed, by the model or a person. */
    @Column(columnDefinition = "TEXT")
    private String reason;

    @Column(length = 100)
    private String model;

    /** Null if the rules or the model proposed it. */
    @Column(name = "proposed_by")
    private String proposedBy;

    @Column(name = "decided_by")
    private String decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_note", columnDefinition = "TEXT")
    private String decisionNote;

    @Column(name = "created_at", nullable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();

    /** Two people deciding at the same time: the second one gets a conflict. */
    @Version
    @Column(nullable = false)
    private Integer version;
}
