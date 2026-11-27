import { useState, type FormEvent, type ReactNode } from 'react'
import { useNavigate, useParams } from 'react-router'
import { useAiStatus } from '@/api/assistant'
import { useDeleteProject, useProject, useUpdateProject, type ProjectSummary } from '@/api/projects'
import { Checkbox } from '@/components/ui/checkbox'
import { ErrorState, InlineError, Spinner } from '@/components/StatusViews'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from '@/components/ui/alert-dialog'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'

function Section({ title, description, children }: { title: string; description: string; children: ReactNode }) {
  return (
    <section className="grid gap-4 border-b py-6 last:border-b-0 md:grid-cols-[220px_1fr]">
      <div>
        <h2 className="font-medium">{title}</h2>
        <p className="mt-1 text-[13px] text-muted-foreground">{description}</p>
      </div>
      <div>{children}</div>
    </section>
  )
}

function GeneralForm({ project }: { project: ProjectSummary }) {
  const update = useUpdateProject(project.id)
  const [name, setName] = useState(project.name)
  const [description, setDescription] = useState(project.description ?? '')
  const [branch, setBranch] = useState(project.defaultBranch ?? '')
  const [saved, setSaved] = useState(false)

  const dirty =
    name !== project.name || description !== (project.description ?? '') || branch !== (project.defaultBranch ?? '')

  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    setSaved(false)
    update.mutate(
      {
        name: name.trim(),
        description,
        ...(project.sourceType === 'GITHUB' ? { defaultBranch: branch.trim() } : {}),
      },
      { onSuccess: () => setSaved(true) },
    )
  }

  return (
    <form onSubmit={onSubmit} className="flex max-w-md flex-col gap-4">
      <div className="flex flex-col gap-1.5">
        <Label htmlFor="project-name">Name</Label>
        <Input id="project-name" required maxLength={100} value={name} onChange={(e) => setName(e.target.value)} />
      </div>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor="project-description">Description</Label>
        <Textarea
          id="project-description"
          rows={3}
          maxLength={2000}
          value={description}
          onChange={(e) => setDescription(e.target.value)}
        />
      </div>
      {project.sourceType === 'GITHUB' && (
        <div className="flex flex-col gap-1.5">
          <Label htmlFor="project-branch">Default branch</Label>
          <Input
            id="project-branch"
            placeholder="Repository default"
            maxLength={200}
            value={branch}
            onChange={(e) => setBranch(e.target.value)}
          />
          <p className="text-xs text-muted-foreground">Used by “Analyse”. Leave empty to follow the repository default.</p>
        </div>
      )}
      {update.isError && <InlineError>{update.error.message}</InlineError>}
      <div className="flex items-center gap-3">
        <Button type="submit" size="sm" disabled={!dirty || update.isPending}>
          {update.isPending ? 'Saving…' : 'Save changes'}
        </Button>
        {saved && !dirty && <span className="text-xs text-muted-foreground">Saved</span>}
      </div>
    </form>
  )
}

function SourceInfo({ project }: { project: ProjectSummary }) {
  const rows: [string, string][] = [['Type', { GITHUB: 'GitHub repository', ZIP: 'Uploaded ZIP archive', LOCAL: 'Server folder' }[project.sourceType]]]
  if (project.repositoryUrl) rows.push(['Repository', project.repositoryUrl])
  if (project.localPath) rows.push(['Path', project.localPath])
  return (
    <dl className="grid grid-cols-[100px_1fr] gap-y-2 text-[13px]">
      {rows.map(([k, v]) => (
        <div key={k} className="contents">
          <dt className="text-muted-foreground">{k}</dt>
          <dd className={k === 'Type' ? '' : 'font-mono text-xs break-all'}>{v}</dd>
        </div>
      ))}
    </dl>
  )
}

function DeleteProject({ project }: { project: ProjectSummary }) {
  const remove = useDeleteProject()
  const navigate = useNavigate()
  return (
    <div className="flex flex-col items-start gap-2">
      <AlertDialog>
        <AlertDialogTrigger asChild>
          <Button size="sm" variant="destructive">
            Delete project
          </Button>
        </AlertDialogTrigger>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Delete “{project.name}”?</AlertDialogTitle>
            <AlertDialogDescription>
              All analyses and stored results for this project are permanently deleted. The repository itself is
              not affected.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction
              className="bg-destructive text-white hover:bg-destructive/90"
              onClick={() => remove.mutate(project.id, { onSuccess: () => navigate('/', { replace: true }) })}
            >
              Delete project
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
      {remove.isError && <InlineError>{remove.error.message}</InlineError>}
    </div>
  )
}

function AiConsent({ project }: { project: ProjectSummary }) {
  const update = useUpdateProject(project.id)
  const status = useAiStatus()
  const provider = status.data
  return (
    <div className="flex max-w-md flex-col gap-3 text-[13px]">
      <p className="text-muted-foreground">
        {!provider
          ? 'Checking the server’s AI provider…'
          : !provider.enabled
            ? 'AI is switched off on this server: no repository content is sent anywhere.'
            : provider.external
              ? `This server uses an external AI provider (${provider.provider}). Without consent, the assistant and the semantic index are not available for this project.`
              : `This server uses a local AI provider (${provider.provider}): source excerpts stay on infrastructure the operator controls. Consent only matters if an external provider is configured.`}
      </p>
      <div className="flex items-start gap-2">
        <Checkbox
          id="ai-consent"
          checked={project.aiExternalConsent}
          disabled={update.isPending}
          onCheckedChange={(v) => update.mutate({ aiExternalConsent: v === true })}
        />
        <label htmlFor="ai-consent" className="leading-snug">
          Allow source excerpts of this project to be sent to an external AI provider to answer questions and build the
          semantic index
        </label>
      </div>
      {update.isError && <InlineError>{update.error.message}</InlineError>}
    </div>
  )
}

export function ProjectSettingsPage() {
  const { projectId } = useParams()
  const project = useProject(projectId)

  if (project.isPending) {
    return (
      <div className="grid h-full place-items-center">
        <Spinner />
      </div>
    )
  }
  if (project.isError) return <ErrorState message={project.error.message} />

  return (
    <div className="mx-auto w-full max-w-3xl px-6 py-6">
      <h1 className="text-lg font-semibold tracking-tight">Project settings</h1>
      <Section title="General" description="How this project is labelled in CodeAtlas.">
        <GeneralForm key={project.data.updatedAt} project={project.data} />
      </Section>
      <Section title="Source" description="Where analyses read the code from. Fixed at creation.">
        <SourceInfo project={project.data} />
      </Section>
      <Section title="AI data sharing" description="Whether repository content may be sent to an external AI provider.">
        <AiConsent project={project.data} />
      </Section>
      <Section title="Danger zone" description="Irreversible actions.">
        <DeleteProject project={project.data} />
      </Section>
    </div>
  )
}
