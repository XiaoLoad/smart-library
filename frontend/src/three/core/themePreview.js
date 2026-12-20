/**
 * 三维场景主题预览注册表
 *
 * 液体换肤的揭示层是静态 DOM 快照。为了让三维场景也随液体实时变色，
 * 抓快照前先让活动场景按目标主题渲染一帧并复制进快照，随后恢复当前主题，
 * 这样液体未扫过的区域仍是旧主题，扫过的区域与页面一起变成新主题。
 *
 * 这里只维护场景回调集合，不依赖 three，可被换肤工具与三维挂载逻辑共用。
 */

const scenes = new Set()

/** 注册活动场景，返回注销函数 */
export function registerThemeScene(scene) {
  scenes.add(scene)
  return () => scenes.delete(scene)
}

/** 让全部活动场景按目标主题渲染一帧 */
export function previewSceneTheme(theme) {
  for (const scene of scenes) scene.previewTheme?.(theme)
}

/** 让全部活动场景恢复为当前主题 */
export function restoreSceneTheme() {
  for (const scene of scenes) scene.restoreTheme?.()
}
