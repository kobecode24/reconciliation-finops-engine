package com.finops.worker.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Phase 3 — Match Group entity for many-to-many matching.
 *
 * <p>Represents a group of N transactions that form a reconciliation match.
 * For example: 3 invoices (debits) matched against 1 bulk payment (credit)
 * where the sum of invoices equals the payment amount within tolerance.
 */
@Entity
@Table(name = "match_groups")
@Getter @Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MatchGroup {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "group_ref", nullable = false, length = 100)
    private String groupRef;

    /** EXACT, SUBSET_SUM, AI_SUGGESTED */
    @Column(name = "match_type", nullable = false, length = 50)
    private String matchType;

    /** Residual amount after matching (0 = perfect match) */
    @Column(name = "net_difference", precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal netDifference = BigDecimal.ZERO;

    @Column(precision = 5, scale = 2)
    private BigDecimal confidence;

    @Column(nullable = false, length = 50)
    @Builder.Default
    private String status = "PENDING";

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();

    @Column(name = "confirmed_by", length = 100)
    private String confirmedBy;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @OneToMany(mappedBy = "matchGroup", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<MatchGroupMember> members = new ArrayList<>();
}
