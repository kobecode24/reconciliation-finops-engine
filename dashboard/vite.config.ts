import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import path from 'path'

export default defineConfig({
  plugins: [react(), tailwindcss()],

  // ── SockJS global polyfill ───────────────────────────────────
  // sockjs-client is a CommonJS package that references Node's `global`.
  // In browsers `global` doesn't exist. Vite 5 uses esbuild-level
  // substitution (safe) to map `global` → `globalThis` everywhere.
  define: {
    global: 'globalThis',
  },

  resolve: {
    alias: {
      '@': path.resolve(__dirname, './src'),
    },
  },
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
      '/ws': {
        target: 'http://localhost:8080',
        ws: true,
        changeOrigin: true, // Must be true, but rewriteWsOrigin must be omitted for CSWSH security
      },
    },
  },
  test: {
    globals: true,
    environment: 'jsdom',
    setupFiles: ['./src/test/vitest.setup.ts'],
    include: ['src/**/*.{test,spec}.{ts,tsx}'],
    css: false,
    testTimeout: 20_000, // a loaded CI machine needs more than the 5 seconds of the default
    coverage: {
      provider: 'v8',
      reporter: ['text', 'lcov', 'html'],
      include: ['src/**/*.{ts,tsx}'],
      exclude: ['src/test/**', 'src/types/**', 'src/main.tsx', 'src/api/generated/**', 'src/api/contract.ts'],
      thresholds: {
        // ── Global defaults ──
        branches: 80,
        statements: 85,
        // ── Per-file 100% enforcement ──
        // Any new branch added without a test → CI fails
        'src/lib/currency.ts': { branches: 100, statements: 100 },
        'src/components/layout/RoleGuard.tsx': { branches: 100, statements: 100 },
      },
    },
  },
})
