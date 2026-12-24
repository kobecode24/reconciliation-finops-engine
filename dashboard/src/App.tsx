import { BrowserRouter, Routes, Route } from 'react-router-dom'
import { AuthProvider, useAuth } from 'react-oidc-context'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { oidcConfig } from '@/lib/oidc-config'
import { GUEST } from '@/lib/constants'
import { ResetNote } from '@/components/layout/ResetNote'
import { AppLayout } from '@/components/layout/AppLayout'
import { DashboardPage } from '@/pages/DashboardPage'
import { RunsPage } from '@/pages/RunsPage'
import { NewRunPage } from '@/pages/NewRunPage'
import { RunPage } from '@/pages/RunPage'
import { ReviewPage } from '@/pages/ReviewPage'
import { BreaksPage } from '@/pages/BreaksPage'
import { FilesPage } from '@/pages/FilesPage'
import { BatchPage } from '@/pages/BatchPage'
import { RulesPage } from '@/pages/RulesPage'
import { HistoryPage } from '@/pages/HistoryPage'
import { AuditPage } from '@/pages/AuditPage'
import { NotFoundPage } from '@/pages/NotFoundPage'
import { isAxiosError } from 'axios'
import { Loader2 } from 'lucide-react'

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 30_000,
      // Errors of the user (4xx) do not go away by asking again
      retry: (count, error) => count < 2 && !(isAxiosError(error) && (error.response?.status ?? 500) < 500),
      refetchOnWindowFocus: true,
    },
  },
})

function AuthenticatedApp() {
  const auth = useAuth()

  if (auth.isLoading) {
    return (
      <div className="flex h-screen items-center justify-center bg-background">
        <div className="flex flex-col items-center gap-4">
          <Loader2 className="h-8 w-8 animate-spin text-primary" />
          <p className="text-sm text-muted-foreground">Authenticating...</p>
        </div>
      </div>
    )
  }

  if (auth.error) {
    return (
      <div className="flex h-screen items-center justify-center bg-background">
        <div className="max-w-md rounded-xl border border-destructive/50 bg-card p-8 text-center">
          <h2 className="mb-2 text-lg font-semibold text-destructive">
            Authentication Error
          </h2>
          <p className="mb-4 text-sm text-muted-foreground">
            {auth.error.message}
          </p>
          <button
            onClick={() => auth.signinRedirect()}
            className="rounded-lg bg-primary px-4 py-2 text-sm font-medium text-primary-foreground transition-colors hover:bg-primary/90"
          >
            Retry Login
          </button>
        </div>
      </div>
    )
  }

  if (!auth.isAuthenticated) {
    return (
      <div className="flex h-screen items-center justify-center bg-background">
        <div className="max-w-md rounded-xl border border-border bg-card p-10 text-center shadow-2xl">
          <div className="mx-auto mb-6 flex h-16 w-16 items-center justify-center rounded-2xl bg-primary/10">
            <svg className="h-8 w-8 text-primary" fill="none" viewBox="0 0 24 24" stroke="currentColor">
              <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M12 15v2m-6 4h12a2 2 0 002-2v-6a2 2 0 00-2-2H6a2 2 0 00-2 2v6a2 2 0 002 2zm10-10V7a4 4 0 00-8 0v4h8z" />
            </svg>
          </div>
          <h1 className="mb-2 text-2xl font-bold text-foreground">
            FinOps Reconciliation
          </h1>
          <p className="mb-8 text-sm text-muted-foreground">
            Sign in with your organizational account to access the dashboard
          </p>
          {GUEST && (
            <div className="mb-3">
              <button
                onClick={() => auth.signinRedirect({ login_hint: GUEST })}
                className="w-full rounded-lg bg-primary px-6 py-3 text-sm font-semibold text-primary-foreground shadow-lg transition-all hover:bg-primary/90 hover:shadow-xl active:scale-[0.98]"
              >
                Look around as guest
              </button>
              <p className="mt-2 text-sm text-foreground">
                User name and password: <code className="font-mono font-semibold">{GUEST}</code>
              </p>
              <p className="mt-1 text-xs text-muted-foreground">Guests see everything and change nothing.</p>
              <ResetNote className="mt-1 text-xs text-muted-foreground" />
            </div>
          )}
          <button
            onClick={() => auth.signinRedirect()}
            className={GUEST ? 'text-sm text-muted-foreground underline hover:text-foreground'
              : 'w-full rounded-lg bg-primary px-6 py-3 text-sm font-semibold text-primary-foreground shadow-lg transition-all hover:bg-primary/90 hover:shadow-xl active:scale-[0.98]'}
          >
            Sign in with Keycloak
          </button>
        </div>
      </div>
    )
  }

  return (
    <Routes>
      <Route element={<AppLayout />}>
        <Route index element={<DashboardPage />} />
        <Route path="runs" element={<RunsPage />} />
        <Route path="runs/new" element={<NewRunPage />} />
        <Route path="runs/:runId" element={<RunPage />} />
        <Route path="review" element={<ReviewPage />} />
        <Route path="breaks" element={<BreaksPage />} />
        <Route path="files" element={<FilesPage />} />
        <Route path="batch/:batchId" element={<BatchPage />} />
        <Route path="rules" element={<RulesPage />} />
        <Route path="history" element={<HistoryPage />} />
        <Route path="audit" element={<AuditPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  )
}

export default function App() {
  return (
    <AuthProvider {...oidcConfig}>
      <QueryClientProvider client={queryClient}>
        <BrowserRouter>
          <AuthenticatedApp />
        </BrowserRouter>
      </QueryClientProvider>
    </AuthProvider>
  )
}
