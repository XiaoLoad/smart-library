/**
 * 概览页书脊墙
 *
 * 位置在 hero-card 的右半区，由外层 CSS 用 mask 把左缘融进卡片，
 * 所以这里不需要做颜色淡出，书脊可以按真实颜色渲染。
 *
 * 数据映射遵循"看得懂才对得上"：
 *   - 馆藏种数 titles 决定每行书脊数量（越多越密）
 *   - 可借率 available/copies 决定空位比例——被借走的书不在架上
 * 其余都是装饰：高度、颜色、层数。
 *
 * 入场只播一次：书脊从左到右依次"立"起来。
 * 之后只做极轻微的呼吸与指针视差，卡片里的数字才是主角。
 */

import {
  BoxGeometry,
  Color,
  DirectionalLight,
  Group,
  HemisphereLight,
  InstancedMesh,
  MathUtils,
  Mesh,
  MeshStandardMaterial,
  Object3D,
  PerspectiveCamera,
  Scene,
} from 'three'
import { createRandom } from '../../core/random'

const CONFIG = {
  camera: { fov: 38, near: 0.5, far: 40, z: 8.2, y: 0.35, lookY: 0.3 },
  shelf: {
    width: 4.4,
    /* 书架只占上半部，下半部留白给计量条与脚注，避免压字 */
    bottom: -0.15,
    /* 书脊在各自格位里居中 */
    slotCenter: 0.5,
    rows: { high: 4, low: 3 },
    rowGap: 0.56,
    /* 整体转一点角度，右侧朝镜头、左侧后退，透视下才有纵深 */
    rotateY: -0.22,
    rotateX: 0.04,
  },
  book: {
    widthRatio: 0.76,
    depth: 0.34,
    height: { min: 0.26, max: 0.42 },
    depthJitter: 0.05,
    /* 明度只在很窄的区间里浮动，避免出现一两本特别深的书抢视线 */
    tone: { min: 0.86, max: 1.04 },
    /* 空位比例上限：在借比例再高，书架也不该空掉大半 */
    vacancyCap: 0.4,
    colorCount: 5,
  },
  density: { titlesPerBook: 24, minPerRow: 7, maxPerRow: 15 },
  board: { height: 0.018, depth: 0.4, opacity: 0.18 },
  entrance: { duration: 0.5, stagger: 0.6, rowStep: 0.12 },
  idle: { amplitude: 0.005, speed: 0.45, tiltY: 0.05, tiltX: 0.03, lerp: 0.06 },
  light: {
    key: { x: -4, y: 6, z: 7, intensity: 1.3 },
    fill: { x: 5, y: -3, z: 4, intensity: 0.35 },
    hemisphere: 0.55,
  },
  material: {
    roughness: 0.9,
    /* 书脊是背景：压低不透明度并向纸色去饱和，文字才始终是主角 */
    opacity: 0.5,
    desaturate: 0.5,
  },
  minScale: 0.001,
  seed: 40917,
  fallback: { titles: 480, copies: 1200, available: 900 },
}

const WHITE = 0xffffff

