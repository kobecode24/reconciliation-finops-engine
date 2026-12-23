package com.finops.worker.integration;

import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Data from before changeset 019 is still there afterwards, as runs, matches and open items. */
@Testcontainers
class MigrationTest {

    private static final String BATCH = "00000000-0000-0000-0000-0000000000b1";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17-trixie").asCompatibleSubstituteFor("postgres"));

    private final DriverManagerDataSource database = new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    private final JdbcTemplate jdbc = new JdbcTemplate(database);

    @Test
    void oldDataIsKept() throws Exception {
        migrate("classpath:changelog-before-019.xml");
        jdbc.update("""
                INSERT INTO reconciliation_batches (id, file_name, file_path, status, uploaded_by, total_records)
                VALUES (?::uuid, 'old.csv', 'k', 'COMPLETED', 'maker', 7)""", BATCH);
        insert(1, "BANK", "10", "MATCHED", 2, null);
        insert(2, "ERP", "10", "MATCHED", 1, null);
        insert(3, "BANK", "20", "DISCREPANCY", 4, null);
        insert(4, "ERP", "25", "DISCREPANCY", 3, null);
        insert(5, "BANK", "30", "APPROVED", null, "looks right"); // approved without a partner: the old bug
        insert(6, "ERP", "30", "AI_SUGGESTED", null, "maybe");
        insert(7, "INTERNAL", "1", "UNMATCHED", null, null);
        jdbc.update("""
                INSERT INTO outbox_events (aggregate_type, aggregate_id, event_type, payload)
                VALUES ('Transaction', gen_random_uuid(), 'REVIEW_DECISION', '{"actor": "checker", "action": "MATCH"}')""");

        migrate("classpath:db/changelog/db.changelog-master.xml");

        assertThat(jdbc.queryForMap("SELECT tenant_id, status, name FROM reconciliation_runs"))
                .containsEntry("tenant_id", "acme").containsEntry("status", "COMPLETED").containsEntry("name", "old.csv");
        assertThat(jdbc.queryForList("SELECT row_number, match_status FROM transactions ORDER BY row_number").stream()
                .map(row -> row.get("row_number") + " " + row.get("match_status")))
                .containsExactly("1 MATCHED", "2 MATCHED", "3 DISCREPANCY", "4 DISCREPANCY", "5 UNMATCHED", "6 UNMATCHED", "7 UNMATCHED");
        List<Map<String, Object>> groups = jdbc.queryForList(
                "SELECT rule, residual::text, discrepancy, (SELECT count(*) FROM match_group_members m WHERE m.group_id = g.id) AS members FROM match_groups g ORDER BY g.residual DESC");
        assertThat(groups).hasSize(2).allMatch(group -> group.get("members").equals(2L));
        assertThat(groups.get(1)).containsEntry("residual", "-5.0000").containsEntry("discrepancy", true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM breaks WHERE status = 'OPEN'", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT payload ->> 'tenantId' || ' ' || (payload ->> 'actor') || ' ' || topic FROM outbox_events", String.class))
                .isEqualTo("acme checker finops.audit.events");
    }

    private void insert(int id, String source, String amount, String status, Integer partner, String reasoning) {
        jdbc.update("""
                INSERT INTO transactions (row_id, logical_transaction_id, batch_id, source_type, transaction_ref, amount,
                    transaction_date, match_status, matched_with_id, ai_reasoning, ai_model, valid_from, created_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?::numeric, '2026-01-01', ?, ?::uuid, ?, ?, now(), now() + make_interval(secs => ?))""",
                uuid(id), uuid(id), BATCH, source, "R" + id, amount, status, partner == null ? null : uuid(partner),
                reasoning, reasoning == null ? null : "model", id);
    }

    private static String uuid(int id) {
        return "00000000-0000-0000-0000-00000000000" + id;
    }

    private void migrate(String changelog) throws Exception {
        SpringLiquibase liquibase = new SpringLiquibase();
        liquibase.setDataSource(database);
        liquibase.setChangeLog(changelog);
        liquibase.setChangeLogParameters(Map.of("legacyTenant", "acme"));
        liquibase.setResourceLoader(new DefaultResourceLoader());
        liquibase.setAnalyticsEnabled(false);
        liquibase.afterPropertiesSet();
    }
}
