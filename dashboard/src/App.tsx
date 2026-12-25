import { BrowserRouter, Routes, Route } from 'react-router-dom'
import { AuthProvider, useAuth } from 'react-oidc-context'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { oidcConfig } from '@/lib/oidc-config'
import { ResetNote } from '@/components/layout/ResetNote'
import { AppLayout } from '@/components/layout/AppLayout'
import { DashboardPage } from '@/pages/DashboardPage'
import { NotFoundPage } from '@/pages/NotFoundPage'
import { isAxiosError } from 'axios'
import { lazy, type ReactNode } from 'react'
import { Mark } from '@/components/layout/Header'
import { SourceNote } from '@/components/layout/SourceNote'
import { useAuth as useRoles } from '@/hooks/useAuth'
import { GUEST, MEMBERS, ROLES } from '@/lib/constants'
import { buttonClass } from '@/lib/styles'

// Each page is loaded when somebody opens it
const RunsPage = lazy(() => import('@/pages/RunsPage').then((page) => ({ default: page.RunsPage })))
const NewRunPage = lazy(() => import('@/pages/NewRunPage').then((page) => ({ default: page.NewRunPage })))
const RunPage = lazy(() => import('@/pages/RunPage').then((page) => ({ default: page.RunPage })))
const ReviewPage = lazy(() => import('@/pages/ReviewPage').then((page) => ({ default: page.ReviewPage })))
const BreaksPage = lazy(() => import('@/pages/BreaksPage').then((page) => ({ default: page.BreaksPage })))
const FilesPage = lazy(() => import('@/pages/FilesPage').then((page) => ({ default: page.FilesPage })))
const BatchPage = lazy(() => import('@/pages/BatchPage').then((page) => ({ default: page.BatchPage })))
const RulesPage = lazy(() => import('@/pages/RulesPage').then((page) => ({ default: page.RulesPage })))
const HistoryPage = lazy(() => import('@/pages/HistoryPage').then((page) => ({ default: page.HistoryPage })))
const AuditPage = lazy(() => import('@/pages/AuditPage').then((page) => ({ default: page.AuditPage })))
const SystemPage = lazy(() => import('@/pages/SystemPage').then((page) => ({ default: page.SystemPage })))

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

/** The page before the login. The two sides that belong together are what this program is about */
function Entrance({ children }: { children: ReactNode }) {
  return (
    <main className="flex min-h-dvh flex-col bg-shell text-shell-ink">
      <div className="mx-auto flex w-full max-w-[82.5rem] flex-1 flex-col justify-center gap-10 px-5 py-10 md:px-10 lg:flex-row lg:items-center lg:gap-20">
        <div className="flex-1">
          <p className="flex items-center gap-3 text-lg font-bold"><Mark /> FinOps Reconciliation</p>
          <p className="mt-5 max-w-[18ch] text-[2.25rem] leading-[1.1] font-bold text-balance md:text-[3rem]">Does the bank agree with the books?</p>
          <p className="mt-5 max-w-[48ch] text-lg">Rules match what is certain. A model on our own machine proposes the rest. A second person decides, and every step is recorded.</p>
        </div>
        <div className="w-full max-w-md rounded-xl bg-card p-6 text-foreground md:p-8">{children}</div>
      </div>
      <SourceNote className="px-5 pb-5 text-sm md:px-10" />
    </main>
  )
}

function AuthenticatedApp() {
  const auth = useAuth()
  const { roles } = useRoles()

  if (auth.isLoading) {
    return <Entrance><p role="status" className="py-6 text-center">Authenticating...</p></Entrance>
  }

  if (auth.error) {
    return (
      <Entrance>
        <h1 className="text-xl font-bold">You are not signed in</h1>
        <p className="mt-2">The login did not work. Try again. If it happens once more, tell the person who runs the system what is written here:</p>
        <p role="alert" className="mt-3 rounded-lg bg-bad-soft px-4 py-3 break-words">{auth.error.message}</p>
        <button type="button" onClick={() => auth.signinRedirect()} className={`${buttonClass('primary')} mt-5 w-full`}>Retry Login</button>
      </Entrance>
    )
  }

  if (!auth.isAuthenticated) {
    return (
      <Entrance>
        <h1 className="text-xl font-bold">Sign in</h1>
        {GUEST ? (
          <>
            <p className="mt-2">Guests see everything and change nothing. User name and password: <code className="font-semibold">{GUEST}</code></p>
            <button type="button" onClick={() => auth.signinRedirect({ login_hint: GUEST })} className={`${buttonClass('primary')} mt-5 w-full`}>Look around as guest</button>
            <button type="button" onClick={() => auth.signinRedirect()} className={`${buttonClass()} mt-2 w-full`}>Sign in with Keycloak</button>
            <ResetNote className="mt-4 text-sm text-muted-foreground" />
          </>
        ) : (
          <>
            <p className="mt-2">With the account of your organization.</p>
            <button type="button" onClick={() => auth.signinRedirect()} className={`${buttonClass('primary')} mt-5 w-full`}>Sign in with Keycloak</button>
          </>
        )}
      </Entrance>
    )
  }

  // Somebody who runs the platform and belongs to no organization has only one page
  const onlyOperator = roles.includes(ROLES.OPERATOR) && !MEMBERS.some((role) => roles.includes(role))
  return (
    <Routes>
      <Route element={<AppLayout />}>
        <Route index element={onlyOperator ? <SystemPage /> : <DashboardPage />} />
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
        <Route path="system" element={<SystemPage />} />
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
