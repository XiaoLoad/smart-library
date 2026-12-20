/**
 * 书单 3D 档案书架贴图（参考 Wenku8_Flutter 的档案式书脊与封面卡）。
 *
 * 每本书两张贴图：
 * - 书脊：奶白档案标签，顶部编号、竖排书名、底部圆点；
 * - 封面：奶白卡框 + NO.00X 编号 + 封面画心 + WK-00001 档案号，真实封面异步替换画心。
 * 无封面或加载失败时，画心用深靛蓝底 + 竖排书名生成占位封面。
 */
import { CanvasTexture, SRGBColorSpace } from 'three'

const CONFIG = {
  spineW: 120,
  spineH: 1000,
  coverW: 512,
  coverH: 720,
  pad: 34,
  borderInset: 14,
  borderWidth: 2,
  spineNumY: 78,
  spineNumSize: 46,
  spineTitleSize: 82,
  spineTitleSmall: 72,
  spineTitleLine: 96,
  spineTitleSmallLine: 84,
  spineTitleTop: 130,
  spineTitleBottom: 870,
  spineTitleMax: 6,
  spineDotY: 924,
  spineDotR: 8,
  headerY: 58,
  headerSize: 28,
  artX: 34,
  artY: 88,
  artW: 444,
  artH: 500,
  footerY: 670,
  footerSize: 22,
  artTitleSize: 62,
  artTitleSmall: 42,
  artTitleLine: 74,
  artTitleSmallLine: 52,
  artTitleMax: 7,
  artAuthorSize: 24,
  artAuthorY: 548,
  shadowW: 256,
  shadowH: 96,
  shadowInner: 4,
  shadowStopMid: 0.55,
  shadowCenterAlpha: 0.2,
  shadowMidAlpha: 0.07,
  noDigits: 3,
  codeDigits: 5,
  half: 0.5,
  ellipsis: '…',
  anisotropy: 8,
  coverPreloadTimeout: 1200,
  defaultPanel: '#f2efe8',
  defaultInk: '#2d3437',
  defaultMuted: '#8b847b',
  defaultLine: '#d7d0c4',
  defaultAccent: '#3a5a6b',
}

function colors(palette) {
  return {
    panel: palette?.bgSubtle || CONFIG.defaultPanel,
    panelLight: palette?.bgElevated || CONFIG.defaultPanel,
    ink: palette?.text || CONFIG.defaultInk,
    muted: palette?.textTertiary || CONFIG.defaultMuted,
    line: palette?.border || CONFIG.defaultLine,
    accent: palette?.ink || palette?.primary || CONFIG.defaultAccent,
    paper: palette?.paper || CONFIG.defaultPanel,
  }
}

function twoDigits(index) {
  return String(index + 1).padStart(2, '0')
}

function fitChars(text, max) {
  const chars = [...String(text || '书').trim()]
  if (chars.length <= max) return chars
  return [...chars.slice(0, max - 1), CONFIG.ellipsis]
}

function drawSpine(canvas, book, palette, index) {
  const { spineW, spineH } = CONFIG
  const ctx = canvas.getContext('2d')
  if (!ctx) return
  const c = colors(palette)
  const bg = ctx.createLinearGradient(0, 0, spineW, 0)
  bg.addColorStop(0, c.panel)
  bg.addColorStop(CONFIG.half, c.panelLight)
  bg.addColorStop(1, c.panel)
  ctx.fillStyle = bg
  ctx.fillRect(0, 0, spineW, spineH)

  // 细边框与边缘阴影，模拟档案标签的厚度
  ctx.strokeStyle = c.line
  ctx.lineWidth = CONFIG.borderWidth
  ctx.strokeRect(CONFIG.half, CONFIG.half, spineW - 1, spineH - 1)
  ctx.fillStyle = 'rgba(0,0,0,0.05)'
  ctx.fillRect(spineW - CONFIG.borderInset * CONFIG.half, 0, CONFIG.borderInset * CONFIG.half, spineH)

  ctx.fillStyle = c.ink
  ctx.font = `700 ${CONFIG.spineNumSize}px ui-monospace, Consolas, monospace`
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.fillText(twoDigits(index), spineW * CONFIG.half, CONFIG.spineNumY)

  // 书脊在屏幕上很窄，字号必须占满书脊宽度并用粗黑体，否则缩小后笔画糊成一团；
  // 标题最多 6 个字，超出用省略号，保证每个字都有足够高度。
  const title = fitChars(book?.title, CONFIG.spineTitleMax)
  const small = title.length >= CONFIG.spineTitleMax
  const size = small ? CONFIG.spineTitleSmall : CONFIG.spineTitleSize
  const line = small ? CONFIG.spineTitleSmallLine : CONFIG.spineTitleLine
  ctx.font = `700 ${size}px "Microsoft YaHei", "PingFang SC", "Noto Sans SC", sans-serif`
  ctx.fillStyle = c.ink
  const total = (title.length - 1) * line + size
  const areaCenter = (CONFIG.spineTitleTop + CONFIG.spineTitleBottom) * CONFIG.half
  let y = areaCenter - total * CONFIG.half + size * CONFIG.half
  for (const ch of title) {
    ctx.fillText(ch, spineW * CONFIG.half, y)
    y += line
  }

  ctx.beginPath()
  ctx.arc(spineW * CONFIG.half, CONFIG.spineDotY, CONFIG.spineDotR, 0, Math.PI * 2)
  ctx.strokeStyle = c.muted
  ctx.lineWidth = CONFIG.borderWidth
  ctx.stroke()
}

