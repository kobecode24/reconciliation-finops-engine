package com.finops.worker.matching;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * @param groups the matches
 * @param open   every item without a match, with the reason
 */
public record MatchResult(List<Group> groups, Map<UUID, BreakReason> open) {

    /**
     * @param residual    bank amount minus ERP amount, in {@code currency}
     * @param discrepancy the items belong together, but the difference is above the tolerance, so a
     *                    person has to accept it
     */
    public record Group(MatchRule rule, List<Item> bank, List<Item> erp, BigDecimal residual, String currency,
                        boolean discrepancy) {
    }
}
