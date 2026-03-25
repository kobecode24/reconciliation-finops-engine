package com.finops.worker.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Phase 3 — Junction entity linking a transaction to a match group.
 */
@Entity
@Table(name = "match_group_members",
       uniqueConstraints = @UniqueConstraint(columnNames = {"match_group_id", "transaction_id"}))
@Getter @Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MatchGroupMember {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "match_group_id", nullable = false)
    private MatchGroup matchGroup;

    /** References transactions.row_id */
    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;

    /** DEBIT or CREDIT */
    @Column(nullable = false, length = 10)
    private String side;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;
}
