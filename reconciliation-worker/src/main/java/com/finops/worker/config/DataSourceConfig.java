package com.finops.worker.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * HikariCP DataSource configuration — adds leak detection and tuning
 * beyond what application.yml provides.
 *
 * Leak detection is critical for long-running Temporal activities
 * that may hold JDBC connections beyond the timeout.
 */
@Slf4j
@Configuration
public class DataSourceConfig {

    @Bean
    @Primary
    public DataSource dataSource(DataSourceProperties properties) {
        var dataSource = properties.initializeDataSourceBuilder()
                .type(com.zaxxer.hikari.HikariDataSource.class)
                .build();

        dataSource.setLeakDetectionThreshold(60_000); // 60s — log warning for leaked connections
        dataSource.setMaxLifetime(1_800_000);           // 30 min — cycle connections before PG timeout
        dataSource.setKeepaliveTime(300_000);            // 5 min — TCP keepalive to detect dead connections
        dataSource.setPoolName("finops-worker-pool");

        log.info("DataSource configured: pool={}, maxSize={}, leakDetection={}ms",
                dataSource.getPoolName(), dataSource.getMaximumPoolSize(),
                dataSource.getLeakDetectionThreshold());

        return dataSource;
    }

    /**
     * Must be declared explicitly: Spring Boot only creates its own JdbcTemplate when no other
     * exists, so with AI enabled {@code aiReadOnlyJdbcTemplate} would be the only one, and file
     * ingestion and the outbox would try to write through the AI's read-only role.
     */
    @Bean
    @Primary
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }
}
