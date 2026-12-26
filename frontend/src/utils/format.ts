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
 * Highlight one or more evidence snippets inside chunk text using #FEF08A fluorescent yellow mark.
 */
export function highlightEvidenceText(content: string, snippets: string[]): string {
  if (!content) return ''
  const safeContent = escapeHtml(content)
  const validSnippets = snippets
    .map((s) => s?.trim())
    .filter((s): s is string => Boolean(s && s.length >= 2))
    .sort((a, b) => b.length - a.length)

  if (validSnippets.length === 0) return safeContent

  let result = safeContent
  for (const snippet of validSnippets) {
    const escapedSnippet = escapeHtml(snippet)
    const regexSafe = escapedSnippet.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
    if (regexSafe.length < 2) continue
    try {
      const re = new RegExp(`(${regexSafe})`, 'gi')
      if (re.test(result)) {
        result = result.replace(re, '<mark class="kg-highlight-mark">$1</mark>')
        break
      }
      // Fallback: try shorter clause before punctuation or parenthetical
      const clauses = snippet
        .split(/[，。；;、\n（(）)]/)
        .map((c) => c.trim())
        .filter((c) => c.length >= 4)
        .sort((a, b) => b.length - a.length)
      let matchedClause = false
      for (const clause of clauses) {
        const ec = escapeHtml(clause).replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
        const cre = new RegExp(`(${ec})`, 'gi')
        if (cre.test(result)) {
          result = result.replace(cre, '<mark class="kg-highlight-mark">$1</mark>')
          matchedClause = true
          break
        }
      }
      if (matchedClause) break
    } catch {
      // Ignore malformed regex
    }
  }
  return result
}

export interface ConflictDiffPair {
  field: string
  oldValue: string
  newValue: string
}

/**
 * Extracts structured old -> new conflict pairs from record.existingProperties, properties ("A / B"), or validationErrors ("A vs B").
 */
export function extractConflictDiffs(record: ExtractionRecordVO): ConflictDiffPair[] {
  const diffs: ConflictDiffPair[] = []
  const seenFields = new Set<string>()

  // 1. Compare existingProperties vs properties
  if (record.existingProperties && record.properties) {
    for (const [k, newVal] of Object.entries(record.properties)) {
      const oldVal = record.existingProperties[k]
      if (oldVal !== undefined && String(oldVal) !== String(newVal)) {
        diffs.push({ field: k, oldValue: String(oldVal), newValue: String(newVal ?? '') })
        seenFields.add(k)
      }
    }
  }

  // 2. Detect slash-separated multi-value conflicts like "40 MWh / 42 MWh"
  if (record.properties) {
    for (const [k, val] of Object.entries(record.properties)) {
      if (seenFields.has(k)) continue
      const str = String(val ?? '')
      if (str.includes(' / ')) {
        const [left, right] = str.split(' / ').map((s) => s.trim())
        if (left && right && left !== right) {
          diffs.push({ field: k, oldValue: left, newValue: right })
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
          newValue: match[3].trim()
        })
        seenFields.add(field)
      }
    }
  }

  return diffs
}
