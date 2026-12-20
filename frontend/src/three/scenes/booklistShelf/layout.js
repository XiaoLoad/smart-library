/**
 * 书单 3D 档案书架布局（参考 Wenku8_Flutter 的 ArchiveShelfGeometry）。
 *
 * 每本书是一块立放的「书脊 + 透视封面」：书脊在左、封面沿 (depthX, depthY) 向右上
 * 倾斜后退。书本按档案架方式紧贴重叠排列：每行宽度控制在 rowSpan 附近，
 * 书目少时书距取 pitchMax（仍然重叠，不会出现大空隙），书目多时压到 pitchMin，
 * 保证每本书至少露出一条书脊和一部分封面。
 */

const CONFIG = {
  bookHeight: 1.0,
  coverWidth: 0.72,
  spineWidth: 0.12,
  depthX: 0.66,
  depthY: 0.3,
  coverDrop: 0.1,
  rowSpan: 3.0,
  pitchMin: 0.2,
  pitchMax: 0.22,
  rowGap: 1.36,
  thresholdOne: 22,
  thresholdTwo: 40,
  thresholdThree: 60,
  rowsThree: 3,
  maxRows: 4,
  extractionLeft: 0.44,
  extractionRight: 0.44,
  extractionTop: 0.45,
  bottomPad: 0.26,
  half: 0.5,
}

export const SHELF_CONFIG = CONFIG

/** 根据书目数量决定排数 */
export function shelfRows(count) {
  if (count <= CONFIG.thresholdOne) return 1
  if (count <= CONFIG.thresholdTwo) return 2
  if (count <= CONFIG.thresholdThree) return CONFIG.rowsThree
  return CONFIG.maxRows
}

/** 封面在屏幕上的水平投影宽度（书脊 + 封面深度投影） */
export function footprintWidth() {
  return CONFIG.spineWidth + CONFIG.coverWidth * CONFIG.depthX
}

/** 书本顶部最高点（封面右上角高于书脊顶部） */
export function bookTopHeight() {
  return CONFIG.bookHeight + CONFIG.coverWidth * CONFIG.depthY - CONFIG.spineWidth * CONFIG.coverDrop
}

function clamp(v, min, max) {
  return Math.min(max, Math.max(min, v))
}

/**
 * 为全部书单条目计算位置与场景边界。
 * @param {Array<object>} books 书单条目（按阅读顺序）
 */
export function buildLayout(books) {
  const count = books.length
  if (!count) {
    return {
      rows: 0,
      items: [],
      maxRowWidth: 0,
      bounds: { minX: -1, maxX: 1, minY: -1, maxY: 1 },
    }
  }
  const rows = shelfRows(count)
  const base = Math.floor(count / rows)
  const remainder = count % rows
  const rowCounts = []
  for (let r = 0; r < rows; r++) {
    rowCounts.push(base + (r < remainder ? 1 : 0))
  }

  const footprint = footprintWidth()
  const topBase = ((rows - 1) * CONFIG.rowGap) * CONFIG.half
  const items = []
  const rowWidths = []
  let index = 0
  for (let r = 0; r < rows; r++) {
    const n = rowCounts[r]
    const pitch = clamp(
      (CONFIG.rowSpan - footprint) / Math.max(n - 1, 1),
      CONFIG.pitchMin,
      CONFIG.pitchMax
    )
    const rowWidth = footprint + (n - 1) * pitch
    rowWidths.push(rowWidth)
    const startX = -rowWidth * CONFIG.half
    const baseY = topBase - r * CONFIG.rowGap
    for (let c = 0; c < n; c++) {
      items.push({
        book: books[index],
        index,
        row: r,
        x: startX + c * pitch,
        baseY,
        pitch,
        rowWidth,
      })
      index++
    }
  }

  const maxRowWidth = Math.max(...rowWidths)
  const lastBase = topBase - (rows - 1) * CONFIG.rowGap
  return {
    rows,
    rowCounts,
    items,
    footprint,
    maxRowWidth,
    bounds: {
      minX: -maxRowWidth * CONFIG.half - CONFIG.extractionLeft,
      maxX: maxRowWidth * CONFIG.half + CONFIG.extractionRight,
      minY: lastBase - CONFIG.bottomPad,
      maxY: topBase + bookTopHeight() + CONFIG.extractionTop,
    },
  }
}
