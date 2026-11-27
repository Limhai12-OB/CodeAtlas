import { Navigate, type RouteObject } from 'react-router'
import { LoginPage } from '@/features/auth/LoginPage'
import { RegisterPage } from '@/features/auth/RegisterPage'
import { RequireAuth } from '@/features/auth/RequireAuth'
import { ApiExplorerPage } from '@/features/api/ApiExplorerPage'
import { AssistantPage } from '@/features/assistant/AssistantPage'
import { DependenciesPage } from '@/features/dependencies/DependenciesPage'
import { HistoryPage } from '@/features/history/HistoryPage'
import { IssuesPage } from '@/features/issues/IssuesPage'
import { OverviewPage } from '@/features/overview/OverviewPage'
import { NotYetBuilt } from '@/features/placeholder/NotYetBuilt'
import { ProjectSettingsPage } from '@/features/project-settings/ProjectSettingsPage'
import { ProjectsPage } from '@/features/projects/ProjectsPage'
import { SettingsPage } from '@/features/settings/SettingsPage'
import { AppShell } from './AppShell'
import { NotFound } from './NotFound'
import { projectSections } from './navigation'
import { ProjectLayout } from './ProjectLayout'

export const routes: RouteObject[] = [
  { path: '/login', element: <LoginPage /> },
  { path: '/register', element: <RegisterPage /> },
  {
    element: <RequireAuth />,
    children: [
      {
        element: <AppShell />,
        children: [
          { index: true, element: <ProjectsPage /> },
          { path: 'settings', element: <SettingsPage /> },
          {
            path: 'p/:projectId',
            element: <ProjectLayout />,
            children: [
              { index: true, element: <Navigate to="overview" replace /> },
              {
                // The explorer pulls in XYFlow, ELK and CodeMirror: load it only when it is opened.
                path: 'explorer',
                lazy: async () => ({ Component: (await import('@/features/explorer/ExplorerPage')).ExplorerPage }),
              },
              { path: 'overview', element: <OverviewPage /> },
              { path: 'assistant', element: <AssistantPage /> },
              { path: 'issues', element: <IssuesPage /> },
              { path: 'dependencies', element: <DependenciesPage /> },
              { path: 'api', element: <ApiExplorerPage /> },
              { path: 'history', element: <HistoryPage /> },
              { path: 'settings', element: <ProjectSettingsPage /> },
              ...projectSections
                .filter((section) => !section.built)
                .map((section) => ({ path: section.path, element: <NotYetBuilt section={section} /> })),
            ],
          },
        ],
      },
    ],
  },
  { path: '*', element: <NotFound /> },
]
