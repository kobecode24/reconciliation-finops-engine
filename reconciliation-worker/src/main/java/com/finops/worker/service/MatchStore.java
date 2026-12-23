package com.finops.worker.service;

import com.finops.worker.domain.entity.MatchGroup;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.matching.BreakReason;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Bulk changes of match groups, their transactions and breaks, in the caller's transaction. A run can
 * change a million rows, so they go to the database as arrays, thousands per statement.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MatchStore {

    private static final int CHUNK_SIZE = 10_000;

    private final JdbcTemplate jdbc;

    @Value("${reconciliation.break-due-days}")
    private int breakDueDays;

    private record Member(UUID groupId, UUID transactionId, MatchStatus status) {
    }

    /** Stores new groups and puts their transactions into the given state. */
    public void insert(Map<MatchGroup, List<UUID>> groups) {
        jdbc.batchUpdate("""
                INSERT INTO match_groups (id, run_id, rule, status, residual, currency, discrepancy, confidence,
                    reason, model, proposed_by, members) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                groups.entrySet().stream().map(entry -> row(entry.getKey(), entry.getValue().size())).toList());

        List<Member> members = groups.entrySet().stream().flatMap(group -> group.getValue().stream().map(id -> new Member(
                group.getKey().getId(), id, group.getKey().getStatus().isPending() ? MatchStatus.PROPOSED : MatchStatus.MATCHED))).toList();
        for (List<Member> chunk : chunks(members)) {
            SqlArrayValue groupIds = array("uuid", chunk, Member::groupId);
            SqlArrayValue ids = array("uuid", chunk, Member::transactionId);
            jdbc.update("INSERT INTO match_group_members (group_id, transaction_id) SELECT * FROM unnest(?::uuid[], ?::uuid[])", groupIds, ids);
            int updated = jdbc.update("""
                    UPDATE transactions t SET match_status = m.status, match_group_id = m.group_id, version = version + 1
                    FROM unnest(?::uuid[], ?::uuid[], ?::text[]) AS m (group_id, id, status)
                    WHERE t.row_id = m.id AND t.match_status = 'UNMATCHED' AND t.system_to = '9999-12-31T23:59:59Z'""",
                    groupIds, ids, array("text", chunk, member -> member.status().name()));
            if (updated != chunk.size()) {
                throw new OptimisticLockingFailureException("A transaction was matched in the meantime");
            }
        }
    }

    public void setState(Collection<UUID> transactionIds, MatchStatus status, UUID groupId) {
        jdbc.update("UPDATE transactions SET match_status = ?, match_group_id = ?, version = version + 1 WHERE row_id = ANY (?::uuid[])",
                status.name(), groupId, array("uuid", transactionIds, Function.identity()));
    }

    /** Opens a break for every item, or moves its open break to this run. The due date stays. */
    public void openBreaks(UUID runId, Map<UUID, BreakReason> reasons) {
        LocalDate due = LocalDate.now(ZoneOffset.UTC).plusDays(breakDueDays);
        for (List<Map.Entry<UUID, BreakReason>> chunk : chunks(List.copyOf(reasons.entrySet()))) {
            jdbc.update("""
                            INSERT INTO breaks (transaction_id, run_id, reason, due_date)
                            SELECT b.id, ?, b.reason, ? FROM unnest(?::uuid[], ?::text[]) AS b (id, reason)
                            ON CONFLICT (transaction_id) WHERE status = 'OPEN'
                            DO UPDATE SET run_id = EXCLUDED.run_id, reason = EXCLUDED.reason, version = breaks.version + 1""",
                    runId, due, array("uuid", chunk, Map.Entry::getKey), array("text", chunk, entry -> entry.getValue().name()));
        }
    }

    public void closeBreaksAsMatched(Collection<UUID> transactionIds, String user) {
        for (List<UUID> chunk : chunks(List.copyOf(transactionIds))) {
            jdbc.update("""
                            UPDATE breaks SET status = 'MATCHED', closed_at = now(), closed_by = ?, version = version + 1
                            WHERE transaction_id = ANY (?::uuid[]) AND status = 'OPEN'""",
                    user, array("uuid", chunk, Function.identity()));
        }
    }

    private static Object[] row(MatchGroup g, int members) {
        return new Object[]{g.getId(), g.getRunId(), g.getRule().name(), g.getStatus().name(), g.getResidual(), g.getCurrency(),
                g.isDiscrepancy(), g.getConfidence(), g.getReason(), g.getModel(), g.getProposedBy(), members};
    }

    private static <T> SqlArrayValue array(String type, Collection<T> values, Function<T, ?> element) {
        return new SqlArrayValue(type, values.stream().map(element).toArray());
    }

    private static <T> List<List<T>> chunks(List<T> values) {
        List<List<T>> chunks = new ArrayList<>();
        for (int from = 0; from < values.size(); from += CHUNK_SIZE) {
            chunks.add(values.subList(from, Math.min(values.size(), from + CHUNK_SIZE)));
        }
        return chunks;
    }
}
