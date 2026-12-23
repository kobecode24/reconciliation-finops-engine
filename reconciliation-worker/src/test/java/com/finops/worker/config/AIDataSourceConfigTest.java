package com.finops.worker.config;

import com.finops.common.tenant.TenantAwareDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link AIDataSourceConfig} — validates that AI-related beans
 * are conditionally created based on the {@code reconciliation.ai.enabled} flag.
 *
 * <p>Uses {@link ApplicationContextRunner} — Spring Boot's canonical pattern
 * for testing {@code @ConditionalOnProperty} configurations. This approach
 * loads ONLY {@code AIDataSourceConfig} without the full application context,
 * avoiding dependencies on Kafka, Temporal, MinIO, PostgreSQL, and Liquibase.
 */
class AIDataSourceConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(AIDataSourceConfig.class);

    @Test
    @DisplayName("should create AI DataSource and JdbcTemplate beans when enabled")
    void shouldCreateAIBeansWhenEnabled() {
        contextRunner
                .withPropertyValues(
                        "reconciliation.ai.enabled=true",
                        "spring.ai-datasource.hikari.jdbc-url=jdbc:h2:mem:aitest;DB_CLOSE_DELAY=-1",
                        "spring.ai-datasource.hikari.username=sa",
                        "spring.ai-datasource.hikari.password=",
                        "spring.ai-datasource.hikari.maximum-pool-size=2"
                )
                .run(context -> {
                    assertThat(context).hasBean("aiReadOnlyDataSource");
                    assertThat(context).hasBean("aiReadOnlyJdbcTemplate");

                    assertThat(context).getBean("aiReadOnlyDataSource")
                            .isInstanceOf(DataSource.class);

                    assertThat(context).getBean("aiReadOnlyJdbcTemplate")
                            .isInstanceOf(JdbcTemplate.class);
                });
    }

    @Test
    @DisplayName("unqualified JdbcTemplate must use the main database, not the read-only AI role")
    void unqualifiedJdbcTemplateIsNotTheReadOnlyOne() {
        contextRunner
                .withUserConfiguration(DataSourceConfig.class)
                .withBean(DataSourceProperties.class, () -> {
                    DataSourceProperties properties = new DataSourceProperties();
                    properties.setUrl("jdbc:postgresql://unused/main");  // never connected to
                    return properties;
                })
                .withPropertyValues(
                        "reconciliation.ai.enabled=true",
                        "spring.ai-datasource.hikari.jdbc-url=jdbc:h2:mem:aitest;DB_CLOSE_DELAY=-1")
                .run(context -> assertThat(context.getBean(JdbcTemplate.class).getDataSource())
                        .isSameAs(context.getBean("dataSource")));
    }

    @Test
    @DisplayName("should NOT create AI beans when disabled")
    void shouldNotCreateAIBeansWhenDisabled() {
        contextRunner
                .withPropertyValues("reconciliation.ai.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean("aiReadOnlyDataSource");
                    assertThat(context).doesNotHaveBean("aiReadOnlyJdbcTemplate");
                });
    }

    @Test
    @DisplayName("should qualify AI JdbcTemplate with correct DataSource")
    void shouldQualifyJdbcTemplateAsReadOnly() {
        contextRunner
                .withPropertyValues(
                        "reconciliation.ai.enabled=true",
                        "spring.ai-datasource.hikari.jdbc-url=jdbc:h2:mem:aitest;DB_CLOSE_DELAY=-1",
                        "spring.ai-datasource.hikari.username=sa",
                        "spring.ai-datasource.hikari.password=",
                        "spring.ai-datasource.hikari.maximum-pool-size=2"
                )
                .run(context -> {
                    JdbcTemplate jt = context.getBean("aiReadOnlyJdbcTemplate", JdbcTemplate.class);
                    assertThat(jt).isNotNull();
                    assertThat(jt.getDataSource()).isNotNull();
                    // The tools of the model see only the data of the current tenant
                    assertThat(jt.getDataSource()).isInstanceOfSatisfying(TenantAwareDataSource.class,
                            wrapper -> assertThat(wrapper.getTargetDataSource()).isSameAs(
                                    context.getBean("aiReadOnlyDataSource", DataSource.class)));
                });
    }
}
