import type { Source } from './api'

/**
 * Turns citation markers like [1] or [2][3] into Markdown links to the cited docs section,
 * but ONLY in prose: inside code (``` blocks or `inline`), "[0]" is usually array indexing.
 */
export function linkCitations(answer: string, sources: Source[]): string {
  const byNumber = new Map(sources.map((s) => [s.number, s]))

  const linkify = (prose: string) =>
    prose.replace(/\[(\d+)\]/g, (match, n: string) => {
      const source = byNumber.get(Number(n))
      // [[n]](url "title"): renders as a clickable "[n]"; unknown numbers are left as they are
      return source ? `[[${n}]](${source.url} "${source.breadcrumb.replace(/"/g, "'")}")` : match
    })

  // Split on fenced code blocks: odd segments are code, even segments are prose
  return answer
    .split(/(```[\s\S]*?```)/g)
    .map((block, i) =>
      i % 2 === 1
        ? block
        : // Within prose, split on inline code the same way
          block
            .split(/(`[^`\n]*`)/g)
            .map((part, j) => (j % 2 === 1 ? part : linkify(part)))
            .join(''),
    )
    .join('')
}
