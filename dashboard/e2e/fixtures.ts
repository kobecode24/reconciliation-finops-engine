import { test as base, type BrowserContext } from '@playwright/test';
import * as path from 'path';

type FinOpsFixtures = {
    workerContext: BrowserContext;
    hydratedPage: import('@playwright/test').Page;
};

export const test = base.extend<FinOpsFixtures>({
    // We actively discard the global generic `page` context
    // and manually construct an OS-worker isolated browser context
    workerContext: async ({ browser }, use, testInfo) => {
        const workerId = testInfo.parallelIndex;

        // testInfo.project.name corresponds to 'chromium-admin' or 'chromium-analyst'
        // This ensures RBAC identities are correctly routed
        const role = testInfo.project.name.includes('analyst') ? 'analyst' : 'admin';

        const statePath = path.resolve(`e2e/.auth/${role}-worker-${workerId}.json`);

        // Establish the deeply isolated execution environment
        const context = await browser.newContext({ storageState: statePath });

        await use(context);

        await context.close();
    },

    hydratedPage: async ({ workerContext }, use) => {
        const page = await workerContext.newPage();

        page.on('console', msg => {
            if (msg.type() === 'error') {
                const text = msg.text();

                // ── Soft-warn filters ────────────────────────────────────
                // These are non-fatal browser-level messages that fire on
                // background polling, auto-refresh, or WebSocket fallback.
                // Real failures are caught by test assertions (expect / waitForResponse).
                if (text.includes('WebSocket error: Event')) {
                    console.log(`[Soft Warning] Ignored non-fatal WebSocket disconnect log.`);
                    return;
                }
                if (text.includes('Failed to load resource')) {
                    console.log(`[Soft Warning] Ignored network resource error: ${text}`);
                    return;
                }

                // ── Hard-fail: genuine application errors ────────────────
                console.error(`Browser console error: ${text}`);
                throw new Error(`Browser console error caught: ${text}`);
            }
        });

        page.on('pageerror', error => {
            console.error(`Uncaught exception in browser:`, error);
            throw error;
        });

        await page.goto('/');

        // Explicit, deterministic React application readiness signal
        await page.waitForSelector('body[data-hydration-state="complete"]', {
            state: 'attached',
            timeout: 15_000
        });

        // Yield the pristine, hydrated, mathematically isolated page to the test
        await use(page);
    },
});

export { expect } from '@playwright/test';
