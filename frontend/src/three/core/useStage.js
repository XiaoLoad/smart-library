/**
 * 三维场景的 Vue 挂载逻辑
 *
 * 关键点：three 与场景模块都用动态 import 引入。
 * 探测不通过（无 WebGL、减少动效、视口过窄）时一行 three 代码都不会下载，
 * 移动端与低端设备拿到的是纯静态页面，首屏体积不受影响。
 */

import { onBeforeUnmount, onMounted, ref } from 'vue'
import { probeQuality } from './quality'
import { readScenePalette } from './palette'

export function useThreeStage({ hostRef, load, minWidth }) {
  const ready = ref(false)
  let stage = null
  let disposed = false

  onMounted(async () => {
    const quality = probeQuality(minWidth)
    if (quality.tier === 'off' || !hostRef.value) return

    let content = null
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
      })
      stage = stageModule.createStage({
        host: hostRef.value,
        content,
        quality,
        onReady: () => {
          ready.value = true
        },
      })
      stage.start()
    } catch (e) {
      // 三维层是氛围增强：模块加载失败或上下文创建失败时保持静态降级，不影响登录
      content?.dispose?.()
      stage = null
    }
  })

  onBeforeUnmount(() => {
    disposed = true
    stage?.destroy()
    stage = null
  })

  return { ready }
}
