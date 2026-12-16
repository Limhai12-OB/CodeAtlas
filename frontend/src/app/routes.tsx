import type { ComponentType } from 'react'
import { Navigate, type RouteObject } from 'react-router'
import { LoginPage } from '@/features/auth/LoginPage'
import { RegisterPage } from '@/features/auth/RegisterPage'
import { RequireAuth } from '@/features/auth/RequireAuth'
import { NotYetBuilt } from '@/features/placeholder/NotYetBuilt'
import { ProjectsPage } from '@/features/projects/ProjectsPage'
import { SettingsPage } from '@/features/settings/SettingsPage'
import { AppShell } from './AppShell'
import { NotFound } from './NotFound'
import { projectSections } from './navigation'
import { ProjectLayout } from './ProjectLayout'

/**
 * Project pages load on first visit (each brings its own dependencies, e.g. XYFlow/ELK for the explorer,
 * CodeMirror where source is shown), so signing in and the projects list stay light.
 */
function page<K extends string>(load: () => Promise<Record<K, ComponentType>>, name: K) {
  return async () => ({ Component: (await load())[name] })
}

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
                lazy: page(() => import('@/features/explorer/ExplorerPage'), 'ExplorerPage'),
              },
              { path: 'overview', lazy: page(() => import('@/features/overview/OverviewPage'), 'OverviewPage') },
              { path: 'assistant', lazy: page(() => import('@/features/assistant/AssistantPage'), 'AssistantPage') },
              { path: 'issues', lazy: page(() => import('@/features/issues/IssuesPage'), 'IssuesPage') },
              { path: 'dependencies', lazy: page(() => import('@/features/dependencies/DependenciesPage'), 'DependenciesPage') },
              { path: 'tests', lazy: page(() => import('@/features/testing/EndpointTestsPage'), 'EndpointTestsPage') },
              { path: 'api', lazy: page(() => import('@/features/api/ApiExplorerPage'), 'ApiExplorerPage') },
              { path: 'history', lazy: page(() => import('@/features/history/HistoryPage'), 'HistoryPage') },
              { path: 'settings', lazy: page(() => import('@/features/project-settings/ProjectSettingsPage'), 'ProjectSettingsPage') },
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
