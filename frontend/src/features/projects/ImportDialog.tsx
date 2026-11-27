import { FileArchive, FolderOpen, GitBranch, Plus } from 'lucide-react'
import { useState, type FormEvent, type ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { useStartAnalysis, useUploadArchive } from '@/api/analyses'
import { useCapabilities, useCreateProject } from '@/api/projects'
import { InlineError } from '@/components/StatusViews'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Progress } from '@/components/ui/progress'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { formatBytes } from '@/lib/format'
import { suggestName } from './suggestName'

function Field({ id, label, hint, children }: { id: string; label: string; hint?: string; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-1.5">
      <Label htmlFor={id}>{label}</Label>
      {children}
      {hint && <p className="text-xs text-muted-foreground">{hint}</p>}
    </div>
  )
}

function GitHubForm({ onDone }: { onDone: (projectId: string) => void }) {
  const [url, setUrl] = useState('')
  const [name, setName] = useState('')
  const [branch, setBranch] = useState('')
  const [nameTouched, setNameTouched] = useState(false)
  const create = useCreateProject()
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const onSubmit = async (e: FormEvent) => {
    e.preventDefault()
    setError(null)
    setBusy(true)
    try {
      const project = await create.mutateAsync({
        name: name.trim() || suggestName(url),
        sourceType: 'GITHUB',
        repositoryUrl: url.trim(),
        branch: branch.trim() || undefined,
      })
      onDone(project.id)
    } catch (err) {
      setError((err as Error).message)
      setBusy(false)
    }
  }

  return (
    <form onSubmit={onSubmit} className="flex flex-col gap-4">
      <Field id="gh-url" label="Repository URL" hint="Public repositories only for now.">
        <Input
          id="gh-url"
          required
          placeholder="https://github.com/spring-projects/spring-petclinic"
          value={url}
          onChange={(e) => {
            setUrl(e.target.value)
            if (!nameTouched) setName(suggestName(e.target.value))
          }}
          className="font-mono text-[13px]"
        />
      </Field>
      <div className="grid grid-cols-2 gap-3">
        <Field id="gh-name" label="Project name">
          <Input
            id="gh-name"
            required
            maxLength={100}
            value={name}
            onChange={(e) => {
              setName(e.target.value)
              setNameTouched(true)
            }}
          />
        </Field>
        <Field id="gh-branch" label="Branch" hint="Empty = repository default">
          <Input id="gh-branch" maxLength={200} value={branch} onChange={(e) => setBranch(e.target.value)} />
        </Field>
      </div>
      {error && <InlineError>{error}</InlineError>}
      <Button type="submit" disabled={busy}>
        {busy ? 'Importing…' : 'Import and analyse'}
      </Button>
    </form>
  )
}

function ZipForm({ maxBytes, onDone }: { maxBytes: number | undefined; onDone: (projectId: string) => void }) {
  const [file, setFile] = useState<File | null>(null)
  const [name, setName] = useState('')
  const [progress, setProgress] = useState<number | null>(null)
  const upload = useUploadArchive()

  const tooLarge = !!file && !!maxBytes && file.size > maxBytes

  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    if (!file || tooLarge) return
    const form = new FormData()
    form.append('name', name.trim() || suggestName(file.name))
    form.append('archive', file)
    setProgress(0)
    upload.mutate(
      { url: '/api/v1/projects/upload', form, onProgress: setProgress },
      { onSuccess: (started) => onDone(started.projectId), onError: () => setProgress(null) },
    )
  }

  return (
    <form onSubmit={onSubmit} className="flex flex-col gap-4">
      <Field
        id="zip-file"
        label="ZIP archive"
        hint={maxBytes ? `Up to ${formatBytes(maxBytes)}. Repository code is never executed.` : undefined}
      >
        <Input
          id="zip-file"
          type="file"
          accept=".zip,application/zip"
          required
          onChange={(e) => {
            const f = e.target.files?.[0] ?? null
            setFile(f)
            if (f && !name) setName(suggestName(f.name))
          }}
        />
      </Field>
      <Field id="zip-name" label="Project name">
        <Input id="zip-name" required maxLength={100} value={name} onChange={(e) => setName(e.target.value)} />
      </Field>
      {tooLarge && <InlineError>This file is larger than {formatBytes(maxBytes!)}.</InlineError>}
      {upload.isError && <InlineError>{upload.error.message}</InlineError>}
      {progress !== null && !upload.isError && (
        <div className="flex items-center gap-3">
          <Progress value={progress * 100} aria-label="Upload progress" className="h-1.5" />
          <span className="w-10 text-right text-xs text-muted-foreground tabular-nums">{Math.round(progress * 100)}%</span>
        </div>
      )}
      <Button type="submit" disabled={upload.isPending || tooLarge}>
        {upload.isPending ? 'Uploading…' : 'Upload and analyse'}
      </Button>
    </form>
  )
}

