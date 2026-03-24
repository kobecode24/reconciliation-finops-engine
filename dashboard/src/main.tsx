import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import './index.css'

// Apply saved theme on load
const savedTheme = localStorage.getItem('theme') || 'dark'
document.documentElement.classList.toggle('dark', savedTheme === 'dark')

/**
 * MSW Kill Switch — Environment Variable Guard
 *
 * VITE_ENABLE_MSW=true  → MSW intercepts network (dev with mocks)
 * VITE_ENABLE_MSW unset → MSW disabled (E2E tests, production)
 *
 * Without this guard, Playwright E2E tests would upload files
 * to the MSW mock server instead of the real MinIO Docker container.
 */
async function enableMocking() {
  if (import.meta.env.VITE_ENABLE_MSW !== 'true') {
    return // MSW disabled — real API calls hit Docker backend
  }

  const { worker } = await import('./test/mocks/browser')
  return worker.start({
    onUnhandledRequest: 'bypass', // Don't crash on unmocked requests
  })
}

async function bootstrap() {
  await enableMocking()

  createRoot(document.getElementById('root')!).render(
    <StrictMode>
      <App />
    </StrictMode>,
  )
}

bootstrap()

