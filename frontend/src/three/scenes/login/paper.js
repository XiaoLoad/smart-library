/**
 * 纸页场：三层叠加里最底、数量最多的那层
 *
 * 写实靠三件事，缺一件就会退回"贴纸"观感：
 *   1. 受光材质——纸面的明暗来自法线朝向，光照由 login/index.js 统一提供
 *   2. 顶点卷曲——真纸不会平整，弓形 + 角部翘起让轮廓在透视下不再是矩形
 *   3. 深度排序绘制——远的先画、近的后画，叠出真实的前后层次
 */

import { Color, DoubleSide, InstancedMesh, MathUtils, MeshStandardMaterial, Object3D } from 'three'
import { createPaperTexture, createSheetGeometry } from './textures'

const CONFIG = {
  /* 低端机减到一半：密度靠视错觉补，不必堆实例 */
  count: { high: 30, low: 13 },
  /* 归一化坐标的铺开倍率，略大于 1 让纸页溢出画面，避免露出整齐的边缘 */
  spread: { x: 1.15, y: 1.05 },
  xy: 1.1,
  /* 深度范围：depth=0 最远，depth=1 最近 */
  depth: { near: 1.6, far: -24 },
  entry: { fade: 0.45, staggerSpan: 0.55, depth: 20 },
  drift: { amplitude: 0.55, tilt: 0.05, speedScale: 0.8 },
  /* opacity 压在 1 以下：完全不透明的纸会挡住左栏的渐变光晕 */
  material: { opacity: 0.86, roughness: 0.92, metalness: 0, bumpScale: 0.6 },
  /* 绕 Y 轴倾角放得比 X/Z 大，让一部分纸页接近侧立，透视变化更真实 */
  tilt: { x: 0.5, y: 1.1, z: 0.55 },
  scale: { min: 0.5, max: 1.6 },
  speed: { min: 0.16, max: 0.42 },
  /* 明度系数不取满 1，避免最近那几片的受光面直接顶成纯白 */
  tone: { min: 0.45, max: 0.9 },
  tint: { inkRatio: 0.16, inkMix: 0.42 },
}

const BASE_COLOR = 0xffffff

function createSheet(random) {
  const tilt = CONFIG.tilt
  const scale = CONFIG.scale
  const speed = CONFIG.speed
  return {
    nx: (random() * 2 - 1) * CONFIG.xy,
    ny: (random() * 2 - 1) * CONFIG.xy,
    depth: random(),
    rx: (random() * 2 - 1) * tilt.x,
    ry: (random() * 2 - 1) * tilt.y,
    rz: (random() * 2 - 1) * tilt.z,
    scale: scale.min + random() * (scale.max - scale.min),
    speed: speed.min + random() * (speed.max - speed.min),
    phase: random() * Math.PI * 2,
    delay: random() * CONFIG.entry.staggerSpan,
    tone: CONFIG.tone.min + random() * (CONFIG.tone.max - CONFIG.tone.min),
    ink: random() < CONFIG.tint.inkRatio,
  }
}

export function createPaperField({ palette, quality, random }) {
  const count = CONFIG.count[quality.tier] ?? CONFIG.count.high

  const texture = createPaperTexture(random)
  const geometry = createSheetGeometry()
  const material = new MeshStandardMaterial({
    color: BASE_COLOR,
    map: texture,
    bumpMap: texture,
    bumpScale: CONFIG.material.bumpScale,
    roughness: CONFIG.material.roughness,
    metalness: CONFIG.material.metalness,
    transparent: true,
    opacity: CONFIG.material.opacity,
    // 纸页按深度排序逐层叠画，写深度会让后画的近处碎片被前面的深度挡住
    depthWrite: false,
    side: DoubleSide,
  })

  const mesh = new InstancedMesh(geometry, material, count)
  // 纸页铺满视口，包围盒剔除只会带来无谓计算
  mesh.frustumCulled = false

  const paper = new Color(palette.paper)
  const paperDim = new Color(palette.paperDim)
  const ink = new Color(palette.ink)

  /* 纸色：越远越深（空气透视），少数叠一点靛蓝 */
  const sheetColor = (sheet) => {
    const base = sheet.ink
      ? ink.clone().lerp(paper, CONFIG.tint.inkMix)
      : paperDim.clone().lerp(paper, sheet.depth)
    return base.multiplyScalar(sheet.tone)
  }

  /* 按深度从远到近排列：实例的绘制顺序就是槽位顺序。
     深度是固定的，排一次即可，每帧只更新位置，不必重复排序 */
  const sheets = Array.from({ length: count }, () => createSheet(random)).sort(
    (a, b) => a.depth - b.depth,
  )
  for (let i = 0; i < sheets.length; i++) mesh.setColorAt(i, sheetColor(sheets[i]))
  mesh.instanceColor.needsUpdate = true

  const dummy = new Object3D()

  const update = ({ elapsed, entrance, view }) => {
    for (let i = 0; i < sheets.length; i++) {
      const sheet = sheets[i]
      const worldZ = CONFIG.depth.far + sheet.depth * (CONFIG.depth.near - CONFIG.depth.far)
      // 按各自深度换算视口尺度：越远的纸页铺得越宽，整片背景才不会中间密、四角空
      const distance = view.cameraZ - worldZ
      const halfHeight = view.halfTan * distance
      const halfWidth = halfHeight * view.aspect

      const enter = MathUtils.smoothstep(
        entrance,
        sheet.delay,
        sheet.delay + CONFIG.entry.fade,
      )
      const sway = Math.sin(elapsed * sheet.speed + sheet.phase)

      dummy.position.set(
        sheet.nx * halfWidth * CONFIG.spread.x + sway * CONFIG.drift.amplitude,
        sheet.ny * halfHeight * CONFIG.spread.y +
          Math.cos(elapsed * sheet.speed * CONFIG.drift.speedScale + sheet.phase) *
            CONFIG.drift.amplitude,
        worldZ + (1 - enter) * CONFIG.entry.depth,
      )
      dummy.rotation.set(
        sheet.rx + sway * CONFIG.drift.tilt,
        sheet.ry + sway * CONFIG.drift.tilt,
        sheet.rz + sway * CONFIG.drift.tilt,
      )
      dummy.scale.setScalar(sheet.scale * enter)
      dummy.updateMatrix()
      mesh.setMatrixAt(i, dummy.matrix)
    }
    mesh.instanceMatrix.needsUpdate = true
  }

  const dispose = () => {
    mesh.dispose()
    geometry.dispose()
    material.dispose()
    texture.dispose()
  }

  return { object3d: mesh, update, dispose }
}
