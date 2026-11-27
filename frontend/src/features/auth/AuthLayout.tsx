import type { ReactNode } from 'react'
import { LogoMark } from '@/components/Logo'
import { ThemeToggle } from '@/components/ThemeToggle'

export function AuthLayout({ title, children, footer }: { title: string; children: ReactNode; footer: ReactNode }) {
  return (
    <div className="relative grid min-h-dvh place-items-center px-4">
      <div className="absolute top-3 right-3">
        <ThemeToggle />
      </div>
      <div className="w-full max-w-[360px]">
        <div className="mb-6 flex flex-col items-center gap-3 text-center">
          <LogoMark className="size-9" />
          <div>
            <h1 className="text-lg font-semibold tracking-tight">{title}</h1>
            <p className="mt-1 text-muted-foreground">See how your codebase actually works.</p>
          </div>
        </div>
        <div className="rounded-xl border bg-card p-5 shadow-sm">{children}</div>
        <p className="mt-4 text-center text-[13px] text-muted-foreground">{footer}</p>
      </div>
    </div>
  )
}
