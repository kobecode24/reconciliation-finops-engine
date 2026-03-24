import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
    testDir: './e2e',

    // Extended timeout: Temporal workflows + file upload can take 30s+
    timeout: 60_000,

    expect: {
        // Extended timeout: auth hydration + API responses take time
        timeout: 10_000,
    },

    // Retry on CI to absorb transient network spikes
    retries: process.env.CI ? 2 : 0,

    // Parallelize on CI for speed; unlimited locally
    workers: process.env.CI ? 4 : undefined,

    // Rich reports: HTML locally, GitHub annotations in CI
    reporter: process.env.CI ? [['github'], ['html']] : 'html',

    use: {
        baseURL: 'http://localhost:5173',
        viewport: { width: 1920, height: 1080 },
        isMobile: false,

        // Doc C recommendation: retain artifacts ONLY on failure (saves disk)
        trace: 'retain-on-failure',
        video: 'retain-on-failure',
        screenshot: 'only-on-failure',

        // Phase 4C: Prevent Chromium out-of-memory OOM silent kills in Docker
        launchOptions: {
            args: ['--disable-dev-shm-usage', '--disable-gpu'],
        },
    },

    projects: [
        // ── Phase 0: Validate Docker infrastructure health ──
        {
            name: 'infrastructure-check',
            testMatch: /infra\.setup\.ts/,
        },

        // ── Phase 1: Auth setup — runs ONCE per role ──
        {
            name: 'setup',
            testMatch: /auth\.setup\.ts/,
            dependencies: ['infrastructure-check'],
        },

        // ── Phase 2: Admin test suite — full access ──
        {
            name: 'chromium-admin',
            // Exclude rbac.spec.ts — RBAC tests assert analyst restrictions
            // and must only run with analyst storageState (chromium-analyst project)
            testIgnore: /rbac\.spec\.ts/,
            use: {
                ...devices['Desktop Chrome'],
                // storageState dynamically mapped by fixtures.ts based on workerIndex
            },
            dependencies: ['setup'],
        },

        // ── Phase 3: Analyst test suite — restricted access (RBAC E2E) ──
        {
            name: 'chromium-analyst',
            testMatch: /rbac\.spec\.ts/,
            use: {
                ...devices['Desktop Chrome'],
                // storageState dynamically mapped by fixtures.ts based on workerIndex
            },
            dependencies: ['setup'],
        },
    ],

    webServer: [
        // 1. Docker stack: PostgreSQL, MinIO, Keycloak, Kafka, Temporal
        {
            command: 'docker-compose -f ../docker-compose.yml up -d',
            url: 'http://localhost:8180/realms/master',
            // Docker containers need 60-120s to fully initialize
            timeout: 120_000,
            // Locally: reuse running containers. CI: always fresh
            reuseExistingServer: !process.env.CI,
        },
        // 2. Vite dev server — MUST have VITE_E2E=true so that oidc-config.ts
        //    disables monitorSession and automaticSilentRenew.
        //    monitorSession launches a hidden Keycloak check_session_iframe;
        //    in a headless browser this CLEARS the injected storageState token
        //    causing auth.isAuthenticated to flip false after a few seconds.
        //
        //    reuseExistingServer: false on every run ensures the E2E Vite process
        //    starts with VITE_E2E=true (a manually started 'npm run dev' might not have it).
        {
            // '-- --force' bypasses Vite's disk cache (.vite folder) — essential when
            // VITE_E2E=true must be freshly compiled into the bundle. Without --force,
            // a stale cache from a prior 'npm run dev' (without VITE_E2E) would have
            // monitorSession:true burned in, silently killing injected auth tokens.
            command: 'npm run dev -- --force',
            url: 'http://localhost:5173',
            timeout: 60_000,          // --force re-bundle takes longer than a warm start
            reuseExistingServer: false,
            env: {
                ...process.env,
                VITE_E2E: 'true',
            },
        },
    ],

    // Doc C Gotcha #3: docker-compose -d creates processes OUTSIDE Node.js
    // process tree. Playwright's SIGKILL can't reach them.
    // Use globalTeardown to explicitly stop containers in CI.
    globalTeardown: process.env.CI
        ? './e2e/global-teardown.ts'
        : undefined,
})
