import { java } from '@codemirror/lang-java'
import { HighlightStyle, syntaxHighlighting } from '@codemirror/language'
import { EditorState, RangeSetBuilder, type Extension } from '@codemirror/state'
import { Decoration, EditorView, lineNumbers, ViewPlugin, type DecorationSet } from '@codemirror/view'
import { tags as t } from '@lezer/highlight'
import { useEffect, useRef } from 'react'
import { cn } from '@/lib/utils'

/** Syntax colours from the app's design tokens, so both themes stay consistent and calm. */
const highlight = HighlightStyle.define([
  { tag: [t.keyword, t.modifier, t.controlKeyword, t.definitionKeyword], color: 'var(--code-keyword)' },
  { tag: [t.string, t.special(t.string)], color: 'var(--code-string)' },
  { tag: [t.number, t.bool, t.null], color: 'var(--code-number)' },
  { tag: [t.comment, t.blockComment, t.lineComment, t.docComment], color: 'var(--muted-foreground)', fontStyle: 'italic' },
  { tag: [t.typeName, t.className], color: 'var(--code-type)' },
  { tag: [t.annotation, t.meta], color: 'var(--code-annotation)' },
  { tag: [t.function(t.variableName), t.function(t.propertyName)], color: 'var(--code-function)' },
])

const baseTheme = EditorView.theme({
  '&': { fontSize: '12px', backgroundColor: 'transparent', color: 'var(--foreground)' },
  '.cm-scroller': { fontFamily: 'var(--font-mono)', lineHeight: '1.6' },
  '.cm-gutters': { backgroundColor: 'transparent', border: 'none', color: 'var(--muted-foreground)', opacity: 0.6 },
  '.cm-content': { caretColor: 'transparent' },
  '.cm-line.cm-highlighted': { backgroundColor: 'color-mix(in oklch, var(--primary) 14%, transparent)' },
  '.cm-activeLine': { backgroundColor: 'transparent' },
  '&.cm-focused': { outline: 'none' },
})

function highlightLines(lines: Set<number>): Extension {
  const deco = Decoration.line({ class: 'cm-highlighted' })
  return ViewPlugin.fromClass(
    class {
      decorations: DecorationSet
      constructor(view: EditorView) {
        this.decorations = this.build(view)
      }
      build(view: EditorView) {
        const builder = new RangeSetBuilder<Decoration>()
        for (let n = 1; n <= view.state.doc.lines; n++) {
          if (lines.has(n)) builder.add(view.state.doc.line(n).from, view.state.doc.line(n).from, deco)
        }
        return builder.finish()
      }
    },
    { decorations: (v) => v.decorations },
  )
}

interface Props {
  text: string
  language: string
  /** File line number of the first line of {@code text}. */
  firstLine?: number
  /** File line numbers to highlight. */
  highlighted?: number[]
  /** File line to scroll into view. */
  scrollTo?: number
  className?: string
}

/** Read-only source view (CodeMirror 6): line numbers match the real file even for excerpts. */
export function CodeView({ text, language, firstLine = 1, highlighted = [], scrollTo, className }: Props) {
  const host = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (!host.current) return
    const offset = firstLine - 1
    const local = new Set(highlighted.map((l) => l - offset).filter((l) => l >= 1))
    const view = new EditorView({
      parent: host.current,
      state: EditorState.create({
        doc: text,
        extensions: [
          EditorState.readOnly.of(true),
          EditorView.editable.of(false),
          lineNumbers({ formatNumber: (n) => String(n + offset) }),
          language === 'Java' ? java() : [],
          syntaxHighlighting(highlight),
          baseTheme,
          highlightLines(local),
        ],
      }),
    })
    if (scrollTo !== undefined) {
      const lineNo = Math.min(Math.max(1, scrollTo - offset), view.state.doc.lines)
      view.dispatch({ effects: EditorView.scrollIntoView(view.state.doc.line(lineNo).from, { y: 'center' }) })
    }
    return () => view.destroy()
  }, [text, language, firstLine, highlighted, scrollTo])

  return <div ref={host} className={cn('overflow-hidden rounded-md border bg-card/50', className)} data-testid="code-view" />
}
