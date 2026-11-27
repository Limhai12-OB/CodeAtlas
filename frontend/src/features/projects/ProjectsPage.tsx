import { FileArchive, FolderGit2, GitBranch, HardDrive, Plus } from 'lucide-react'
import { Link } from 'react-router'
import { useProjects, type ProjectSummary } from '@/api/projects'
import { ErrorState, Spinner } from '@/components/StatusViews'
import { Button } from '@/components/ui/button'
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip'

const sourceIcon = { GITHUB: GitBranch, ZIP: FileArchive, LOCAL: HardDrive } as const

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' })

function ImportButton() {
  // Repository import ships in M2. The button is visible but disabled rather than faked.
  return (
    <Tooltip>
      <TooltipTrigger asChild>
        <span tabIndex={0}>
          <Button size="sm" disabled>
            <Plus /> Import repository
          </Button>
        </span>
      </TooltipTrigger>
      <TooltipContent>Repository import arrives in milestone M2</TooltipContent>
    </Tooltip>
  )
}

function ProjectRow({ project }: { project: ProjectSummary }) {
  const Icon = sourceIcon[project.sourceType]
  return (
    <li>
      <Link
        to={`/p/${project.id}/overview`}
        className="grid grid-cols-[1fr_auto] items-center gap-4 px-4 py-3 transition-colors hover:bg-accent/60"
      >
        <div className="min-w-0">
          <div className="flex items-center gap-2">
            <Icon className="size-4 shrink-0 text-muted-foreground" aria-label={project.sourceType} />
            <span className="truncate font-medium">{project.name}</span>
          </div>
          {(project.description || project.repositoryUrl) && (
            <p className="mt-0.5 truncate pl-6 text-[13px] text-muted-foreground">
              {project.description ?? project.repositoryUrl}
            </p>
          )}
        </div>
        <span className="text-xs text-muted-foreground tabular-nums">
          Updated {dateFormat.format(new Date(project.updatedAt))}
        </span>
      </Link>
    </li>
  )
}

export function ProjectsPage() {
  const projects = useProjects()

  return (
    <div className="mx-auto w-full max-w-4xl px-6 py-8">
      <div className="mb-6 flex items-end justify-between gap-4">
        <div>
          <h1 className="text-xl font-semibold tracking-tight">Projects</h1>
          <p className="mt-1 text-muted-foreground">Repositories you have imported for analysis.</p>
        </div>
        <ImportButton />
      </div>

      {projects.isPending && (
        <div className="grid place-items-center py-16">
          <Spinner label="Loading projects" />
        </div>
      )}

      {projects.isError && (
        <ErrorState title="Couldn't load projects" message={projects.error.message} onRetry={() => projects.refetch()} />
      )}

      {projects.data?.length === 0 && (
        <div className="flex flex-col items-center gap-2 rounded-xl border border-dashed px-6 py-16 text-center">
          <FolderGit2 className="size-6 text-muted-foreground" aria-hidden="true" />
          <p className="font-medium">No projects yet</p>
          <p className="max-w-sm text-muted-foreground">
            Import a Java / Spring Boot repository from GitHub or a ZIP archive to map its architecture.
          </p>
        </div>
      )}

      {projects.data && projects.data.length > 0 && (
        <ul className="divide-y overflow-hidden rounded-xl border bg-card">
          {projects.data.map((p) => (
            <ProjectRow key={p.id} project={p} />
          ))}
        </ul>
      )}
    </div>
  )
}
