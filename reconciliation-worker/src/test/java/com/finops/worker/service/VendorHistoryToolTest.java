package com.finops.worker.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link VendorHistoryTool} — validates SQL query structure,
 * parameterization, and security constraints for the AI agentic tool.
 *
 * <p><strong>Security validations:</strong>
 * <ul>
 *   <li>LIMIT 10 hardcoded in every query (context window overflow prevention)</li>
 *   <li>Parameterized queries with {@code ?} placeholders (SQL injection prevention)</li>
 *   <li>ILIKE for case-insensitive searching (PostgreSQL-native)</li>
 *   <li>Graceful empty list on no results</li>
 * </ul>
 *
 * <p>Uses {@link ArgumentCaptor}&lt;String&gt; on {@link JdbcTemplate#queryForList}
 * to intercept the raw SQL string before execution.
 */
@ExtendWith(MockitoExtension.class)
class VendorHistoryToolTest {

    @Mock
    private JdbcTemplate aiReadOnlyJdbcTemplate;

    @Captor
    private ArgumentCaptor<String> sqlCaptor;

    @Captor
    private ArgumentCaptor<Object[]> paramsCaptor;

    private VendorHistoryTool vendorHistoryTool;

    @BeforeEach
    void setUp() {
        vendorHistoryTool = new VendorHistoryTool(aiReadOnlyJdbcTemplate);
    }

    // ── LIMIT 10 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("should include LIMIT 10 in getVendorHistory SQL")
    void shouldIncludeLimitInQuery() {
        when(aiReadOnlyJdbcTemplate.queryForList(anyString(), any(Object.class)))
                .thenReturn(Collections.emptyList());

        vendorHistoryTool.getVendorHistory("ACME Corp");

        verify(aiReadOnlyJdbcTemplate).queryForList(sqlCaptor.capture(), any(Object.class));
        String sql = sqlCaptor.getValue();

        assertThat(sql.toUpperCase()).contains("LIMIT 10");
    }

    // ── Parameterized Queries (SQL Injection Prevention) ─────────────

    @Test
    @DisplayName("should use parameterized query with ? placeholders (no string concatenation in SQL)")
    void shouldUseParameterizedQuery() {
        when(aiReadOnlyJdbcTemplate.queryForList(anyString(), any(Object.class)))
                .thenReturn(Collections.emptyList());

        vendorHistoryTool.getVendorHistory("'; DROP TABLE transactions; --");

        verify(aiReadOnlyJdbcTemplate).queryForList(sqlCaptor.capture(), any(Object.class));
        String sql = sqlCaptor.getValue();

        // SQL string must contain ? placeholder, NOT the injected value
        assertThat(sql).contains("?");
        assertThat(sql).doesNotContain("DROP TABLE");
        assertThat(sql).doesNotContain("'; DROP");
    }

    // ── ILIKE for Case-Insensitive Search ────────────────────────────

    @Test
    @DisplayName("should use ILIKE for case-insensitive vendor search")
    void shouldUseIlikeForCaseInsensitiveSearch() {
        when(aiReadOnlyJdbcTemplate.queryForList(anyString(), any(Object.class)))
                .thenReturn(Collections.emptyList());

        vendorHistoryTool.getVendorHistory("ACME Corp");

        verify(aiReadOnlyJdbcTemplate).queryForList(sqlCaptor.capture(), any(Object.class));
        String sql = sqlCaptor.getValue();

        assertThat(sql.toUpperCase()).contains("ILIKE");
    }

    // ── Graceful Degradation ─────────────────────────────────────────

    @Test
    @DisplayName("should return empty list when no vendor history matches")
    void shouldReturnEmptyListOnNoResults() {
        when(aiReadOnlyJdbcTemplate.queryForList(anyString(), any(Object.class)))
                .thenReturn(Collections.emptyList());

        List<Map<String, Object>> result = vendorHistoryTool.getVendorHistory("NonExistentVendor");

        assertThat(result).isNotNull();
        assertThat(result).isEmpty();
    }

    // ── searchByReference: Partial Match with % Wildcards ────────────

    @Test
    @DisplayName("searchByReference should use ILIKE with partial match for reference lookup")
    void searchByReferenceShouldUsePartialMatch() {
        when(aiReadOnlyJdbcTemplate.queryForList(anyString(), any(Object.class)))
                .thenReturn(List.of(Map.of("transaction_ref", "INV-2026-00042")));

        vendorHistoryTool.searchByReference("INV-2026");

        verify(aiReadOnlyJdbcTemplate).queryForList(sqlCaptor.capture(), any(Object.class));
        String sql = sqlCaptor.getValue();

        assertThat(sql.toUpperCase()).contains("ILIKE");
        assertThat(sql.toUpperCase()).contains("LIMIT 10");
        assertThat(sql).contains("?");
    }
}
