/**
 * 三维渲染舞台
 *
 * 职责边界：renderer、渲染循环、尺寸变化、页面隐藏时暂停、卸载时释放。
 * 场景文件（scenes/*.js）只管自己的几何与动画，不碰 renderer 生命周期，
 * 这样每个场景都自动获得同一套"切后台暂停、销毁即释放"的治理。
 */

import { ACESFilmicToneMapping, Clock, WebGLRenderer } from 'three'

/* 标签页切回来时 getDelta() 会给出几秒的突刺值，截断避免纸页瞬移一大段 */
const MAX_DELTA = 0.1
const TONE_EXPOSURE = 1

export function createStage({ host, content, quality, onReady }) {
  const renderer = new WebGLRenderer({
    antialias: quality.antialias,
    alpha: true,
    powerPreference: 'low-power',
    // 书单书架需要保留绘制缓冲：液体换肤会把页面 DOM 克隆成静态快照，
    // 缓冲可读时 2D 快照才能复制 WebGL 画面，换肤过程中书架不会消失
    preserveDrawingBuffer: content.preserveDrawingBuffer === true,
  })
  renderer.setPixelRatio(quality.dpr)
  // 背景透明，透出容器自身的 CSS 渐变，三维层只负责纸页
  renderer.setClearAlpha(0)
  // ACES 让受光面在接近过曝时平滑压回，而不是直接顶成死白——
  // 纸页斜对着光时最容易出现这种硬切边，这是"写实"和"贴纸"的分界之一
  renderer.toneMapping = ACESFilmicToneMapping
  renderer.toneMappingExposure = TONE_EXPOSURE
  host.appendChild(renderer.domElement)

  const clock = new Clock()
  const size = { width: 0, height: 0 }

  let raf = 0
  let running = false
  let disposed = false
  let ready = false
  /* 自己累加时间而不是用 clock.elapsedTime：切后台再回来时 elapsedTime 会被
     暂停时长顶一下，纸页的相位会瞬移；累加 dt（已被 MAX_DELTA 截断）则平滑续上 */
  let elapsed = 0

  const resize = () => {
    if (disposed) return
    const rect = host.getBoundingClientRect()
    const width = Math.max(1, Math.round(rect.width))
    const height = Math.max(1, Math.round(rect.height))
    if (width === size.width && height === size.height) return
    size.width = width
    size.height = height
    // 第三个参数传 false：画布尺寸交给 CSS 撑满容器，避免行内样式与布局打架
    renderer.setSize(width, height, false)
    content.resize({ width, height })
  }

  const frame = () => {
    raf = 0
    if (!running || disposed) return
    const dt = Math.min(clock.getDelta(), MAX_DELTA)
    elapsed += dt
    content.update({ dt, elapsed })
    renderer.render(content.scene, content.camera)
    if (!ready) {
      ready = true
      onReady?.()
    }
    raf = requestAnimationFrame(frame)
  }

  const start = () => {
    if (disposed || running) return
    running = true
    clock.getDelta() // 丢弃暂停期间累积的时间
    resize()
    raf = requestAnimationFrame(frame)
  }

  const stop = () => {
    running = false
    if (raf) cancelAnimationFrame(raf)
    raf = 0
  }

  const onVisibilityChange = () => {
    if (document.hidden) stop()
    else start()
  }

  // 侧栏折叠、窗口拉伸都会改容器尺寸；不用 window.resize 是为了跟随容器本身
  const observer = new ResizeObserver(resize)
  observer.observe(host)
  document.addEventListener('visibilitychange', onVisibilityChange)

  /* 立即按当前场景状态渲染一帧：换肤抓快照前用它把目标主题画面同步写入绘制缓冲 */
  const renderNow = () => {
    if (disposed) return
    renderer.render(content.scene, content.camera)
  }

  const destroy = () => {
    if (disposed) return
    disposed = true
    stop()
    observer.disconnect()
    document.removeEventListener('visibilitychange', onVisibilityChange)
    content.dispose()
    renderer.dispose()
    // 主动丢弃上下文：浏览器同时可用的 WebGL 上下文数量有限，
    // 登录页退出后不释放会影响概览页创建新场景
    renderer.forceContextLoss()
    renderer.domElement.remove()
  }

  return { start, stop, destroy, renderNow }
}
