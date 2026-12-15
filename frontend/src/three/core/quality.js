/**
 * 三维场景的能力探测与质量分级
 *
 * 为什么单独成文件：概览页、详情页后续会各自创建场景，
 * 判定口径必须一致，否则会出现"登录页已降级、概览页还在跑"的错配。
 */

/* 关闭三维时的统一返回值：调用方只需判断 tier === 'off' */
const OFF = { tier: 'off', dpr: 1, antialias: false }

const DPR_LIMIT = { high: 2, low: 1.5 }
const LOW_CORE_COUNT = 4

export function prefersReducedMotion() {
  return window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

/** 用临时画布探测 WebGL，探到后立刻释放上下文，避免白白占一个 GPU 上下文 */
export function supportsWebGL() {
  try {
    const canvas = document.createElement('canvas')
    const context = canvas.getContext('webgl2') || canvas.getContext('webgl')
    if (!context) return false
    context.getExtension('WEBGL_lose_context')?.loseContext()
    return true
  } catch (e) {
    // 部分浏览器在隐私模式下会直接抛错，按不支持处理
    return false
  }
}

/**
 * 探测质量档位
 * @param {number} minWidth 视口宽度下限。容器在此之前就被 CSS 隐藏时传进来，
 *                          可省掉一次无意义的 WebGL 上下文创建
 */
export function probeQuality(minWidth = 0) {
  if (minWidth && window.innerWidth < minWidth) return OFF
  if (prefersReducedMotion() || !supportsWebGL()) return OFF

  const cores = navigator.hardwareConcurrency || 0
  const low = cores > 0 && cores <= LOW_CORE_COUNT
  return {
    tier: low ? 'low' : 'high',
    dpr: Math.min(window.devicePixelRatio || 1, low ? DPR_LIMIT.low : DPR_LIMIT.high),
    antialias: !low,
  }
}
