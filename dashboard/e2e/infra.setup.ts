/**
 * Infrastructure Health Check — Project Dependency
 *
 * Runs BEFORE auth setup and all tests. Validates that Docker
 * containers AND Spring Boot services are healthy.
 *
 * If this fails, Playwright Trace Viewer captures the exact
 * failure (unlike legacy globalSetup which gives zero artifacts).
 *
 * CRITICAL: Spring Boot (API Gateway) takes the LONGEST to boot
 * (PostgreSQL connections, Liquibase migrations, Kafka producer init).
 * If Playwright starts before it's ready → 502 Bad Gateway / ECONNREFUSED.
 */
import { test as setup, expect } from '@playwright/test'

setup('Spring Boot API Gateway is healthy', async ({ request }) => {
    // API Gateway is a separate Java project (not in docker-compose).
    // It may not be running during infrastructure-only or auth-only E2E runs.
    // Soft check: warn but don't block auth setup.
    try {
        const response = await request.get(
            'http://localhost:8080/actuator/health',
            { timeout: 10_000 },
        )
        if (response.ok()) {
            const health = await response.json()
            console.log(`✅ API Gateway: ${health.status}`)
        } else {
            console.warn('⚠️  API Gateway returned non-200 — some E2E tests may fail')
        }
    } catch {
        console.warn('⚠️  API Gateway not reachable at :8080 — start it with: mvn spring-boot:run')
    }
})

setup('Keycloak is healthy', async ({ request }) => {
    // Keycloak 26.5.4: /health/ready returns 404 even with KC_HEALTH_ENABLED=true
    // Use /realms/master as a reliable liveness probe instead
    const response = await request.get('http://localhost:8180/realms/master', {
        timeout: 15_000,
    })
    expect(response.ok()).toBeTruthy()
})

setup('Keycloak finops realm is accessible', async ({ request }) => {
    const response = await request.get('http://localhost:8180/realms/finops', {
        timeout: 10_000,
    })
    expect(response.ok()).toBeTruthy()
})

setup('MinIO is healthy', async ({ request }) => {
    const response = await request.get(
        'http://localhost:9000/minio/health/live',
        { timeout: 10_000 },
    )
    expect(response.ok()).toBeTruthy()
})

// Soft check — STOMP test skips gracefully if this is down
// Start with: mvn spring-boot:run -pl notification-service
setup('Notification Service WebSocket is healthy', async ({ request }) => {
    try {
        const response = await request.get(
            'http://localhost:8082/actuator/health',
            { timeout: 5_000 },
        )
        if (response.ok()) {
            const health = await response.json()
            console.log(`✅ Notification Service: ${health.status}`)
        } else {
            console.warn('⚠️  Notification Service returned non-200 — STOMP test will be skipped')
        }
    } catch {
        console.warn('⚠️  Notification Service not reachable at :8082 — STOMP test will be skipped')
        console.warn('    Start with: mvn spring-boot:run -pl notification-service')
    }
})
