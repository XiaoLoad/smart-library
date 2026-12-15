/**
 * 纸页共用素材：纸纤维纹理 + 带卷曲的纸面几何
 *
 * 抽成独立模块的原因：纸页场、墨晕纸、毛笔纸三处用的是同一种"纸"，
 * 纹理、卷曲、UV 必须一致，否则光照下一眼就能看出是三种不同的东西拼在一起。
 */

import { CanvasTexture, PlaneGeometry, RepeatWrapping, SRGBColorSpace } from 'three'

const SHEET = { width: 1.7, height: 2.35, segmentsX: 10, segmentsY: 14 }

/* 卷曲幅度（世界单位）：bend 是中部弓起，twist 是一角翘起 */
const CURL = { bend: 0.18, twist: 0.09 }

const FIBER = {
  size: 256,
  repeat: 2,
  anisotropy: 4,
  count: 1600,
  alpha: 0.05,
  shade: { min: 168, max: 246 },
  dot: 1,
  streakCount: 90,
  streakAlpha: 0.04,
  streakLength: { min: 6, max: 18 },
  streakWidth: 1,
}

/**
 * 程序生成纸纤维：白底 + 随机颗粒 + 短纤维。
 * 同时用作 map 与 bumpMap——颜色上只留极淡的脏感，凹凸才负责真正的纸感。
 */
export function createPaperTexture(random) {
  const { size } = FIBER
  const canvas = document.createElement('canvas')
  canvas.width = size
  canvas.height = size
  const ctx = canvas.getContext('2d')

  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, size, size)

  const shade = () => Math.round(FIBER.shade.min + random() * (FIBER.shade.max - FIBER.shade.min))

  for (let i = 0; i < FIBER.count; i++) {
    const tone = shade()
    ctx.fillStyle = `rgba(${tone}, ${tone}, ${tone}, ${FIBER.alpha})`
    ctx.fillRect(random() * size, random() * size, FIBER.dot, FIBER.dot)
  }

  for (let i = 0; i < FIBER.streakCount; i++) {
    const tone = shade()
    const angle = random() * Math.PI * 2
    const length = FIBER.streakLength.min + random() * (FIBER.streakLength.max - FIBER.streakLength.min)
    const x = random() * size
    const y = random() * size
    ctx.strokeStyle = `rgba(${tone}, ${tone}, ${tone}, ${FIBER.streakAlpha})`
    ctx.lineWidth = FIBER.streakWidth
    ctx.beginPath()
    ctx.moveTo(x, y)
    ctx.lineTo(x + Math.cos(angle) * length, y + Math.sin(angle) * length)
    ctx.stroke()
  }

  const texture = new CanvasTexture(canvas)
  texture.colorSpace = SRGBColorSpace
  texture.wrapS = RepeatWrapping
  texture.wrapT = RepeatWrapping
  texture.repeat.set(FIBER.repeat, FIBER.repeat)
  texture.anisotropy = FIBER.anisotropy
  return texture
}

/**
 * 带卷曲的纸面几何。
 * 位移之后必须重算法线，否则光照仍按平面着色，卷曲在明暗上完全看不出来。
 */
export function createSheetGeometry() {
  const { width, height, segmentsX, segmentsY } = SHEET
  const geometry = new PlaneGeometry(width, height, segmentsX, segmentsY)
  const position = geometry.attributes.position
  const halfWidth = width / 2
  const halfHeight = height / 2

  for (let i = 0; i < position.count; i++) {
    const x = position.getX(i)
    const y = position.getY(i)
    // 归一化到 0..1，避免不同尺寸的纸张卷曲比例不一致
    const u = (x + halfWidth) / width
    const v = (y + halfHeight) / height
    // 中部弓起 + 右上角翘起：两种形变叠加，轮廓才不会像同一个模子压出来的
    const bow = Math.sin(u * Math.PI) * CURL.bend
    const lift = u * u * v * v * CURL.twist
    position.setZ(i, bow + lift)
  }

  position.needsUpdate = true
  geometry.computeVertexNormals()
  return geometry
}
