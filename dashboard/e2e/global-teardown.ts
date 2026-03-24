/**
 * Global Teardown — CI Docker Cleanup
 *
 * Doc C Gotcha #3: docker-compose up -d creates containers
 * OUTSIDE the Node.js process tree. Playwright's SIGKILL
 * only kills the shell that ran the command, NOT the containers.
 *
 * This teardown explicitly stops and removes all containers
 * to prevent zombie processes and port collisions in CI.
 *
 * Only runs in CI (configured in playwright.config.ts).
 */
import { execSync } from 'child_process'
import path from 'path'

export default function globalTeardown() {
    const composeFile = path.resolve(__dirname, '../../docker-compose.yml')
    try {
        execSync(`docker-compose -f "${composeFile}" down -v`, {
            stdio: 'inherit',
            timeout: 30_000,
        })
    } catch (error) {
        console.warn('Docker teardown warning:', error)
    }
}
