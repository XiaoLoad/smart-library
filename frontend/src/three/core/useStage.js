/**
 * 三维场景的 Vue 挂载逻辑
 *
 * 关键点：three 与场景模块都用动态 import 引入。
 * 探测不通过（无 WebGL、减少动效、视口过窄）时一行 three 代码都不会下载，
 * 移动端与低端设备拿到的是纯静态页面，首屏体积不受影响。
 *
 * 缓存页支持：概览页是 keep-alive 页面，切走后组件仍在内存里。
 * 只监听 visibilitychange 不够——浏览器标签还亮着，场景会在后台继续渲染。
 * 因此接上 onActivated / onDeactivated 停启；非缓存组件不会触发这两个钩子，无副作用。
 */

import { onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { useAppStore } from '@/stores/app'
import { prefersReducedMotion, probeQuality } from './quality'
import { readScenePalette } from './palette'
import { registerThemeScene } from './themePreview'

/**
 * 预取三维场景与渲染舞台的代码分包。
 * 列表页在空闲时调用，进入详情页后动态 import 直接命中模块缓存，
 * 场景创建与首帧渲染不必再等 three 分包下载。
 */
export function prefetchThreeStage({ load, minWidth }) {
  if (minWidth && window.innerWidth < minWidth) return
  if (prefersReducedMotion()) return
  load().catch(() => {
    // 预取失败不阻断页面，真正挂载时还会再次加载
  })
  import('./stage').catch(() => {
    // 同上
  })
}

export function useThreeStage({ hostRef, load, minWidth, params }) {
  const ready = ref(false)
  /* 探测不通过或场景创建失败时置 true，调用方据此立即展示静态降级内容 */
  const disabled = ref(false)
  let stage = null
  let content = null
  let unregisterTheme = null
  let disposed = false
  /* 是否处于活动状态：keep-alive 页面被切走时置 false，场景创建后不要自动开跑 */
  let active = true

  // 主题切换后通知场景按新色板重绘，避免三维层一直停留在创建时的主题
  const appStore = useAppStore()
  watch(
    () => appStore.theme,
    () => {
      if (!content || disposed) return
      content.setPalette?.(readScenePalette())
    }
  )

  onMounted(async () => {
    const quality = probeQuality(minWidth)
    if (quality.tier === 'off' || !hostRef.value) {
      disabled.value = true
      return
    }

    try {
      // stage.js 依赖 three，必须一起走动态 import，否则 three 会被静态拉进页面级分包，
      // 降级设备也就省不掉这份体积了
      const [module, stageModule] = await Promise.all([load(), import('./stage')])
      // 等待模块期间组件可能已卸载（用户快速切走），此时不再建场景
      if (disposed || !hostRef.value) return
      content = module.createScene({
        quality,
        palette: readScenePalette(),
        host: hostRef.value,
        params: params ?? {},
      })
      stage = stageModule.createStage({
        host: hostRef.value,
        content,
        quality,
        onReady: () => {
          ready.value = true
        },
      })
      // 支持实时换色的场景登记到换肤预览表：液体扫过时三维层跟着目标主题同步变色
      if (typeof content.setPalette === 'function') {
        unregisterTheme = registerThemeScene({
          previewTheme: (theme) => {
            content?.setPalette?.(readScenePalette(theme))
            stage?.renderNow?.()
          },
          restoreTheme: () => {
            content?.setPalette?.(readScenePalette())
            stage?.renderNow?.()
          },
        })
      }
      if (active) stage.start()
    } catch (e) {
      // 三维层是氛围增强：模块加载失败或上下文创建失败时保持静态降级，不影响页面
      content?.dispose?.()
      content = null
      stage = null
      disabled.value = true
    }
  })

  onActivated(() => {
    active = true
    stage?.start()
  })

  onDeactivated(() => {
    active = false
    stage?.stop()
  })

  onBeforeUnmount(() => {
    disposed = true
    unregisterTheme?.()
    unregisterTheme = null
    stage?.destroy()
    stage = null
    content = null
  })

  return { ready, disabled }
}
