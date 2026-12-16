import {
  Bot,
  FlaskConical,
  History,
  LayoutDashboard,
  Network,
  Settings,
  ShieldAlert,
  Waypoints,
  Webhook,
  type LucideIcon,
} from 'lucide-react'

export interface ProjectSection {
  path: string
  label: string
  icon: LucideIcon
  /** Roadmap milestone that delivers the section (docs/05-roadmap-and-risks.md). */
  milestone: string
  summary: string
  /** True once the section has a real page (otherwise an honest placeholder is shown). */
  built?: boolean
}

export const projectSections: ProjectSection[] = [
  {
    path: 'overview',
    label: 'Overview',
    icon: LayoutDashboard,
    milestone: 'M7',
    summary: 'Repository summary, last analysed commit, key metrics, major components and open issues.',
    built: true,
  },
  {
    path: 'explorer',
    label: 'Architecture Explorer',
    icon: Network,
    milestone: 'M5',
    summary: 'Interactive, hierarchical graph of modules, packages and types with evidence-backed relationships.',
    built: true,
  },
  {
    path: 'dependencies',
    label: 'Dependencies',
    icon: Waypoints,
    milestone: 'M6',
    summary: 'Dependency matrix, chains between components, circular dependencies and coupling metrics.',
    built: true,
  },
  {
    path: 'api',
    label: 'API Explorer',
    icon: Webhook,
    milestone: 'M6',
    summary: 'Every HTTP endpoint with its handler → service → repository → entity flow.',
    built: true,
  },
  {
    path: 'tests',
    label: 'Endpoint Tests',
    icon: FlaskConical,
    milestone: 'M10',
    summary: 'Smoke requests to every endpoint of a running copy of the application, each graded with its response.',
    built: true,
  },
  {
    path: 'assistant',
    label: 'AI Assistant',
    icon: Bot,
    milestone: 'M8',
    summary: 'Questions about the codebase answered from retrieved source, with file and line citations.',
    built: true,
  },
  {
    path: 'issues',
    label: 'Architecture Issues',
    icon: ShieldAlert,
    milestone: 'M7',
    summary: 'Cycles, layer violations and coupling hot spots, each with evidence and investigation steps.',
    built: true,
  },
  {
    path: 'history',
    label: 'Analysis History',
    icon: History,
    milestone: 'M2',
    summary: 'Analysis runs for this project with live progress, status and results per snapshot.',
    built: true,
  },
  {
    path: 'settings',
    label: 'Settings',
    icon: Settings,
    milestone: 'M2',
    summary: 'Repository source, default branch and AI data-sharing consent for this project.',
    built: true,
  },
]
