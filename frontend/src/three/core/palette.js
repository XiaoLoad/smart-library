/**
 * 从 design-tokens.css 读取三维场景用色
 *
 * 为什么不直接复用 --color-text-inverse：登录页左栏在任何主题下都是深墨底，
 * 而该令牌在暗色主题下会翻转成深色，纸页会直接融进背景。
 * 因此三维场景的纸色、墨色单独成套，见 design-tokens.css 的 --scene-*。
 *
 * 书脊用色直接取系统的强调色与功能色：靛蓝、抹茶绿、陶土黄、旧朱红、石色，
 * 它们本来就是同一套设计语言，不需要再另造一组颜色。
 */

const TOKENS = {
  paper: '--scene-paper',
  paperDim: '--scene-paper-dim',
  ink: '--scene-ink',
  primary: '--color-primary',
  secondary: '--color-secondary',
  clay: '--color-warning',
  rust: '--color-danger',
  stone: '--color-text-tertiary',
  bg: '--color-bg',
  bgElevated: '--color-bg-elevated',
  bgSubtle: '--color-bg-subtle',
  bgMuted: '--color-bg-muted',
  text: '--color-text',
  textSecondary: '--color-text-secondary',
  textTertiary: '--color-text-tertiary',
  border: '--color-border',
  divider: '--color-divider',
}

function readTokens() {
  const styles = getComputedStyle(document.documentElement)
  const palette = {}
  for (const key in TOKENS) {
    palette[key] = styles.getPropertyValue(TOKENS[key]).trim()
  }
  return palette
}

/**
 * 读取三维场景用色。
 * @param {string} [theme] 指定主题（如液体换肤时预读目标主题）；不传则按当前主题读取
 */
export function readScenePalette(theme) {
  if (!theme) return readTokens()
  const html = document.documentElement
  const prev = html.getAttribute('data-theme')
  if (prev === theme) return readTokens()
  html.setAttribute('data-theme', theme)
  const palette = readTokens()
  if (prev === null) html.removeAttribute('data-theme')
  else html.setAttribute('data-theme', prev)
  return palette
}
