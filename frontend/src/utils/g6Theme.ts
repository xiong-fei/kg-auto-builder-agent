import type { LayoutOptions } from '@antv/g6'

export type G6LayoutMode = 'force' | 'dagre' | 'circular'

export function createLayoutConfig(mode: G6LayoutMode): LayoutOptions {
  if (mode === 'dagre') {
    return {
      type: 'dagre',
      rankdir: 'LR',
      nodesep: 48,
      ranksep: 96
    }
  }
  if (mode === 'circular') {
    return {
      type: 'circular',
      radius: 190
    }
  }
  return {
    type: 'd3-force',
    preventOverlap: true,
    nodeSize: 56,
    link: {
      distance: 150
    },
    manyBody: {
      strength: -340
    }
  }
}

export function truncateLabel(text: string, maxLen = 14): string {
  if (!text) return ''
  return text.length > maxLen ? `${text.slice(0, maxLen - 1)}…` : text
}
