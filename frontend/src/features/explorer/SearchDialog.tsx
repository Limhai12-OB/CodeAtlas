import { useState } from 'react'
import { useSymbolSearch, type NodeSummary } from '@/api/graph'
import { Command, CommandEmpty, CommandGroup, CommandInput, CommandItem, CommandList } from '@/components/ui/command'
import { Dialog, DialogContent, DialogDescription, DialogTitle } from '@/components/ui/dialog'
import { KindBadge } from './canvas/KindBadge'
import { kindLabel } from './canvas/kinds'

interface Props {
  snapshotId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  onPick: (node: NodeSummary) => void
}

/** ⌘K symbol search; picking a result reveals it in the graph. */
export function SearchDialog({ snapshotId, open, onOpenChange, onPick }: Props) {
  const [query, setQuery] = useState('')
  const results = useSymbolSearch(snapshotId, query)
  const hits = query.trim().length >= 2 ? (results.data ?? []) : []

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => {
        onOpenChange(next)
        if (!next) setQuery('')
      }}
    >
      <DialogContent className="top-[20%] translate-y-0 overflow-hidden p-0 sm:max-w-[560px]" showCloseButton={false}>
        <DialogTitle className="sr-only">Find a symbol</DialogTitle>
        <DialogDescription className="sr-only">Search packages, types, methods and fields by name</DialogDescription>
        {/* Results are ranked by the server; client-side fuzzy filtering would reorder them. */}
        <Command shouldFilter={false} className="[&_[cmdk-group-heading]]:px-2 [&_[cmdk-group-heading]]:text-muted-foreground [&_[cmdk-item]]:py-2">
      <CommandInput placeholder="Find a class, method, field or package…" value={query} onValueChange={setQuery} />
      <CommandList>
        {query.trim().length < 2 ? (
          <div className="py-6 text-center text-[13px] text-muted-foreground">Type at least two characters.</div>
        ) : (
          <CommandEmpty>{results.isFetching ? 'Searching…' : 'No matching symbols.'}</CommandEmpty>
        )}
        {hits.length > 0 && (
          <CommandGroup heading="Symbols">
            {hits.map((n) => (
              <CommandItem
                key={n.id}
                value={String(n.id)}
                onSelect={() => {
                  onPick(n)
                  onOpenChange(false)
                  setQuery('')
                }}
              >
                <KindBadge kind={n.kind} />
                <div className="flex min-w-0 flex-col">
                  <span className="truncate">{n.name}</span>
                  <span className="truncate font-mono text-[11px] text-muted-foreground">{n.qualifiedName}</span>
                </div>
                <span className="ml-auto shrink-0 text-[11px] text-muted-foreground">
                  {kindLabel(n.kind)}
                  {n.test ? ' · test' : ''}
                </span>
              </CommandItem>
            ))}
          </CommandGroup>
        )}
      </CommandList>
        </Command>
      </DialogContent>
    </Dialog>
  )
}
