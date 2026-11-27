/** Block structure of assistant answers (see components/Markdown.tsx for what is rendered). */

export type Block =
  | { kind: 'code'; lang: string; text: string }
  | { kind: 'heading'; level: number; text: string }
  | { kind: 'list'; ordered: boolean; items: string[] }
  | { kind: 'paragraph'; text: string }

export function parseBlocks(text: string): Block[] {
  const blocks: Block[] = []
  const lines = text.replace(/\r\n/g, '\n').split('\n')
  let i = 0
  while (i < lines.length) {
    const line = lines[i]!
    const fence = line.match(/^\s*```\s*([\w+-]*)\s*$/)
    if (fence) {
      const code: string[] = []
      i++
      while (i < lines.length && !/^\s*```\s*$/.test(lines[i]!)) code.push(lines[i++]!)
      i++ // closing fence (or end of a still-streaming answer)
      blocks.push({ kind: 'code', lang: fence[1] ?? '', text: code.join('\n') })
      continue
    }
    const heading = line.match(/^(#{1,4})\s+(.*)$/)
    if (heading) {
      blocks.push({ kind: 'heading', level: heading[1]!.length, text: heading[2]! })
      i++
      continue
    }
    const item = line.match(/^\s*([-*]|\d+[.)])\s+(.*)$/)
    if (item) {
      const ordered = /\d/.test(item[1]!)
      const items: string[] = []
      while (i < lines.length) {
        const m = lines[i]!.match(/^\s*([-*]|\d+[.)])\s+(.*)$/)
        if (m) items.push(m[2]!)
        else if (/^\s{2,}\S/.test(lines[i]!) && items.length) items[items.length - 1] += ' ' + lines[i]!.trim()
        else break
        i++
      }
      blocks.push({ kind: 'list', ordered, items })
      continue
    }
    if (!line.trim()) {
      i++
      continue
    }
    const para: string[] = []
    while (i < lines.length && lines[i]!.trim() && !/^\s*```/.test(lines[i]!) && !/^(#{1,4})\s/.test(lines[i]!) &&
      !/^\s*([-*]|\d+[.)])\s+/.test(lines[i]!)) {
      para.push(lines[i++]!)
    }
    blocks.push({ kind: 'paragraph', text: para.join(' ') })
  }
  return blocks
}
