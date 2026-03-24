package com.finops.worker.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Configurable reconciliation matching rule with amount and date tolerances.
 *
 * <p>Allows fine-grained control over how transactions are matched:
 * <ul>
 *   <li><strong>Amount tolerance (%):</strong> e.g., 0.50% — matches within ±0.5% of amount</li>
 *   <li><strong>Amount tolerance (absolute):</strong> e.g., $5.00 — matches within ±$5</li>
 *   <li><strong>Date tolerance (days):</strong> e.g., 2 — matches T±2 business days</li>
 *   <li><strong>Base currency:</strong> target currency for cross-currency normalization</li>
 * </ul>
 */
@Entity
@Table(name = "reconciliation_rules")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReconciliationRule {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "amount_tolerance_percent", precision = 5, scale = 2)
    @Builder.Default
    private BigDecimal amountTolerancePercent = BigDecimal.ZERO;

    @Column(name = "amount_tolerance_absolute", precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal amountToleranceAbsolute = BigDecimal.ZERO;

    @Column(name = "date_tolerance_days")
    @Builder.Default
    private int dateToleranceDays = 0;

    @Column(name = "base_currency", length = 3)
    @Builder.Default
    private String baseCurrency = "USD";

    @Column(nullable = false)
    @Builder.Default
    private boolean enabled = true;

    @Column(name = "created_at", nullable = false)
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