function drawFallbackArt(ctx, book, palette) {
  const c = colors(palette)
  const { artX, artY, artW, artH } = CONFIG
  const g = ctx.createLinearGradient(artX, artY, artX + artW, artY + artH)
  g.addColorStop(0, c.accent)
  g.addColorStop(1, c.ink)
  ctx.fillStyle = g
  ctx.fillRect(artX, artY, artW, artH)

  // 装饰细线
  ctx.strokeStyle = 'rgba(250,248,245,0.35)'
  ctx.lineWidth = CONFIG.borderWidth
  ctx.strokeRect(artX + CONFIG.pad * CONFIG.half, artY + CONFIG.pad * CONFIG.half, artW - CONFIG.pad, artH - CONFIG.pad)

  const title = fitChars(book?.title, CONFIG.artTitleMax)
  const small = title.length > CONFIG.artTitleMax - 2
  const size = small ? CONFIG.artTitleSmall : CONFIG.artTitleSize
  const line = small ? CONFIG.artTitleSmallLine : CONFIG.artTitleLine
  ctx.font = `700 ${size}px "Songti SC", "SimSun", "Noto Serif CJK SC", serif`
  ctx.fillStyle = c.paper
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  const total = title.length * line
  let y = artY + artH * CONFIG.half - total * CONFIG.half + line * CONFIG.half
  for (const ch of title) {
    ctx.fillText(ch, artX + artW * CONFIG.half, y)
    y += line
  }

  ctx.font = `${CONFIG.artAuthorSize}px "Microsoft YaHei", sans-serif`
  ctx.fillStyle = 'rgba(250,248,245,0.8)'
  ctx.fillText(String(book?.author || '佚名'), artX + artW * CONFIG.half, artY + CONFIG.artAuthorY)
}

function drawCover(canvas, book, palette, index, image) {
  const { coverW, coverH, artX, artY, artW, artH } = CONFIG
  const ctx = canvas.getContext('2d')
  if (!ctx) return
  const c = colors(palette)
  ctx.fillStyle = c.panelLight
  ctx.fillRect(0, 0, coverW, coverH)

  ctx.strokeStyle = c.line
  ctx.lineWidth = CONFIG.borderWidth
  ctx.strokeRect(CONFIG.half, CONFIG.half, coverW - 1, coverH - 1)

  ctx.fillStyle = c.ink
  ctx.font = `600 ${CONFIG.headerSize}px ui-monospace, Consolas, monospace`
  ctx.textAlign = 'left'
  ctx.textBaseline = 'middle'
  ctx.fillText(`NO.${String(index + 1).padStart(CONFIG.noDigits, '0')}`, CONFIG.pad, CONFIG.headerY)

  ctx.beginPath()
  ctx.arc(coverW - CONFIG.pad, CONFIG.headerY, CONFIG.spineDotR * CONFIG.half, 0, Math.PI * 2)
  ctx.fillStyle = c.muted
  ctx.fill()

  // 画心：有真实封面时按比例裁切铺满，否则用竖排书名占位封面
  if (image && image.naturalWidth && image.naturalHeight) {
    const targetRatio = artW / artH
    const sourceRatio = image.naturalWidth / image.naturalHeight
    let sx = 0
    let sy = 0
    let sw = image.naturalWidth
    let sh = image.naturalHeight
    if (sourceRatio > targetRatio) {
      sw = image.naturalHeight * targetRatio
      sx = (image.naturalWidth - sw) * CONFIG.half
    } else {
      sh = image.naturalWidth / targetRatio
      sy = (image.naturalHeight - sh) * CONFIG.half
    }
    ctx.drawImage(image, sx, sy, sw, sh, artX, artY, artW, artH)
  } else {
    drawFallbackArt(ctx, book, palette)
  }

  ctx.strokeStyle = c.line
  ctx.lineWidth = CONFIG.borderWidth
  ctx.strokeRect(artX, artY, artW, artH)

  ctx.fillStyle = c.muted
  ctx.font = `500 ${CONFIG.footerSize}px ui-monospace, Consolas, monospace`
  ctx.textAlign = 'left'
  ctx.textBaseline = 'middle'
  ctx.fillText(`WK-${String(index + 1).padStart(CONFIG.codeDigits, '0')}`, CONFIG.pad, CONFIG.footerY)
}

