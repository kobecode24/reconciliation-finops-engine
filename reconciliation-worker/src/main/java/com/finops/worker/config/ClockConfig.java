package com.finops.worker.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Production Clock bean — provides {@code Clock.systemUTC()} for all
 * bitemporal timestamp generation.
 *
 * <p><strong>Why a Clock bean?</strong> Direct calls to {@code Instant.now()}
 * are untestable in BCDR failover scenarios. By injecting a {@link Clock},
 * tests can override time via {@code @MockitoBean Clock clock} to simulate:
 * <ul>
 *   <li>Forward clock skew (failover to a slightly-ahead replica)</li>
 *   <li>Backward clock skew (failover to a slightly-behind replica)</li>
 *   <li>Fixed time (deterministic timestamp assertions)</li>
 * </ul>
 *
 * <p><strong>Fact-Checked:</strong> Using {@code @MockitoBean} (Spring Boot 3.4+)
 * avoids the context cache poisoning trap where {@code @TestConfiguration}
 * creates a separate ApplicationContext for each test class.
 *
 * @see com.finops.worker.service.TransactionCorrectionService
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
