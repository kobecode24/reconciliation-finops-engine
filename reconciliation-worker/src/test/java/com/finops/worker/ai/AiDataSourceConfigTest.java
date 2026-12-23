package com.finops.worker.ai;

import com.finops.worker.config.DataSourceConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class AiDataSourceConfigTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
            .withUserConfiguration(AiDataSourceConfig.class)
            .withPropertyValues("spring.ai-datasource.hikari.jdbc-url=jdbc:postgresql://unused/ai");

    @Test
    @DisplayName("everything outside of this package uses the main database, not the read-only user of the model")
    void theRestUsesTheMainDatabase() {
        context.withUserConfiguration(DataSourceConfig.class)
                .withBean(DataSourceProperties.class, () -> {
                    DataSourceProperties properties = new DataSourceProperties();
                    properties.setUrl("jdbc:postgresql://unused/main"); // never connected to
                    return properties;
                })
                .withPropertyValues("reconciliation.ai.enabled=true")
                .run(running -> {
                    assertThat(running.getBean(JdbcTemplate.class).getDataSource()).isSameAs(running.getBean("dataSource"));
                    assertThat(running.getBean("aiReadOnlyDataSource", HikariDataSource.class).getJdbcUrl())
                            .isEqualTo("jdbc:postgresql://unused/ai");
                });
    }

    @Test
    void noConnectionsWithoutTheModel() {
        context.withPropertyValues("reconciliation.ai.enabled=false")
                .run(running -> assertThat(running).doesNotHaveBean("aiReadOnlyDataSource"));
    }
}
