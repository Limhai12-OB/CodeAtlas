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
              ...projectSections.map((section) => ({
                path: section.path,
                element: <NotYetBuilt section={section} />,
              })),
            ],
          },
        ],
      },
    ],
  },
  { path: '*', element: <NotFound /> },
]
