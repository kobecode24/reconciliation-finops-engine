package com.finops.worker.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Agentic tool for AI-powered vendor history lookups.
 *
 * <p><strong>Zero-trust security (Corrections #6, #7, #16):</strong>
 * <ul>
 *   <li><strong>#6:</strong> Uses a dedicated read-only DataSource, NOT the main pool.</li>
 *   <li><strong>#7:</strong> Every tool invocation is audit-logged with parameters.</li>
 *   <li><strong>#16:</strong> The DataSource authenticates as PostgreSQL role
 *       {@code finops_ai_agent} with SELECT-only RBAC — not just {@code readOnly=true}.</li>
 * </ul>
 *
 * <p>Hard LIMIT 10 on all queries prevents context window overflow when the
 * AI agent receives tool results. Parameterized queries prevent SQL injection.
 *
 * <p>Only activated when {@code reconciliation.ai.enabled=true}.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
public class VendorHistoryTool {

    // Correction #16: Injected with SEPARATE HikariCP pool authenticated as
    // PostgreSQL role 'finops_ai_agent' (SELECT-only via RBAC — NOT just readOnly=true)
    private final JdbcTemplate aiReadOnlyJdbcTemplate;

    public VendorHistoryTool(
            @Qualifier("aiReadOnlyJdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.aiReadOnlyJdbcTemplate = jdbcTemplate;
    }

    /**
     * Fetches up to 10 most recent matched payments for a vendor.
     * Used by the AI agent to understand historical payment patterns.
     *
     * @param vendorName Vendor/counterparty name (supports partial matching via ILIKE)
     * @return List of transaction maps (max 10)
     */
    @Tool(description = "Fetch up to 10 most recent matched payments for a vendor. Use this to understand payment patterns.")
    public List<Map<String, Object>> getVendorHistory(String vendorName) {
        // Correction #7: Audit log EVERY tool invocation
        log.info("AI_TOOL_CALL: getVendorHistory(vendorName='{}')", vendorName);

        // Hard LIMIT 10 — prevents context window overflow
        // Parameterized query — prevents SQL injection
        return aiReadOnlyJdbcTemplate.queryForList(
                "SELECT transaction_ref, amount, transaction_date, counterparty " +
                "FROM transactions WHERE counterparty ILIKE ? AND match_status = 'MATCHED' " +
                "ORDER BY transaction_date DESC LIMIT 10",
                "%" + vendorName + "%"
        );
    }

    /**
     * Searches transactions by partial reference number.
     * Used by the AI agent to resolve truncated invoice references (e.g., INV994 → 9942).
     *
     * @param partialRef Partial transaction reference to search
     * @return List of transaction maps (max 10)
     */
    @Tool(description = "Search transactions by partial reference number. Returns max 10 results.")
    public List<Map<String, Object>> searchByReference(String partialRef) {
        // Correction #7: Audit log EVERY tool invocation
        log.info("AI_TOOL_CALL: searchByReference(partialRef='{}')", partialRef);

        return aiReadOnlyJdbcTemplate.queryForList(
                "SELECT transaction_ref, amount, transaction_date, counterparty, source_type " +
                "FROM transactions WHERE transaction_ref ILIKE ? " +
                "ORDER BY transaction_date DESC LIMIT 10",
                "%" + partialRef + "%"
        );
    }
}
