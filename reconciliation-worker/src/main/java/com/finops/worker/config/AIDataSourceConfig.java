package com.finops.worker.config;

import com.finops.common.tenant.TenantAwareDataSource;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * Dual DataSource configuration — Correction #16.
 *
 * <p>Creates a physically separate HikariCP connection pool for AI agentic tools,
 * authenticated as PostgreSQL role {@code finops_ai_agent} with SELECT-only privileges.
 *
 * <p><strong>WHY:</strong> {@code readOnly=true} on HikariCP is a JDBC driver HINT,
 * not a security boundary. The driver sends {@code SET SESSION CHARACTERISTICS AS
 * TRANSACTION READ ONLY}, but the session user retains DML privileges. A prompt
 * injection could override this via {@code SET TRANSACTION READ WRITE}. True
 * zero-trust requires RBAC at the database engine level.
 *
 * <p>Only activated when AI is enabled — no resource overhead when disabled.
 */
@Configuration
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
public class AIDataSourceConfig {

    /**
     * Secondary, strictly read-only DataSource for autonomous AI agents.
     * Authenticates as PostgreSQL role 'finops_ai_agent' (SELECT-only via RBAC).
     *
     * <p>Bound to {@code spring.ai-datasource.hikari.*} properties in application.yml.
     * Uses a separate HikariCP pool with only 3 connections — AI tools don't need
     * many concurrent DB connections.
     */
    @Bean(name = "aiReadOnlyDataSource")
    @ConfigurationProperties(prefix = "spring.ai-datasource.hikari")
    public DataSource aiReadOnlyDataSource() {
        return DataSourceBuilder.create()
                .type(HikariDataSource.class)
                .build();
    }

    /**
     * JdbcTemplate wired to the AI read-only DataSource.
     * Injected into {@code VendorHistoryTool} via {@code @Qualifier("aiReadOnlyJdbcTemplate")}.
     */
    @Bean(name = "aiReadOnlyJdbcTemplate")
    public JdbcTemplate aiReadOnlyJdbcTemplate(
            @Qualifier("aiReadOnlyDataSource") DataSource dataSource) {
        return new JdbcTemplate(new TenantAwareDataSource(dataSource));
    }
}
