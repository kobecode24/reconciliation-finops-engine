package com.finops.worker.ai;

import com.finops.common.tenant.TenantAwareDataSource;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

import javax.sql.DataSource;

/**
 * The only database access of this package. Its user can read a few tables of the current tenant and
 * write nothing; PostgreSQL enforces that, not the {@code readOnly} flag of the connection.
 */
@Configuration
@ConditionalOnProperty(name = "reconciliation.ai.enabled", havingValue = "true")
class AiDataSourceConfig {

    @Bean(defaultCandidate = false)
    @ConfigurationProperties(prefix = "spring.ai-datasource.hikari")
    HikariDataSource aiReadOnlyDataSource() {
        return DataSourceBuilder.create().type(HikariDataSource.class).build();
    }

    @Bean(defaultCandidate = false)
    JdbcClient aiReadOnlyJdbcClient(@Qualifier("aiReadOnlyDataSource") DataSource dataSource) {
        return JdbcClient.create(new TenantAwareDataSource(dataSource));
    }
}
