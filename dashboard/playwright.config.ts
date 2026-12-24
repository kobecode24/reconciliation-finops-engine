import { defineConfig } from '@playwright/test'

/** Needs the running system, see "Run it" in the README. BASE_URL tests another address, like the finished container.
 *  Names that end with .localhost have certificates that were made on this machine. */
const baseURL = process.env.BASE_URL ?? 'http://localhost:5173'

export default defineConfig({
    testDir: './e2e',
    timeout: 90_000,
    expect: { timeout: 20_000 },
    retries: process.env.CI ? 1 : 0,
    reporter: process.env.CI ? [['github'], ['html', { open: 'never' }]] : 'list',
    use: { baseURL, ignoreHTTPSErrors: baseURL.includes('.localhost'), viewport: { width: 1360, height: 900 }, trace: 'on-first-retry',
        launchOptions: { executablePath: process.env.CHROMIUM_PATH } },
    webServer: process.env.BASE_URL ? undefined : { command: 'npm run dev', url: baseURL, reuseExistingServer: true },
})