/** 生成书脊贴图 */
export function createSpineTexture(book, palette, index) {
  const canvas = document.createElement('canvas')
  canvas.width = CONFIG.spineW
  canvas.height = CONFIG.spineH
  drawSpine(canvas, book, palette, index)
  const texture = new CanvasTexture(canvas)
  texture.colorSpace = SRGBColorSpace
  texture.anisotropy = CONFIG.anisotropy
  texture.needsUpdate = true
  return texture
}

/** 判断封面地址是否同源：同源图片无需 CORS 模式，可直接复用列表页已缓存的图片 */
function isSameOrigin(url) {
  if (url.startsWith('data:') || url.startsWith('blob:')) return true
  try {
    return new URL(url, window.location.href).origin === window.location.origin
  } catch (e) {
    return false
  }
}

/**
 * 预加载全部封面图，返回与 books 等长的图片数组（未就绪的项为 null）。
 * 首帧渲染前拿到真实封面，避免先画占位封面再异步替换造成的封面闪烁；
 * 有图片卡住时按超时放行，未就绪的书退回占位封面与异步补绘。
 */
export function preloadCoverImages(books) {
  const list = Array.isArray(books) ? books : []
  const images = list.map(() => null)
  const tasks = list.map((book, index) => new Promise((resolve) => {
    const url = book?.coverUrl
    if (!url) {
      resolve()
      return
    }
    const img = new Image()
    if (!isSameOrigin(url)) img.crossOrigin = 'anonymous'
    const finish = (ok) => {
      if (ok && img.naturalWidth) images[index] = img
      resolve()
    }
    img.onload = () => {
      if (typeof img.decode === 'function') {
        img.decode().then(() => finish(true)).catch(() => finish(true))
      } else {
        finish(true)
      }
    }
    img.onerror = () => finish(false)
    img.src = url
  }))
  let timer = 0
  const timeout = new Promise((resolve) => {
    timer = window.setTimeout(resolve, CONFIG.coverPreloadTimeout)
  })
  return Promise.race([Promise.all(tasks), timeout]).then(() => {
    window.clearTimeout(timer)
    return images
  })
}

/** 生成封面卡贴图：优先用预加载好的封面，否则先画占位再异步补绘 */
export function createCoverTexture(book, palette, index, isAlive, preloaded, onLoaded) {
  const canvas = document.createElement('canvas')
  canvas.width = CONFIG.coverW
  canvas.height = CONFIG.coverH
  drawCover(canvas, book, palette, index, preloaded || null)
  const texture = new CanvasTexture(canvas)
  texture.colorSpace = SRGBColorSpace
  texture.anisotropy = CONFIG.anisotropy
  texture.needsUpdate = true

  // 预加载已拿到真实封面时不再异步重绘，避免首帧后画心跳变
  if (preloaded) return texture
  const url = book?.coverUrl
  if (url) {
    const img = new Image()
    if (!isSameOrigin(url)) img.crossOrigin = 'anonymous'
    img.onload = () => {
      if (isAlive && !isAlive()) return
      onLoaded?.(img)
      drawCover(canvas, book, palette, index, img)
      texture.needsUpdate = true
    }
    img.onerror = () => {
      // 封面加载失败：保留竖排书名占位画心
    }
    img.src = url
  }
  return texture
}

/** 层板/地面上的柔和接触阴影：按画布比例压扁径向渐变，避免上下边缘被裁出硬边 */
export function createShadowTexture() {
  const { shadowW, shadowH } = CONFIG
  const canvas = document.createElement('canvas')
  canvas.width = shadowW
  canvas.height = shadowH
  const ctx = canvas.getContext('2d')
  if (ctx) {
    ctx.save()
    ctx.translate(shadowW * CONFIG.half, shadowH * CONFIG.half)
    ctx.scale(1, shadowH / shadowW)
    const g = ctx.createRadialGradient(
      0, 0, CONFIG.shadowInner,
      0, 0, shadowW * CONFIG.half
    )
    g.addColorStop(0, `rgba(0,0,0,${CONFIG.shadowCenterAlpha})`)
    g.addColorStop(CONFIG.shadowStopMid, `rgba(0,0,0,${CONFIG.shadowMidAlpha})`)
    g.addColorStop(1, 'rgba(0,0,0,0)')
    ctx.fillStyle = g
    ctx.fillRect(-shadowW * CONFIG.half, -shadowW * CONFIG.half, shadowW, shadowW)
    ctx.restore()
  }
  const texture = new CanvasTexture(canvas)
  texture.colorSpace = SRGBColorSpace
  texture.needsUpdate = true
  return texture
}
