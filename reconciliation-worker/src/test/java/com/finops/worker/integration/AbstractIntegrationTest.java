package com.finops.worker.integration;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Singleton Container base class for ALL integration tests (Tier 3-5).
 *
 * <p><strong>Why NOT use {@code @Container}?</strong>
 * The {@code @Container} annotation restarts the container per test class.
 * This static initializer block creates a TRUE singleton — started once when
 * {@code AbstractIntegrationTest.class} is loaded by the JVM classloader.
 * Ryuk handles cleanup at JVM shutdown.
 *
 * <p><strong>Fact-Checked:</strong>
 * <a href="https://java.testcontainers.org/test_framework_integration/manual_lifecycle_control/">
 * Testcontainers Official Docs — Manual container lifecycle control</a>
 *
 * <p>Provides:
 * <ul>
 *   <li>Single pgvector container shared across all integration test classes</li>
 *   <li>HikariCP pool size = 15 (supports 10 concurrent threads in stress tests)</li>
 *   <li>Dummy JWT JWK URI (disables Keycloak validation in tests)</li>
 * </ul>
 */
public abstract class AbstractIntegrationTest {

    // TRUE SINGLETON: started once when AbstractIntegrationTest.class loads
    // Ryuk container handles shutdown at JVM exit
    protected static final PostgreSQLContainer<?> PG;

    static {
        PG = new PostgreSQLContainer<>("pgvector/pgvector:pg17-trixie")
            .withDatabaseName("finops_test")
            .withUsername("test")
            .withPassword("test");
        PG.start();  // manual start, NOT @Container
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PG::getJdbcUrl);
        registry.add("spring.datasource.username", PG::getUsername);
        registry.add("spring.datasource.password", PG::getPassword);
        // AI datasource — route to same Testcontainers PostgreSQL instance.
        // Without this, AIDataSourceConfig (active when reconciliation.ai.enabled=true)
        // tries to authenticate as 'finops_ai_agent' which doesn't exist in TC.
        registry.add("spring.ai-datasource.hikari.jdbc-url", PG::getJdbcUrl);
        registry.add("spring.ai-datasource.hikari.username", PG::getUsername);
        registry.add("spring.ai-datasource.hikari.password", PG::getPassword);
        // Disable Keycloak JWT validation in integration tests
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
            () -> "http://localhost:0/not-real");
        // Increase connection pool for stress tests (default=10, need 15 for
        // 10 concurrent threads + main thread + Spring internals)
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "15");
    }
}
