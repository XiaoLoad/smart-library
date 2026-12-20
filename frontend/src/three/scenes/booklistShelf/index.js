/**
 * 书单详情 · Wenku8 风格 3D 档案书架
 *
 * 复刻 Wenku8_Flutter 的 ArchiveShelf 立体书架语言：
 * - 每本书由「书脊 + 斜向透视封面 + 顶面」组成，奶白档案卡、编号与竖排书名；
 * - 全部书目按阅读顺序紧贴重叠排成 1–4 排，少书时不拉大间距；
 * - 默认全部静止在架上；指针落在哪本书的档位（书脊 + 可见封面条）就抽出哪本，
 *   沿左上方向拉出、略微放大，完整展示封面；指针移开即回落；
 * - 遮挡层级固定按书架顺序（右侧压左侧），不随上浮改变，避免回落时层级穿越穿模；
 * - 入场时书本按阅读顺序错峰从下方升到档位，与舞台淡入一起形成入场过渡。
 */
import {
  BufferAttribute,
  BufferGeometry,
  Group,
  Mesh,
  MeshBasicMaterial,
  OrthographicCamera,
  PlaneGeometry,
  Scene,
} from 'three'
import { buildLayout, bookTopHeight, SHELF_CONFIG } from './layout'
import { createCoverTexture, createShadowTexture, createSpineTexture } from './textures'

export { preloadCoverImages } from './textures'

const QUAD_LAST_INDEX = 3

const CONFIG = {
  near: 0.1,
  far: 50,
  cameraZ: 10,
  margin: 1.04,
  coverZ: 0,
  capZ: 0.006,
  spineZ: 0.012,
  shadowZ: -0.05,
  zStep: 0.02,
  waveLerp: 16,
  enterDuration: 0.42,
  enterStagger: 0.03,
  enterStaggerMax: 0.18,
  enterDrop: 0.16,
  enterPower: 3,
  pullRatio: 0.84,
  pullCurveA: 1.24,
  pullCurveB: 0.24,
  liftRatio: 0.6,
  shadowOffsetY: -0.04,
  shadowWidthMul: 0.94,
  shadowDepth: 0.16,
  shadowOpacity: 0.5,
  hitPadX: 0.02,
  hitPadTop: 0.04,
  hitPadBottom: 0.03,
  half: 0.5,
  positionItemSize: 3,
  uvItemSize: 2,
  quadIndices: [0, 1, 2, 0, 2, QUAD_LAST_INDEX],
  defaultPanelLight: '#fffdf9',
  defaultPanel: '#f2efe8',
}

/** 由 4 个顶点（左下、右下、右上、左上）构造带 UV 的四边形几何 */
function createQuadGeometry(points) {
  const geo = new BufferGeometry()
  const positions = new Float32Array(CONFIG.positionItemSize * points.length)
  const uvs = new Float32Array(CONFIG.uvItemSize * points.length)
  points.forEach((p, i) => {
    positions[i * CONFIG.positionItemSize] = p[0]
    positions[i * CONFIG.positionItemSize + 1] = p[1]
    positions[i * CONFIG.positionItemSize + 2] = 0
  })
  uvs[0] = 0
  uvs[1] = 0
  uvs[2] = 1
  uvs[3] = 0
  uvs[4] = 1
  uvs[5] = 1
  uvs[6] = 0
  uvs[7] = 1
  geo.setAttribute('position', new BufferAttribute(positions, CONFIG.positionItemSize))
  geo.setAttribute('uv', new BufferAttribute(uvs, CONFIG.uvItemSize))
  geo.setIndex(CONFIG.quadIndices)
  geo.computeBoundingSphere()
  return geo
}

