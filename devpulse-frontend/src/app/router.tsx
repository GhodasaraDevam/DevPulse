import { createBrowserRouter, Navigate } from 'react-router-dom'
import { AppShell } from '@/components/layout/app-shell'
import { RouteErrorFallback } from '@/components/shared/error-boundary'
import { NotFoundPage } from '@/components/shared/not-found-page'
import { LazyAnalyticsPage } from '@/features/analytics/lazy-analytics-page'
import { GuestRoute } from '@/features/auth/components/guest-route'
import { ProtectedRoute } from '@/features/auth/components/protected-route'
import { LoginPage } from '@/features/auth/login-page'
import { RegisterPage } from '@/features/auth/register-page'
import { LazyDefectDetailPage } from '@/features/defects/lazy-defect-detail-page'
import { LazyDefectsPage } from '@/features/defects/lazy-defects-page'
import { LazyQaDashboardPage } from '@/features/defects/lazy-qa-dashboard-page'
import { GitHubAppCallbackPage } from '@/features/github/github-app-callback-page'
import { IssuesPage } from '@/features/issues/issues-page'
import { NotificationsPage } from '@/features/notifications/notifications-page'
import { ProjectDetailPage } from '@/features/projects/project-detail-page'
import { ProjectsPage } from '@/features/projects/projects-page'
import { SprintsPage } from '@/features/sprints/sprints-page'
import { SettingsPage } from '@/features/workspace/settings-page'
import { WorkspaceOverviewPage } from '@/features/workspace/workspace-overview-page'
import { WorkspaceSettingsPage } from '@/features/workspace/workspace-settings-page'
import { WorkspacesPage } from '@/features/workspace/workspaces-page'

export const router = createBrowserRouter([
  {
    path: '/',
    element: <Navigate to="/workspaces" replace />,
  },
  {
    element: <GuestRoute />,
    children: [
      {
        path: '/login',
        element: <LoginPage />,
      },
      {
        path: '/register',
        element: <RegisterPage />,
      },
    ],
  },
  {
    element: <ProtectedRoute />,
    errorElement: <RouteErrorFallback />,
    children: [
      {
        element: <AppShell />,
        errorElement: <RouteErrorFallback />,
        children: [
          {
            path: '/workspaces',
            element: <WorkspacesPage />,
          },
          {
            path: '/workspaces/:workspaceId/overview',
            element: <WorkspaceOverviewPage />,
          },
          {
            path: '/workspaces/:workspaceId/projects',
            element: <ProjectsPage />,
          },
          {
            path: '/workspaces/:workspaceId/projects/:projectId',
            element: <ProjectDetailPage />,
          },
          {
            path: '/workspaces/:workspaceId/issues',
            element: <IssuesPage />,
          },
          {
            path: '/workspaces/:workspaceId/defects',
            element: <LazyDefectsPage />,
          },
          {
            path: '/workspaces/:workspaceId/defects/:defectId',
            element: <LazyDefectDetailPage />,
          },
          {
            path: '/workspaces/:workspaceId/qa-dashboard',
            element: <LazyQaDashboardPage />,
          },
          {
            path: '/workspaces/:workspaceId/sprints',
            element: <SprintsPage />,
          },
          {
            path: '/workspaces/:workspaceId/analytics',
            element: <LazyAnalyticsPage />,
          },
          {
            path: '/workspaces/:workspaceId/settings',
            element: <WorkspaceSettingsPage />,
          },
          {
            path: '/notifications',
            element: <NotificationsPage />,
          },
          {
            path: '/github/app/callback',
            element: <GitHubAppCallbackPage />,
          },
          {
            path: '/settings',
            element: <SettingsPage />,
          },
        ],
      },
    ],
  },
  {
    path: '*',
    element: <NotFoundPage />,
  },
])