function LocalForm({ onDone }: { onDone: (projectId: string) => void }) {
  const [path, setPath] = useState('')
  const [name, setName] = useState('')
  const create = useCreateProject()

  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    const fallback = path.replace(/\/+$/, '').split('/').pop() ?? 'project'
    create.mutate(
      { name: name.trim() || fallback, sourceType: 'LOCAL', localPath: path.trim() },
      { onSuccess: (project) => onDone(project.id) },
    )
  }

  return (
    <form onSubmit={onSubmit} className="flex flex-col gap-4">
      <Field id="local-path" label="Directory on the server" hint="Must be inside a folder the server administrator allowed.">
        <Input
          id="local-path"
          required
          placeholder="/srv/repos/my-service"
          value={path}
          onChange={(e) => setPath(e.target.value)}
          className="font-mono text-[13px]"
        />
      </Field>
      <Field id="local-name" label="Project name">
        <Input id="local-name" maxLength={100} value={name} onChange={(e) => setName(e.target.value)} />
      </Field>
      {create.isError && <InlineError>{create.error.message}</InlineError>}
      <Button type="submit" disabled={create.isPending}>
        {create.isPending ? 'Importing…' : 'Import and analyse'}
      </Button>
    </form>
  )
}

/** Creates a project from GitHub, a ZIP upload or a server directory, then starts its first analysis. */
export function ImportDialog() {
  const [open, setOpen] = useState(false)
  const capabilities = useCapabilities()
  const navigate = useNavigate()
  const start = useStartAnalysis()

  // GITHUB and LOCAL projects need an explicit start; ZIP uploads are queued by the upload itself.
  const finish = (projectId: string, needsStart: boolean) => {
    const go = () => {
      setOpen(false)
      navigate(`/p/${projectId}/history`)
    }
    if (!needsStart) return go()
    start.mutate({ projectId }, { onSettled: go })
  }

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger asChild>
        <Button size="sm">
          <Plus /> Import repository
        </Button>
      </DialogTrigger>
      <DialogContent className="sm:max-w-[520px]">
        <DialogHeader>
          <DialogTitle>Import a repository</DialogTitle>
          <DialogDescription>
            CodeAtlas reads the sources as data and never builds or runs them.
          </DialogDescription>
        </DialogHeader>
        <Tabs defaultValue="github">
          <TabsList className="w-full">
            <TabsTrigger value="github">
              <GitBranch /> GitHub
            </TabsTrigger>
            <TabsTrigger value="zip">
              <FileArchive /> ZIP archive
            </TabsTrigger>
            {capabilities.data?.localImportEnabled && (
              <TabsTrigger value="local">
                <FolderOpen /> Server folder
              </TabsTrigger>
            )}
          </TabsList>
          <TabsContent value="github" className="pt-3">
            <GitHubForm onDone={(id) => finish(id, true)} />
          </TabsContent>
          <TabsContent value="zip" className="pt-3">
            <ZipForm maxBytes={capabilities.data?.maxArchiveBytes} onDone={(id) => finish(id, false)} />
          </TabsContent>
          {capabilities.data?.localImportEnabled && (
            <TabsContent value="local" className="pt-3">
              <LocalForm onDone={(id) => finish(id, true)} />
            </TabsContent>
          )}
        </Tabs>
      </DialogContent>
    </Dialog>
  )
}
