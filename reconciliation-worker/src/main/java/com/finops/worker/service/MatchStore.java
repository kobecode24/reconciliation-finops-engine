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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Bulk changes of match groups, their transactions and breaks, in the caller's transaction. A run can
 * change a million rows, so they go to the database as arrays, thousands per statement.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MatchStore {

    private static final int CHUNK_SIZE = 5_000;

    private final JdbcTemplate jdbc;

    @Value("${reconciliation.break-due-days}")
    private int breakDueDays;

    /** Stores new groups and puts their transactions into the given state. */
    public void insert(Map<MatchGroup, List<UUID>> groups) {
        chunks(List.copyOf(groups.entrySet())).forEach(this::insertGroups);
        // In the order of the table, because the ids begin with the time. In the order of the groups nearly every row would be on another page
        chunks(groups.entrySet().stream().flatMap(MatchStore::members).sorted(Comparator.comparing(Member::transactionId)).toList())
                .forEach(this::assign);
    }

    private record Member(UUID groupId, UUID transactionId, MatchStatus status) {
    }

    private static Stream<Member> members(Map.Entry<MatchGroup, List<UUID>> group) {
        MatchStatus status = group.getKey().getStatus().isPending() ? MatchStatus.PROPOSED : MatchStatus.MATCHED;
        return group.getValue().stream().map(transaction -> new Member(group.getKey().getId(), transaction, status));
    }

    private void insertGroups(List<Map.Entry<MatchGroup, List<UUID>>> chunk) {
        List<MatchGroup> groups = chunk.stream().map(Map.Entry::getKey).toList();
        jdbc.update("""
                INSERT INTO match_groups (id, run_id, rule, status, residual, currency, discrepancy, confidence, reason, model,
                    proposed_by, members)
                SELECT * FROM unnest(?::uuid[], ?::uuid[], ?::text[], ?::text[], ?::numeric[], ?::text[], ?::boolean[], ?::int[],
                    ?::text[], ?::text[], ?::text[], ?::int[])""",
                array("uuid", groups, MatchGroup::getId), array("uuid", groups, MatchGroup::getRunId),
                array("text", groups, g -> g.getRule().name()), array("text", groups, g -> g.getStatus().name()),
                array("numeric", groups, MatchGroup::getResidual), array("text", groups, MatchGroup::getCurrency),
                array("boolean", groups, MatchGroup::isDiscrepancy), array("int4", groups, MatchGroup::getConfidence),
                array("text", groups, MatchGroup::getReason), array("text", groups, MatchGroup::getModel),
                array("text", groups, MatchGroup::getProposedBy), array("int4", chunk, group -> group.getValue().size()));
        List<Member> members = chunk.stream().flatMap(MatchStore::members).toList();
        jdbc.update("INSERT INTO match_group_members (group_id, transaction_id) SELECT * FROM unnest(?::uuid[], ?::uuid[])",
                array("uuid", members, Member::groupId), array("uuid", members, Member::transactionId));
    }

    private void assign(List<Member> members) {
        int updated = jdbc.update("""
                UPDATE transactions t SET match_status = m.status, match_group_id = m.group_id, version = version + 1
                FROM unnest(?::uuid[], ?::uuid[], ?::text[]) AS m (group_id, id, status)
                WHERE t.row_id = m.id AND t.match_status = 'UNMATCHED' AND t.system_to = '9999-12-31T23:59:59Z'""",
                array("uuid", members, Member::groupId), array("uuid", members, Member::transactionId),
                array("text", members, member -> member.status().name()));
        if (updated != members.size()) {
            throw new OptimisticLockingFailureException("A transaction was matched in the meantime");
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
