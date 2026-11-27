import { Moon, Sun } from 'lucide-react'
import type { ReactNode } from 'react'
import { useMe } from '@/api/auth'
import { cn } from '@/lib/utils'
import { useThemeStore, type Theme } from '@/stores/theme'

const themes: { value: Theme; label: string; icon: typeof Moon }[] = [
  { value: 'dark', label: 'Dark', icon: Moon },
  { value: 'light', label: 'Light', icon: Sun },
]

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

export function SettingsPage() {
  const { theme, setTheme } = useThemeStore()
  const { data: user } = useMe()

  return (
    <div className="mx-auto w-full max-w-3xl px-6 py-8">
      <h1 className="text-xl font-semibold tracking-tight">Settings</h1>

      <Section title="Account" description="Your CodeAtlas identity.">
        <dl className="grid grid-cols-[100px_1fr] gap-y-2 text-[13px]">
          <dt className="text-muted-foreground">Name</dt>
          <dd>{user?.displayName}</dd>
          <dt className="text-muted-foreground">Email</dt>
          <dd className="font-mono">{user?.email}</dd>
        </dl>
      </Section>

      <Section title="Appearance" description="Dark is the default. Your choice is stored in this browser.">
        <div role="radiogroup" aria-label="Theme" className="inline-flex rounded-lg border p-0.5">
          {themes.map(({ value, label, icon: Icon }) => (
            <button
              key={value}
              type="button"
              role="radio"
              aria-checked={theme === value}
              onClick={() => setTheme(value)}
              className={cn(
                'inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-[13px] text-muted-foreground transition-colors',
                theme === value ? 'bg-accent text-foreground' : 'hover:text-foreground',
              )}
            >
              <Icon className="size-3.5" aria-hidden="true" /> {label}
            </button>
          ))}
        </div>
      </Section>

      <Section title="AI provider" description="Local Ollama or no AI at all. Nothing leaves your machine by default.">
        <p className="text-[13px] text-muted-foreground">
          Not configurable yet: provider settings arrive with the assistant in milestone M8. CodeAtlas works
          fully without AI.
        </p>
      </Section>
    </div>
  )
}
