import { QueryClientProvider, type QueryClient } from '@tanstack/react-query'
import { useEffect, useState, type ReactNode } from 'react'
import { TooltipProvider } from '@/components/ui/tooltip'
import { applyTheme, useThemeStore } from '@/stores/theme'
import { createQueryClient } from './queryClient'

function ThemeSync() {
  const theme = useThemeStore((s) => s.theme)
  useEffect(() => applyTheme(theme), [theme])
  return null
}

export function AppProviders({ children, queryClient }: { children: ReactNode; queryClient?: QueryClient }) {
  const [client] = useState(() => queryClient ?? createQueryClient())
  return (
    <QueryClientProvider client={client}>
      <TooltipProvider delayDuration={300}>
        <ThemeSync />
        {children}
      </TooltipProvider>
    </QueryClientProvider>
  )
}
