/**
 * 从 design-tokens.css 读取三维场景用色
 *
 * 为什么不直接复用 --color-text-inverse：登录页左栏在任何主题下都是深墨底，
 * 而该令牌在暗色主题下会翻转成深色，纸页会直接融进背景。
 * 因此三维场景的纸色、墨色单独成套，见 design-tokens.css 的 --scene-*。
 */

const TOKENS = {
  paper: '--scene-paper',
  paperDim: '--scene-paper-dim',
  ink: '--scene-ink',
}

export function readScenePalette() {
  const styles = getComputedStyle(document.documentElement)
  const palette = {}
  for (const key in TOKENS) {
    palette[key] = styles.getPropertyValue(TOKENS[key]).trim()
  }
  return palette
}
