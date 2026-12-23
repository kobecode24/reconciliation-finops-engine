package com.finops.worker.service;

import com.finops.worker.domain.entity.MatchGroup;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.matching.BreakReason;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bulk changes of match groups, their transactions and breaks, in the caller's transaction. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MatchStore {

    private final JdbcTemplate jdbc;

    @Value("${reconciliation.break-due-days}")
    private int breakDueDays;

    /** Stores new groups and puts their transactions into the given state. */
    public void insert(Map<MatchGroup, List<UUID>> groups) {
        jdbc.batchUpdate("""
                INSERT INTO match_groups (id, run_id, rule, status, residual, currency, discrepancy, confidence,
                    reason, model, proposed_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                groups.keySet().stream().map(g -> new Object[]{g.getId(), g.getRunId(), g.getRule().name(),
                        g.getStatus().name(), g.getResidual(), g.getCurrency(), g.isDiscrepancy(), g.getConfidence(),
                        g.getReason(), g.getModel(), g.getProposedBy()}).toList());
        List<Object[]> members = groups.entrySet().stream()
                .flatMap(group -> group.getValue().stream().map(id -> new Object[]{group.getKey().getId(), id}))
                .toList();
        jdbc.batchUpdate("INSERT INTO match_group_members (group_id, transaction_id) VALUES (?, ?)", members);

        List<Object[]> states = groups.entrySet().stream()
                .flatMap(group -> group.getValue().stream().map(id -> new Object[]{
                        (group.getKey().getStatus().isPending() ? MatchStatus.PROPOSED : MatchStatus.MATCHED).name(),
                        group.getKey().getId(), id}))
                .toList();
        int[] updated = jdbc.batchUpdate("""
                UPDATE transactions SET match_status = ?, match_group_id = ?, version = version + 1
                WHERE row_id = ? AND match_status = 'UNMATCHED' AND system_to = '9999-12-31T23:59:59Z'""", states);
        if (Arrays.stream(updated).anyMatch(count -> count != 1)) {
            throw new OptimisticLockingFailureException("A transaction was matched in the meantime");
        }
    }

    public void setState(Collection<UUID> transactionIds, MatchStatus status, UUID groupId) {
        jdbc.batchUpdate("""
                        UPDATE transactions SET match_status = ?, match_group_id = ?, version = version + 1
                        WHERE row_id = ?""",
                transactionIds.stream().map(id -> new Object[]{status.name(), groupId, id}).toList());
    }

    /** Opens a break for every item, or moves its open break to this run. The due date stays. */
    public void openBreaks(UUID runId, Map<UUID, BreakReason> reasons) {
        LocalDate due = LocalDate.now(ZoneOffset.UTC).plusDays(breakDueDays);
        jdbc.batchUpdate("""
                        INSERT INTO breaks (transaction_id, run_id, reason, due_date) VALUES (?, ?, ?, ?)
                        ON CONFLICT (transaction_id) WHERE status = 'OPEN'
                        DO UPDATE SET run_id = EXCLUDED.run_id, reason = EXCLUDED.reason, version = breaks.version + 1""",
                reasons.entrySet().stream()
                        .map(e -> new Object[]{e.getKey(), runId, e.getValue().name(), due}).toList());
    }

    public void closeBreaksAsMatched(Collection<UUID> transactionIds, String user) {
        jdbc.batchUpdate("""
                        UPDATE breaks SET status = 'MATCHED', closed_at = now(), closed_by = ?, version = version + 1
                        WHERE transaction_id = ? AND status = 'OPEN'""",
                transactionIds.stream().map(id -> new Object[]{user, id}).toList());
    }
}