export function createScene({ palette: initialPalette, host, params }) {
  const scene = new Scene()
  const camera = new OrthographicCamera(-1, 1, 1, -1, CONFIG.near, CONFIG.far)
  camera.position.set(0, 0, CONFIG.cameraZ)

  let palette = initialPalette || {}
  const books = Array.isArray(params?.books) ? params.books : []
  const preloadedCovers = Array.isArray(params?.coverImages) ? params.coverImages : []
  // 保存每本书已加载的封面图，主题切换重绘封面卡时可直接复用，不必重新请求
  const coverImages = preloadedCovers.slice()
  const layout = buildLayout(books)
  const { bookHeight, coverWidth, spineWidth, depthX, depthY, coverDrop } = SHELF_CONFIG
  const dx = coverWidth * depthX
  const dy = coverWidth * depthY
  const drop = spineWidth * coverDrop
  const topY = bookTopHeight()

  const geometries = new Set()
  const materials = new Set()
  const textures = new Set()
  let disposed = false
  const isAlive = () => !disposed

  // 封面/顶面/书脊几何（全部书本共用）
  const coverGeo = createQuadGeometry([
    [spineWidth, -drop],
    [spineWidth + dx, -drop + dy],
    [spineWidth + dx, bookHeight - drop + dy],
    [spineWidth, bookHeight - drop],
  ])
  const capGeo = createQuadGeometry([
    [0, bookHeight],
    [spineWidth, bookHeight - drop],
    [spineWidth + dx, bookHeight - drop + dy],
    [dx, bookHeight + dy],
  ])
  const spineGeo = new PlaneGeometry(spineWidth, bookHeight)
  const shadowGeo = new PlaneGeometry(1, 1)
  for (const g of [coverGeo, capGeo, spineGeo, shadowGeo]) geometries.add(g)

  const panelLight = palette?.bgElevated || CONFIG.defaultPanelLight
  const panelBase = palette?.bgSubtle || CONFIG.defaultPanel
  // 关闭色调映射，让贴图文字与奶白纸面保持原始对比度，避免 ACES 把细笔画压灰
  const capMat = new MeshBasicMaterial({ color: panelLight, toneMapped: false })
  const spineEdgeMat = new MeshBasicMaterial({ color: panelBase, toneMapped: false })
  const shadowTex = createShadowTexture()
  textures.add(shadowTex)
  const shadowMat = new MeshBasicMaterial({
    map: shadowTex,
    transparent: true,
    opacity: CONFIG.shadowOpacity,
    depthWrite: false,
    toneMapped: false,
  })
  for (const m of [capMat, spineEdgeMat, shadowMat]) materials.add(m)

  const groups = []
  let hoveredIndex = null

  for (const item of layout.items) {
    const spineTex = createSpineTexture(item.book, palette, item.index)
    const coverTex = createCoverTexture(
      item.book,
      palette,
      item.index,
      isAlive,
      coverImages[item.index],
      (img) => {
        coverImages[item.index] = img
      }
    )
    textures.add(spineTex)
    textures.add(coverTex)
    const spineMat = new MeshBasicMaterial({ map: spineTex, toneMapped: false })
    const coverMat = new MeshBasicMaterial({ map: coverTex, toneMapped: false })
    materials.add(spineMat)
    materials.add(coverMat)

    const group = new Group()
    const baseZ = item.index * CONFIG.zStep
    group.position.set(item.x, item.baseY - CONFIG.enterDrop, baseZ)

    const cover = new Mesh(coverGeo, coverMat)
    cover.position.z = CONFIG.coverZ
    const cap = new Mesh(capGeo, capMat)
    cap.position.z = CONFIG.capZ
    const spine = new Mesh(spineGeo, spineMat)
    spine.position.set(spineWidth * CONFIG.half, bookHeight * CONFIG.half, CONFIG.spineZ)
    // 书脊背面补一块薄板，避免从缝隙看到透明
    const spineBack = new Mesh(spineGeo, spineEdgeMat)
    spineBack.position.set(spineWidth * CONFIG.half, bookHeight * CONFIG.half, -CONFIG.capZ)

    for (const mesh of [cover, cap, spine, spineBack]) {
      group.add(mesh)
    }
    scene.add(group)

    // 书本底部的柔和接触阴影，随书本一起留在档位上
    const shadow = new Mesh(shadowGeo, shadowMat)
    shadow.position.set(
      item.x + layout.footprint * CONFIG.half,
      item.baseY + CONFIG.shadowOffsetY,
      CONFIG.shadowZ
    )
    shadow.scale.set(layout.footprint * CONFIG.shadowWidthMul, CONFIG.shadowDepth, 1)
    scene.add(shadow)

    groups.push({
      group,
      item,
      baseX: item.x,
      baseY: item.baseY,
      baseZ,
      weight: 0,
      spineMat,
      coverMat,
      spineTex,
      coverTex,
    })
  }

  // 每排的纵向命中范围与档位条目：书本紧贴重叠后，按「档位」判定悬停比按封面矩形更稳，
  // 指针落在某本书的可见条带（书脊 + 露出的封面）内就命中它，不会要求再往书里移。
  const rowMeta = []
  for (const entry of groups) {
    const { item } = entry
    let meta = rowMeta[item.row]
    if (!meta) {
      meta = {
        y0: item.baseY - CONFIG.hitPadBottom,
        y1: item.baseY + topY + CONFIG.hitPadTop,
        entries: [],
      }
      rowMeta[item.row] = meta
    }
    meta.entries.push(entry)
  }

  const pointerWorld = { x: 0, y: 0 }
  const view = { centerX: 0, centerY: 0, width: 1, height: 1 }

  const updatePointer = (event) => {
    const rect = host.getBoundingClientRect()
    if (!rect.width || !rect.height) return false
    const nx = ((event.clientX - rect.left) / rect.width) * 2 - 1
    const ny = -((event.clientY - rect.top) / rect.height) * 2 + 1
    pointerWorld.x = view.centerX + nx * view.width * CONFIG.half
    pointerWorld.y = view.centerY + ny * view.height * CONFIG.half
    return true
  }

  const slotHit = () => {
    for (const meta of rowMeta) {
      if (!meta) continue
      if (pointerWorld.y < meta.y0 || pointerWorld.y > meta.y1) continue
      const entries = meta.entries
      const first = entries[0].item
      const last = entries[entries.length - 1].item
      if (pointerWorld.x < first.x - CONFIG.hitPadX) continue
      if (pointerWorld.x > last.x + layout.footprint + CONFIG.hitPadX) continue
      let hit = entries[0]
      for (const entry of entries) {
        if (entry.item.x <= pointerWorld.x + CONFIG.hitPadX) hit = entry
      }
      return hit.item.index
    }
    return null
  }

  // 抽出的书会向左上移出档位，指针跟到它上方时仍算悬停在这本书上
  const insideAnimated = (entry) => {
    const px = entry.group.position.x
    const py = entry.group.position.y
    return (
      pointerWorld.x >= px - CONFIG.hitPadX
      && pointerWorld.x <= px + layout.footprint + CONFIG.hitPadX
      && pointerWorld.y >= py - CONFIG.hitPadBottom
      && pointerWorld.y <= py + topY + CONFIG.hitPadTop
    )
  }

  const hitTest = () => {
    const slot = slotHit()
    if (hoveredIndex != null) {
      const current = groups[hoveredIndex]
      if (current && insideAnimated(current)) {
        // 同一排内横向移到别的档位才换书；移到抽出的封面上方（含跨排区域）仍保持当前这本
        if (slot == null) return hoveredIndex
        if (groups[slot]?.item.row !== current.item.row) return hoveredIndex
      }
    }
    return slot
  }

  const setHovered = (index) => {
    if (index === hoveredIndex) return
    hoveredIndex = index
    host.style.cursor = index == null ? 'default' : 'pointer'
    params?.onHover?.(index == null ? null : books[index])
  }

  const onPointerEnter = (event) => {
    if (!updatePointer(event)) return
    setHovered(hitTest())
  }
  const onPointerMove = (event) => {
    if (!updatePointer(event)) return
    setHovered(hitTest())
  }
  const onPointerLeave = () => {
    setHovered(null)
  }
  const onClick = (event) => {
    if (!updatePointer(event)) return
    const idx = hitTest()
    const bookId = idx == null ? null : books[idx]?.bookId
    if (bookId != null) params?.onSelect?.(bookId)
  }

  host.addEventListener('pointerenter', onPointerEnter)
  host.addEventListener('pointermove', onPointerMove, { passive: true })
  host.addEventListener('pointerleave', onPointerLeave)
  host.addEventListener('click', onClick)

  const resize = ({ width, height }) => {
    const w = Math.max(1, width)
    const h = Math.max(1, height)
    const aspect = w / h
    const bounds = layout.bounds
    const boundsW = bounds.maxX - bounds.minX
    const boundsH = bounds.maxY - bounds.minY
    const viewH = Math.max(boundsH, boundsW / aspect) * CONFIG.margin
    const viewW = viewH * aspect
    const cx = (bounds.minX + bounds.maxX) * CONFIG.half
    const cy = (bounds.minY + bounds.maxY) * CONFIG.half
    view.centerX = cx
    view.centerY = cy
    view.width = viewW
    view.height = viewH
    camera.left = cx - viewW * CONFIG.half
    camera.right = cx + viewW * CONFIG.half
    camera.top = cy + viewH * CONFIG.half
    camera.bottom = cy - viewH * CONFIG.half
    camera.updateProjectionMatrix()
  }

  const pullBase = coverWidth * CONFIG.pullRatio
  const update = ({ dt, elapsed }) => {
    const step = Math.min(1, dt * CONFIG.waveLerp)
    for (const entry of groups) {
      const target = entry.item.index === hoveredIndex ? 1 : 0
      entry.weight += (target - entry.weight) * step
      const w = entry.weight
      const pull = pullBase * w * (CONFIG.pullCurveA - CONFIG.pullCurveB * w)
      const offsetX = -pull * depthX
      const offsetY = bookHeight * CONFIG.liftRatio * w - depthY * pull
      // 入场：按阅读顺序错峰从下方升到档位，与舞台淡入同步形成入场过渡
      const delay = Math.min(entry.item.index * CONFIG.enterStagger, CONFIG.enterStaggerMax)
      const t = Math.min(1, Math.max(0, (elapsed - delay) / CONFIG.enterDuration))
      const enter = 1 - Math.pow(1 - t, CONFIG.enterPower)
      const enterY = -(1 - enter) * CONFIG.enterDrop
      // 层级固定在书架上（右侧压左侧），不随上浮改变 z：
      // 抽出的书向左移出后与右侧书已不重叠，回落时不会因 z 穿越相邻书造成遮挡突变
      entry.group.position.set(entry.baseX + offsetX, entry.baseY + offsetY + enterY, entry.baseZ)
    }
  }

  // 主题切换时按新色板重绘贴图与材质颜色，不重建场景，避免书架闪断或残留旧主题
  const applyPalette = (nextPalette) => {
    if (!nextPalette || disposed) return
    // 换肤收尾已按目标主题预览过一帧，主题提交后的监听若色板一致就不必再重绘一次
    const unchanged = Object.keys(nextPalette).every((key) => palette[key] === nextPalette[key])
    if (unchanged) return
    palette = nextPalette
    capMat.color.set(palette.bgElevated || CONFIG.defaultPanelLight)
    spineEdgeMat.color.set(palette.bgSubtle || CONFIG.defaultPanel)
    for (const entry of groups) {
      const { item } = entry
      const nextSpineTex = createSpineTexture(item.book, palette, item.index)
      const nextCoverTex = createCoverTexture(
        item.book,
        palette,
        item.index,
        isAlive,
        coverImages[item.index],
        (img) => {
          coverImages[item.index] = img
        }
      )
      entry.spineMat.map = nextSpineTex
      entry.spineMat.needsUpdate = true
      entry.coverMat.map = nextCoverTex
      entry.coverMat.needsUpdate = true
      textures.add(nextSpineTex)
      textures.add(nextCoverTex)
      textures.delete(entry.spineTex)
      textures.delete(entry.coverTex)
      entry.spineTex.dispose()
      entry.coverTex.dispose()
      entry.spineTex = nextSpineTex
      entry.coverTex = nextCoverTex
    }
  }

  const dispose = () => {
    if (disposed) return
    disposed = true
    host.removeEventListener('pointerenter', onPointerEnter)
    host.removeEventListener('pointermove', onPointerMove)
    host.removeEventListener('pointerleave', onPointerLeave)
    host.removeEventListener('click', onClick)
    host.style.cursor = ''
    params?.onHover?.(null)
    geometries.forEach((g) => g.dispose())
    materials.forEach((m) => m.dispose())
    textures.forEach((t) => t.dispose())
    scene.clear()
  }

  return {
    scene,
    camera,
    update,
    resize,
    dispose,
    setPalette: applyPalette,
    // 保留绘制缓冲，液体换肤的静态快照才能复制 WebGL 画面，换肤时书架不会消失
    preserveDrawingBuffer: true,
  }
}
