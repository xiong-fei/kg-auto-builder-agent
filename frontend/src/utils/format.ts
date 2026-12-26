import type { ExtractionRecordVO } from '@/types/kg'

export function shortHash(hash?: string, len = 8): string {
  if (!hash) return '-'
  return hash.slice(0, len)
}

export function formatTime(iso?: string): string {
  if (!iso) return ''
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

export function formatDateTime(iso?: string): string {
  if (!iso) return '-'
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

export function escapeHtml(raw: string): string {
  return raw
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

/**
 * Strip raw Markdown punctuation (###, **, >, ---, etc.) into clean readable paragraphs.
 */
export function cleanMarkdownText(raw: string): string {
  if (!raw) return ''
  const lines = raw.replace(/\r\n/g, '\n').split('\n')
  const cleaned: string[] = []

  for (const line of lines) {
    const trimmed = line.trim()
    // Drop pure horizontal rules
    if (/^[-*_]{3,}$/.test(trimmed)) continue

    let text = line
      // Headings: ### 2.2 Title -> 2.2 Title
      .replace(/^\s*#{1,6}\s+/, '')
      // Blockquotes: > note -> note
      .replace(/^\s*>\s?/, '')
      // Unordered list marker: - item or * item -> · item
      .replace(/^\s*[-*]\s+/, '· ')
      // Inline bold / italic / code markers
      .replace(/\*\*(.*?)\*\*/g, '$1')
      .replace(/__(.*?)__/g, '$1')
      .replace(/`([^`]+)`/g, '$1')
      // Inline markdown headings inside single-line collapsed snippets
      .replace(/\s+#{1,6}\s+/g, '\n')
      .replace(/\s+---\s+/g, '\n')
      .replace(/\s+>\s+/g, '\n')
      .replace(/\*\*/g, '')

    text = text.replace(/[ \t]{2,}/g, ' ').trimEnd()
    if (!text.trim() && cleaned.length > 0 && cleaned[cleaned.length - 1] === '') {
      continue
    }
    cleaned.push(text)
  }

  return cleaned.join('\n').trim()
}

/**
 * Highlight one or more evidence snippets inside chunk text using #FEF08A fluorescent yellow mark.
 * Automatically cleans raw Markdown punctuation by default for crisp readability.
 */
export function highlightEvidenceText(
  content: string,
  snippets: string[],
  cleanMarkdown = true
): string {
  if (!content) return ''
  const prepared = cleanMarkdown ? cleanMarkdownText(content) : content
  const safeContent = escapeHtml(prepared)
  const validSnippets = snippets
    .map((s) => (cleanMarkdown ? cleanMarkdownText(s || '') : s?.trim()))
    .filter((s): s is string => Boolean(s && s.length >= 2))

  if (validSnippets.length === 0) return safeContent

  const result = safeContent
  for (const snippet of validSnippets) {
    // 1. Exact match
    const escapedSnippet = escapeHtml(snippet)
    const regexSafe = escapedSnippet.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
    if (regexSafe.length >= 2) {
      try {
        const exactRe = new RegExp(`(${regexSafe})`, 'gi')
        if (exactRe.test(result)) {
          return result.replace(exactRe, '<mark class="kg-highlight-mark">$1</mark>')
        }
      } catch {
        // continue
      }
    }

    // 2. Flexible whitespace / bullet prefix match
    const stripped = snippet.replace(/^[·•\-*\s]+/, '').replace(/\s+/g, ' ').trim()
    if (stripped.length >= 4) {
      const escapedStripped = escapeHtml(stripped)
      const tolerantPattern = escapedStripped
        .replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
        .replace(/\s+/g, '\\s+')
      try {
        const mdRe = new RegExp(`(${tolerantPattern})`, 'gi')
        if (mdRe.test(result)) {
          return result.replace(mdRe, '<mark class="kg-highlight-mark">$1</mark>')
        }
      } catch {
        // continue
      }
    }

    // 3. Longest clause fallback (>= 6 chars)
    const clauses = stripped
      .split(/[，。；;、\n（(）)]/)
      .map((c) => c.trim())
      .filter((c) => c.length >= 6)
      .sort((a, b) => b.length - a.length)
    for (const clause of clauses) {
      const ec = escapeHtml(clause).replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
      try {
        const cre = new RegExp(`(${ec})`, 'gi')
        if (cre.test(result)) {
          return result.replace(cre, '<mark class="kg-highlight-mark">$1</mark>')
        }
      } catch {
        // ignore
      }
    }
  }
  return result
}

export interface ConflictDiffPair {
  field: string
  oldValue: string
  newValue: string
  oldSource?: string
  newSource?: string
}

/**
 * Extracts structured old -> new conflict pairs from record.existingProperties, properties ("A / B"),
 * rawEvidence, or validationErrors ("A vs B").
 */
export function extractConflictDiffs(record: ExtractionRecordVO): ConflictDiffPair[] {
  const diffs: ConflictDiffPair[] = []
  const seenFields = new Set<string>()
  const doc0 = record.sourceLocators?.[0]?.filename
  const doc1 = record.sourceLocators?.[1]?.filename

  // 1. Compare existingProperties vs properties
  if (record.existingProperties && record.properties) {
    for (const [k, newVal] of Object.entries(record.properties)) {
      if (k.startsWith('_')) continue
      const oldVal = record.existingProperties[k]
      if (oldVal !== undefined && String(oldVal) !== String(newVal)) {
        diffs.push({
          field: k,
          oldValue: String(oldVal),
          newValue: String(newVal ?? ''),
          oldSource: doc0 || '原有值',
          newSource: doc1 || '新抽取'
        })
        seenFields.add(k)
      }
    }
  }

  // 2. Detect slash-separated multi-value conflicts like "40 MWh / 42 MWh"
  if (record.properties) {
    for (const [k, val] of Object.entries(record.properties)) {
      if (k.startsWith('_') || seenFields.has(k)) continue
      const str = String(val ?? '')
      if (str.includes(' / ')) {
        const [left, right] = str.split(' / ').map((s) => s.trim())
        if (left && right && left !== right) {
          diffs.push({
            field: k,
            oldValue: left,
            newValue: right,
            oldSource: doc0 || '来源 A',
            newSource: doc1 || '来源 B'
          })
          seenFields.add(k)
        }
      }
    }
  }

  // 3. Parse validationErrors pattern like "属性 ratedCapacity ...: 40 MWh vs 42 MWh"
  for (const err of record.validationErrors || []) {
    const match = err.match(/属性\s*([a-zA-Z0-9_]+).*?[:：]\s*([^v]+?)\s+vs\s+(.+)$/i)
    if (match) {
      const field = match[1].trim()
      if (!seenFields.has(field)) {
        diffs.push({
          field,
          oldValue: match[2].trim(),
          newValue: match[3].trim(),
          oldSource: doc0 || '来源 A',
          newSource: doc1 || '来源 B'
        })
        seenFields.add(field)
      }
    }
  }

  return diffs
}
