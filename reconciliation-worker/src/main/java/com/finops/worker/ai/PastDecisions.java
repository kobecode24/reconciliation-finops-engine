package com.finops.worker.ai;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Remembers who is behind a name. "SQ *BLB 4471" says nothing, but somebody matched it with
 * "Riverside Catering" last month.
 */
@Component
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
public class PastDecisions {

    private static final int LIMIT = 5;
    /** The last ones say enough, and a large supplier can have a hundred thousand. */
    private static final int PAYMENTS = 1_000;

    private final JdbcClient jdbc;

    PastDecisions(@Qualifier("aiReadOnlyJdbcClient") JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @param bankName as on the statement; numbers in it are ignored, because shops and cards change them */
    public List<PastDecision> about(String bankName) {
        if (bankName == null) {
            return List.of();
        }
        return jdbc.sql("""
                        WITH paid AS MATERIALIZED (
                            SELECT row_id FROM transactions
                            WHERE party = party_key(:name) AND length(party_key(:name)) >= 3
                            ORDER BY row_id DESC LIMIT :payments)
                        SELECT e.counterparty, g.status = 'CONFIRMED' AS confirmed, count(*) AS times
                        FROM paid b
                        JOIN match_group_members bm ON bm.transaction_id = b.row_id
                        JOIN match_groups g ON g.id = bm.group_id AND g.status IN ('CONFIRMED', 'REJECTED', 'UNMATCHED')
                        JOIN match_group_members em ON em.group_id = g.id
                        JOIN transactions e ON e.row_id = em.transaction_id AND e.side = 'ERP'
                        WHERE e.counterparty IS NOT NULL
                        GROUP BY e.counterparty, confirmed
                        ORDER BY times DESC, e.counterparty, confirmed
                        LIMIT :limit""")
                .param("name", bankName).param("payments", PAYMENTS).param("limit", LIMIT)
                .query((rs, row) -> new PastDecision(rs.getString(1), rs.getBoolean(2), rs.getLong(3)))
                .list();
    }
}
