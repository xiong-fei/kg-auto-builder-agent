import type { LayoutOptions } from '@antv/g6'

export type G6LayoutMode = 'force' | 'dagre' | 'circular'

export function createLayoutConfig(mode: G6LayoutMode): LayoutOptions {
  if (mode === 'dagre') {
    return {
      type: 'dagre',
      rankdir: 'LR',
      nodesep: 68,
      ranksep: 136
    }
  }
  if (mode === 'circular') {
    return {
      type: 'circular',
      radius: 260
    }
  }
  return {
    type: 'd3-force',
    preventOverlap: true,
    nodeSize: 96,
    collide: {
      radius: 66,
      strength: 0.92
    },
    link: {
      distance: 196
    },
    manyBody: {
      strength: -560
    }
  }
}

export function truncateLabel(text: string, maxLen = 14): string {
  if (!text) return ''
  return text.length > maxLen ? `${text.slice(0, maxLen - 1)}…` : text
}
