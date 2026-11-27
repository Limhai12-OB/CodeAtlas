import { Fragment, type ReactNode } from 'react'
import { parseBlocks } from '@/lib/markdown'
import { cn } from '@/lib/utils'

/*
 * A deliberately small Markdown renderer for assistant answers (decision #58). It produces only text,
 * emphasis, inline code, code blocks, headings and lists. No links, images or raw HTML are ever rendered,
 * so a model that repeats injected content cannot make the page load or link anything. React escapes all text.
 */

interface Props {
  text: string
  /** Renders [n] citations; unknown numbers are passed too so callers can mark them. */
  renderCitation?: (n: number, key: string) => ReactNode
  className?: string
}

const INLINE = /(`[^`]+`)|(\*\*[^*]+\*\*)|(\*[^*\s][^*]*\*)|(\[\d{1,3}(?:\s*,\s*\d{1,3})*\])/g

function Inline({ text, renderCitation }: { text: string; renderCitation?: Props['renderCitation'] }) {
  const out: ReactNode[] = []
  let last = 0
  let k = 0
  for (const m of text.matchAll(INLINE)) {
    if (m.index! > last) out.push(text.slice(last, m.index))
    const token = m[0]
    if (m[1]) out.push(<code key={k++} className="rounded bg-muted px-1 py-0.5 font-mono text-[0.85em]">{token.slice(1, -1)}</code>)
    else if (m[2]) out.push(<strong key={k++}>{token.slice(2, -2)}</strong>)
    else if (m[3]) out.push(<em key={k++}>{token.slice(1, -1)}</em>)
    else if (m[4]) {
      const numbers = token.slice(1, -1).split(',').map((n) => Number(n.trim()))
      out.push(
        <Fragment key={k++}>
          {numbers.map((n, j) => (renderCitation ? renderCitation(n, `${k}-${j}`) : <span key={`${k}-${j}`}>[{n}]</span>))}
        </Fragment>,
      )
    }
    last = m.index! + token.length
  }
  if (last < text.length) out.push(text.slice(last))
  return <>{out}</>
}

export function Markdown({ text, renderCitation, className }: Props) {
  return (
    <div className={cn('flex flex-col gap-2 leading-relaxed', className)}>
      {parseBlocks(text).map((b, i) => {
        switch (b.kind) {
          case 'code':
            return (
              <pre key={i} className="overflow-x-auto rounded-md border bg-muted/40 p-2.5 font-mono text-[12px] leading-snug">
                <code>{b.text}</code>
              </pre>
            )
          case 'heading':
            return (
              <p key={i} className={cn('font-semibold', b.level <= 2 && 'text-[15px]')}>
                <Inline text={b.text} renderCitation={renderCitation} />
              </p>
            )
          case 'list': {
            const List = b.ordered ? 'ol' : 'ul'
            return (
              <List key={i} className={cn('flex flex-col gap-1 pl-5', b.ordered ? 'list-decimal' : 'list-disc')}>
                {b.items.map((item, j) => (
                  <li key={j}>
                    <Inline text={item} renderCitation={renderCitation} />
                  </li>
                ))}
              </List>
            )
          }
          default:
            return (
              <p key={i}>
                <Inline text={b.text} renderCitation={renderCitation} />
              </p>
            )
        }
      })}
    </div>
  )
}