export function createScene({ quality, palette, host, params }) {
  const scene = new Scene()
  const camera = new PerspectiveCamera(
    CONFIG.camera.fov,
    1,
    CONFIG.camera.near,
    CONFIG.camera.far,
  )
  camera.position.set(0, CONFIG.camera.y, CONFIG.camera.z)
  camera.lookAt(0, CONFIG.camera.lookY, 0)

  const paper = new Color(palette.paper)
  const keyLight = new DirectionalLight(WHITE, CONFIG.light.key.intensity)
  keyLight.position.set(CONFIG.light.key.x, CONFIG.light.key.y, CONFIG.light.key.z)
  const fillLight = new DirectionalLight(WHITE, CONFIG.light.fill.intensity)
  fillLight.position.set(CONFIG.light.fill.x, CONFIG.light.fill.y, CONFIG.light.fill.z)
  const hemisphere = new HemisphereLight(paper, new Color(palette.ink), CONFIG.light.hemisphere)
  scene.add(keyLight, fillLight, hemisphere)

  const random = createRandom(CONFIG.seed)
  const rows = quality.tier === 'low' ? CONFIG.shelf.rows.low : CONFIG.shelf.rows.high

  const data = {
    titles: Number(params?.titles) || CONFIG.fallback.titles,
    copies: Number(params?.copies) || CONFIG.fallback.copies,
    available: Number(params?.available) || CONFIG.fallback.available,
  }

  const perRow = MathUtils.clamp(
    Math.round(data.titles / CONFIG.density.titlesPerBook / rows),
    CONFIG.density.minPerRow,
    CONFIG.density.maxPerRow,
  )
  const vacancy = MathUtils.clamp(
    1 - data.available / data.copies,
    0,
    CONFIG.book.vacancyCap,
  )

  const books = []
  const step = CONFIG.shelf.width / perRow
  const halfWidth = CONFIG.shelf.width / 2
  const baseY = CONFIG.shelf.bottom

  for (let row = 0; row < rows; row++) {
    const shelfY = baseY + row * CONFIG.shelf.rowGap
    for (let col = 0; col < perRow; col++) {
      // 被借走的书不在架上：空位比例直接来自可借率
      if (random() < vacancy) continue
      const height =
        CONFIG.book.height.min +
        random() * (CONFIG.book.height.max - CONFIG.book.height.min)
      books.push({
        x: -halfWidth + step * (col + CONFIG.shelf.slotCenter),
        baseY: shelfY,
        z: (random() * 2 - 1) * CONFIG.book.depthJitter,
        width: step * CONFIG.book.widthRatio,
        height,
        tone: CONFIG.book.tone.min + random() * (CONFIG.book.tone.max - CONFIG.book.tone.min),
        colorIndex: Math.floor(random() * CONFIG.book.colorCount),
        delay: (col / perRow) * CONFIG.entrance.stagger + row * CONFIG.entrance.rowStep,
        phase: random() * Math.PI * 2,
      })
    }
  }

  const group = new Group()
  group.rotation.y = CONFIG.shelf.rotateY
  group.rotation.x = CONFIG.shelf.rotateX
  scene.add(group)

  /* 去饱和：把强调色向纸色混合，变成雾里的书脊。
     直接用高饱和的靛蓝/陶土会在白卡上形成强色块，压过旁边的数字。 */
  const bookColors = [
    palette.primary,
    palette.secondary,
    palette.stone,
    palette.paperDim,
    palette.clay,
  ].map((hex) => new Color(hex).lerp(paper, CONFIG.material.desaturate))

  const geometry = new BoxGeometry(1, 1, 1)
  const material = new MeshStandardMaterial({
    color: WHITE,
    roughness: CONFIG.material.roughness,
    metalness: 0,
    transparent: true,
    opacity: CONFIG.material.opacity,
    // 书脊彼此不重叠，关掉深度写入让半透明叠在卡片背景上更干净
    depthWrite: false,
  })

  const mesh = new InstancedMesh(geometry, material, books.length)
  mesh.frustumCulled = false
  for (let i = 0; i < books.length; i++) {
    const book = books[i]
    mesh.setColorAt(i, bookColors[book.colorIndex].clone().multiplyScalar(book.tone))
  }
  mesh.instanceColor.needsUpdate = true
  group.add(mesh)

  /* 每层一块薄隔板，没有它书脊会像悬空浮着 */
  const boardGeometry = new BoxGeometry(
    CONFIG.shelf.width,
    CONFIG.board.height,
    CONFIG.board.depth,
  )
  const boardMaterial = new MeshStandardMaterial({
    color: new Color(palette.ink),
    roughness: 0.9,
    metalness: 0,
    transparent: true,
    opacity: CONFIG.board.opacity,
  })
  for (let row = 0; row < rows; row++) {
    const board = new Mesh(boardGeometry, boardMaterial)
    board.position.set(0, baseY + row * CONFIG.shelf.rowGap, 0)
    group.add(board)
  }

  const dummy = new Object3D()
  const pointer = { x: 0, y: 0, targetX: 0, targetY: 0 }

  /* 视差绑定在卡片上而不是 window：鼠标在页面别处移动时书架应该静着 */
  const surface = host.parentElement || host
  const onPointerMove = (event) => {
    const rect = surface.getBoundingClientRect()
    if (!rect.width || !rect.height) return
    pointer.targetX = ((event.clientX - rect.left) / rect.width) * 2 - 1
    pointer.targetY = ((event.clientY - rect.top) / rect.height) * 2 - 1
  }
  const onPointerLeave = () => {
    pointer.targetX = 0
    pointer.targetY = 0
  }
  surface.addEventListener('pointermove', onPointerMove, { passive: true })
  surface.addEventListener('pointerleave', onPointerLeave)

  const update = ({ elapsed }) => {
    for (let i = 0; i < books.length; i++) {
      const book = books[i]
      const rise = MathUtils.smoothstep(elapsed, book.delay, book.delay + CONFIG.entrance.duration)
      const bob = Math.sin(elapsed * CONFIG.idle.speed + book.phase) * CONFIG.idle.amplitude
      const height = Math.max(book.height * rise, CONFIG.minScale)
      dummy.position.set(book.x, book.baseY + height / 2 + bob, book.z)
      dummy.scale.set(book.width, height, CONFIG.book.depth)
      dummy.updateMatrix()
      mesh.setMatrixAt(i, dummy.matrix)
    }
    mesh.instanceMatrix.needsUpdate = true

    pointer.x += (pointer.targetX - pointer.x) * CONFIG.idle.lerp
    pointer.y += (pointer.targetY - pointer.y) * CONFIG.idle.lerp
    group.rotation.y = CONFIG.shelf.rotateY + pointer.x * CONFIG.idle.tiltY
    group.rotation.x = CONFIG.shelf.rotateX - pointer.y * CONFIG.idle.tiltX
  }

  const resize = ({ width, height }) => {
    camera.aspect = width / height
    camera.updateProjectionMatrix()
  }

  const dispose = () => {
    surface.removeEventListener('pointermove', onPointerMove)
    surface.removeEventListener('pointerleave', onPointerLeave)
    group.remove(mesh)
    mesh.dispose()
    geometry.dispose()
    material.dispose()
    boardGeometry.dispose()
    boardMaterial.dispose()
    scene.clear()
  }

  return { scene, camera, update, resize, dispose }
}
