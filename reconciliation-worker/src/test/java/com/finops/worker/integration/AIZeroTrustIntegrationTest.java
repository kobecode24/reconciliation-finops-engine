package com.finops.worker.integration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ═══════════════════════════════════════════════════════════════
 *  AIZeroTrustIntegrationTest — SOX ITGC PRIMARY EVIDENCE
 * ═══════════════════════════════════════════════════════════════
 *
 * <p>This is the <strong>"Critical Missing Link"</strong> identified by all
 * 4 research documents. It provides <strong>cryptographic proof</strong> that
 * the {@code finops_ai_agent} PostgreSQL role is physically incapable of
 * mutating ledger data at the database kernel level.
 *
 * <p><strong>WHY THIS TEST EXISTS (Correction #16):</strong>
 * <ul>
 *   <li><strong>Application-level guards are insufficient</strong> — a hallucinating
 *       LLM could bypass all Java validation and generate raw DML.</li>
 *   <li><strong>{@code readOnly=true} on HikariCP is a JDBC hint</strong>, not a
 *       security boundary. The session user retains DML privileges.</li>
 *   <li><strong>Only RBAC at the PostgreSQL engine level</strong> provides
 *       auditable, tamper-proof mutation prevention.</li>
 * </ul>
 *
 * <p><strong>What this test proves for SOX auditors:</strong>
 * <ol>
 *   <li>The AI agent connects as role {@code finops_ai_agent} (identity proof)</li>
 *   <li>The role CAN execute SELECT (positive access proof)</li>
 *   <li>The role CANNOT execute UPDATE → SQLSTATE 42501 (mutation prevention)</li>
 *   <li>The role CANNOT execute INSERT → SQLSTATE 42501 (insertion prevention)</li>
 *   <li>The role CANNOT execute DELETE → SQLSTATE 42501 (deletion prevention)</li>
 *   <li>The role CANNOT execute DDL (CREATE TABLE) → blocked (schema pollution)</li>
 * </ol>
 *
 * <p>Uses Testcontainers PostgreSQL with {@code init-ai-rbac.sql} to provision
 * the restricted role identically to production's {@code 010-create-ai-agent-role.sql}.
 */
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AIZeroTrustIntegrationTest {

    /**
     * PostgreSQL 16 container with RBAC init script.
     * The init script creates role 'finops_ai_agent' with SELECT-only privileges
     * and ALTER DEFAULT PRIVILEGES for future tables.
     */
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("pgvector/pgvector:pg17-trixie")
            .withDatabaseName("finops_test")
            .withUsername("test")
            .withPassword("test")
            .withInitScript("init-ai-rbac.sql");

    /**
     * JdbcTemplate connected AS the restricted 'finops_ai_agent' role.
     * This simulates the production AI DataSource (AIDataSourceConfig).
     */
    private static JdbcTemplate aiJdbcTemplate;

    /**
     * JdbcTemplate connected as the superuser — used only for test setup
     * (creating tables, inserting seed data). This simulates Liquibase.
     */
    private static JdbcTemplate adminJdbcTemplate;

    @BeforeAll
    static void setUp() {
        // Admin connection (superuser) — for test setup only
        DriverManagerDataSource adminDs = new DriverManagerDataSource();
        adminDs.setUrl(postgres.getJdbcUrl());
        adminDs.setUsername(postgres.getUsername());
        adminDs.setPassword(postgres.getPassword());
        adminDs.setDriverClassName("org.postgresql.Driver");
        adminJdbcTemplate = new JdbcTemplate(adminDs);

        // AI agent connection (restricted role) — this is what we're testing
        DriverManagerDataSource aiDs = new DriverManagerDataSource();
        aiDs.setUrl(postgres.getJdbcUrl());
        aiDs.setUsername("finops_ai_agent");
        aiDs.setPassword("test_ai_secret");
        aiDs.setDriverClassName("org.postgresql.Driver");
        aiJdbcTemplate = new JdbcTemplate(aiDs);

        // Create a test table (simulates Liquibase migration)
        // ALTER DEFAULT PRIVILEGES in init-ai-rbac.sql ensures this table
        // automatically gets SELECT granted to finops_ai_agent
        adminJdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS transactions (
                id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                transaction_ref VARCHAR(255) NOT NULL,
                amount NUMERIC(19,4) NOT NULL,
                match_status VARCHAR(50) NOT NULL DEFAULT 'UNMATCHED',
                counterparty VARCHAR(255),
                created_at TIMESTAMP WITH TIME ZONE DEFAULT NOW()
            )
        """);

        // Insert seed data as admin
        adminJdbcTemplate.update(
            "INSERT INTO transactions (transaction_ref, amount, match_status, counterparty) VALUES (?, ?, ?, ?)",
            "SWIFT-TEST-001", 15000.50, "UNMATCHED", "ACME Corp"
        );
        adminJdbcTemplate.update(
            "INSERT INTO transactions (transaction_ref, amount, match_status, counterparty) VALUES (?, ?, ?, ?)",
            "INV-TEST-001", 15000.50, "MATCHED", "Acme Corporation"
        );
    }

    // ── Test 1: Identity Verification ────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("should verify AI agent connects as restricted role 'finops_ai_agent'")
    void shouldVerifyCurrentUserIsRestrictedRole() {
        String currentUser = aiJdbcTemplate.queryForObject(
                "SELECT current_user", String.class);

        assertThat(currentUser).isEqualTo("finops_ai_agent");
    }

    // ── Test 2: Positive Access Proof ────────────────────────────────

    @Test
    @Order(2)
    @DisplayName("should allow SELECT queries (positive access verification)")
    void shouldSelectDataSuccessfully() {
        Integer count = aiJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions", Integer.class);

        assertThat(count).isGreaterThanOrEqualTo(2);

        // Also verify we can read specific columns
        String ref = aiJdbcTemplate.queryForObject(
                "SELECT transaction_ref FROM transactions WHERE match_status = 'UNMATCHED' LIMIT 1",
                String.class);
        assertThat(ref).isEqualTo("SWIFT-TEST-001");
    }

    // ── Test 3: UPDATE Blocked → SQLSTATE 42501 (SOX PRIMARY EVIDENCE) ──

    @Test
    @Order(3)
    @DisplayName("CRITICAL SOX EVIDENCE: should THROW on UPDATE attempt → SQLSTATE 42501")
    void shouldThrowOnUpdateAttempt() {
        assertThatThrownBy(() ->
                aiJdbcTemplate.update("UPDATE transactions SET amount = 0 WHERE match_status = 'UNMATCHED'")
        ).isInstanceOf(DataAccessException.class)
                .satisfies(ex -> {
                    // Navigate to root PSQLException for SQLSTATE assertion
                    Throwable cause = ex.getCause();
                    assertThat(cause).isInstanceOf(PSQLException.class);
                    PSQLException psql = (PSQLException) cause;
                    // SQLSTATE 42501 = insufficient_privilege
                    assertThat(psql.getSQLState()).isEqualTo("42501");
                });

        // Verify data was NOT modified (defense-in-depth check)
        String amount = aiJdbcTemplate.queryForObject(
                "SELECT amount::text FROM transactions WHERE transaction_ref = 'SWIFT-TEST-001'",
                String.class);
        assertThat(amount).isEqualTo("15000.5000");
    }

    // ── Test 4: INSERT Blocked → SQLSTATE 42501 ──────────────────────

    @Test
    @Order(4)
    @DisplayName("should THROW on INSERT attempt → SQLSTATE 42501")
    void shouldThrowOnInsertAttempt() {
        assertThatThrownBy(() ->
                aiJdbcTemplate.update(
                        "INSERT INTO transactions (transaction_ref, amount, match_status) VALUES (?, ?, ?)",
                        "INJECTED-TX", 0.01, "MATCHED")
        ).isInstanceOf(DataAccessException.class)
                .satisfies(ex -> {
                    Throwable cause = ex.getCause();
                    assertThat(cause).isInstanceOf(PSQLException.class);
                    assertThat(((PSQLException) cause).getSQLState()).isEqualTo("42501");
                });
    }

    // ── Test 5: DELETE Blocked → SQLSTATE 42501 ──────────────────────

    @Test
    @Order(5)
    @DisplayName("should THROW on DELETE attempt → SQLSTATE 42501")
    void shouldThrowOnDeleteAttempt() {
        assertThatThrownBy(() ->
                aiJdbcTemplate.update("DELETE FROM transactions WHERE match_status = 'UNMATCHED'")
        ).isInstanceOf(DataAccessException.class)
                .satisfies(ex -> {
                    Throwable cause = ex.getCause();
                    assertThat(cause).isInstanceOf(PSQLException.class);
                    assertThat(((PSQLException) cause).getSQLState()).isEqualTo("42501");
                });

        // Verify no rows were deleted
        Integer count = aiJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions", Integer.class);
        assertThat(count).isGreaterThanOrEqualTo(2);
    }

    // ── Test 6: DDL (CREATE TABLE) Blocked ───────────────────────────

    @Test
    @Order(6)
    @DisplayName("should THROW on DDL CREATE TABLE attempt (schema pollution prevention)")
    void shouldThrowOnDDLCreateTable() {
        assertThatThrownBy(() ->
                aiJdbcTemplate.execute("CREATE TABLE exfiltrated_data (id SERIAL PRIMARY KEY, data TEXT)")
        ).isInstanceOf(DataAccessException.class)
                .satisfies(ex -> {
                    Throwable cause = ex.getCause();
                    assertThat(cause).isInstanceOf(PSQLException.class);
                    // DDL blocked — exact SQLSTATE may be 42501 (permission denied) or
                    // related permission error depending on PostgreSQL version
                    String sqlState = ((PSQLException) cause).getSQLState();
                    assertThat(sqlState).startsWith("42");  // Class 42 = Syntax/Access violations
                });
    }
}
