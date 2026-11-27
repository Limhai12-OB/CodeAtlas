import { ChevronLeft } from 'lucide-react'
import { Link, NavLink, Outlet, useParams } from 'react-router'
import { useProjects } from '@/api/projects'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { cn } from '@/lib/utils'
import { projectSections } from './navigation'

/** Project workspace: section navigation on the left, section content on the right. */
export function ProjectLayout() {
  const { projectId } = useParams()
  // M1 has no single-project endpoint yet; the owner-scoped list is the source of truth.
  const projects = useProjects()
  const project = projects.data?.find((p) => p.id === projectId)

  if (projects.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (projects.isError) {
    return <ErrorState message={projects.error.message} onRetry={() => projects.refetch()} />
  }
  if (!project) {
    return <ErrorState title="Project not found" message="It may have been deleted, or you don't have access to it." />
  }

  return (
    <div className="grid h-full grid-cols-[232px_1fr]">
      <aside className="flex min-h-0 flex-col border-r bg-card/40">
        <div className="border-b px-3 py-3">
          <Link to="/" className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground">
            <ChevronLeft className="size-3.5" /> Projects
          </Link>
          <h1 className="mt-1.5 truncate font-semibold" title={project.name}>
            {project.name}
          </h1>
          {project.repositoryUrl && (
            <p className="truncate font-mono text-[11px] text-muted-foreground" title={project.repositoryUrl}>
              {project.repositoryUrl.replace(/^https?:\/\//, '')}
            </p>
          )}
        </div>
        <nav aria-label="Project sections" className="flex flex-col gap-0.5 p-2">
          {projectSections.map(({ path, label, icon: Icon }) => (
            <NavLink
              key={path}
              to={path}
              className={({ isActive }) =>
                cn(
                  'flex items-center gap-2.5 rounded-md px-2.5 py-1.5 text-[13px] text-muted-foreground transition-colors',
                  'hover:bg-accent hover:text-foreground',
                  isActive && 'bg-accent font-medium text-foreground',
                )
              }
            >
              <Icon className="size-4 shrink-0" aria-hidden="true" />
              {label}
            </NavLink>
          ))}
        </nav>
      </aside>
      <section className="min-h-0 overflow-auto">
        <Outlet />
      </section>
    </div>
  )
}
