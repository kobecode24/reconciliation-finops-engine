import { defineConfig } from '@playwright/test'

/** Needs the running system, see "Run it" in the README. */
export default defineConfig({
    testDir: './e2e',
    timeout: 90_000,
    expect: { timeout: 20_000 },
    retries: process.env.CI ? 1 : 0,
    reporter: process.env.CI ? [['github'], ['html', { open: 'never' }]] : 'list',
    use: { baseURL: 'http://localhost:5173', viewport: { width: 1360, height: 900 }, trace: 'on-first-retry',
        launchOptions: { executablePath: process.env.CHROMIUM_PATH } },
    webServer: { command: 'npm run dev', url: 'http://localhost:5173', reuseExistingServer: true },
})
