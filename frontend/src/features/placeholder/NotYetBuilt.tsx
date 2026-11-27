import type { ProjectSection } from '@/app/navigation'

/**
 * Honest placeholder for sections that do not exist yet. It never shows mock data,
 * only what the section will do and which milestone delivers it.
 */
export function NotYetBuilt({ section }: { section: ProjectSection }) {
  const Icon = section.icon
  return (
    <div className="mx-auto flex h-full max-w-md flex-col items-center justify-center gap-4 px-6 text-center">
      <div className="grid size-10 place-items-center rounded-lg border bg-card">
        <Icon className="size-5 text-muted-foreground" aria-hidden="true" />
      </div>
      <div>
        <h2 className="text-base font-semibold">{section.label}</h2>
        <p className="mt-1.5 text-muted-foreground">{section.summary}</p>
      </div>
      <p className="rounded-full border px-2.5 py-0.5 font-mono text-[11px] text-muted-foreground">
        Not built yet · planned for {section.milestone}
      </p>
    </div>
  )
}
