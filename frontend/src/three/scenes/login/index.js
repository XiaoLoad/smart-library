/**
 * 登录页三维场景的组装层
 *
 * 只负责三件共享的事：相机、光照、指针视差，场景内容交给 paper.js。
 *
 * 为什么拆成目录：原来一个文件里同时塞着纸页、墨、毛笔三层，三百多行，
 * 任一层改坏都会牵动其余两层；现在每层独立成文件，摘掉一层只需删一行。
 * 水墨那两层做过一版又撤了——墨在深色底上要么看不见、要么糊成脏雾，
 * 和这套"暗房纸感"的基调不合，所以这里只保留纸。
 */

import {
  Color,
  DirectionalLight,
  HemisphereLight,
  MathUtils,
  PerspectiveCamera,
  Scene,
} from 'three'
import { createRandom } from '../../core/random'
import { createPaperField } from './paper'

const CONFIG = {
  camera: { fov: 42, near: 0.5, far: 90, z: 15, y: 0.6, lookY: 0.4 },
  /* 视差幅度控制得很小：这是一层背景，不该抢文字的注意力 */
  parallax: { x: 1.1, y: 0.7, lerp: 0.05 },
  entryDuration: 2,
  /* 主光从左上前方斜照，纸页转到不同角度时明暗自然变化 */
  keyLight: { x: -7, y: 9, z: 10, intensity: 1.7 },
  /* 反侧补光只负责把背光面从纯黑里拉回来一点，几乎不产生高光 */
  fillLight: { x: 8, y: -6, z: 5, intensity: 0.45 },
  hemisphere: { intensity: 0.5 },
  seed: 20261215,
}

const LIGHT_COLOR = 0xffffff

export function createScene({ quality, palette, host }) {
  const scene = new Scene()
  const camera = new PerspectiveCamera(
    CONFIG.camera.fov,
    1,
    CONFIG.camera.near,
    CONFIG.camera.far,
  )
  camera.position.set(0, CONFIG.camera.y, CONFIG.camera.z)
  camera.lookAt(0, CONFIG.camera.lookY, 0)

  /* 光照：主光斜照 + 反侧补光 + 半球环境光。
     纸是哑光材质，roughness 接近 1，因此几乎只有漫反射，不会出现塑料高光 */
  const keyLight = new DirectionalLight(LIGHT_COLOR, CONFIG.keyLight.intensity)
  keyLight.position.set(CONFIG.keyLight.x, CONFIG.keyLight.y, CONFIG.keyLight.z)
  const fillLight = new DirectionalLight(LIGHT_COLOR, CONFIG.fillLight.intensity)
  fillLight.position.set(CONFIG.fillLight.x, CONFIG.fillLight.y, CONFIG.fillLight.z)
  const hemisphere = new HemisphereLight(
    new Color(palette.paper),
    new Color(palette.ink),
    CONFIG.hemisphere.intensity,
  )
  scene.add(keyLight, fillLight, hemisphere)

  const paper = createPaperField({
    palette,
    quality,
    random: createRandom(CONFIG.seed),
  })
  scene.add(paper.object3d)

  const view = {
    aspect: 1,
    halfTan: Math.tan(MathUtils.degToRad(CONFIG.camera.fov / 2)),
    cameraZ: CONFIG.camera.z,
  }
  const pointer = { x: 0, y: 0, targetX: 0, targetY: 0 }
  let entrance = 0

  /* 指针归一化到左栏范围内。监听 window 而非容器：
     容器是 pointer-events: none 的纯装饰层，收不到事件 */
  const onPointerMove = (event) => {
    if (event.pointerType && event.pointerType !== 'mouse') return
    const rect = host.getBoundingClientRect()
    if (!rect.width || !rect.height) return
    pointer.targetX = MathUtils.clamp(((event.clientX - rect.left) / rect.width) * 2 - 1, -1, 1)
    pointer.targetY = MathUtils.clamp(((event.clientY - rect.top) / rect.height) * 2 - 1, -1, 1)
  }

  const onPointerLeave = () => {
    pointer.targetX = 0
    pointer.targetY = 0
  }

  window.addEventListener('pointermove', onPointerMove, { passive: true })
  window.addEventListener('pointerleave', onPointerLeave)

  const update = ({ dt, elapsed }) => {
    entrance = Math.min(1, entrance + dt / CONFIG.entryDuration)

    pointer.x += (pointer.targetX - pointer.x) * CONFIG.parallax.lerp
    pointer.y += (pointer.targetY - pointer.y) * CONFIG.parallax.lerp
    camera.position.x = pointer.x * CONFIG.parallax.x
    camera.position.y = CONFIG.camera.y - pointer.y * CONFIG.parallax.y
    camera.lookAt(0, CONFIG.camera.lookY, 0)

    paper.update({ elapsed, entrance, view })
  }

  const resize = ({ width, height }) => {
    view.aspect = width / height
    camera.aspect = view.aspect
    camera.updateProjectionMatrix()
  }

  const dispose = () => {
    window.removeEventListener('pointermove', onPointerMove)
    window.removeEventListener('pointerleave', onPointerLeave)
    scene.remove(paper.object3d)
    paper.dispose()
    scene.clear()
  }

  return { scene, camera, update, resize, dispose }
}
