import { CanvasTexture, EquirectangularReflectionMapping, RepeatWrapping, SRGBColorSpace, TextureLoader } from 'three'

import plant from '../../../assets/patient/hospital/plant.glb?url'
import nurse from '../../../assets/patient/hospital/nurse.glb?url'
import physician from '../../../assets/patient/hospital/physician.glb?url'
import visitor from '../../../assets/patient/hospital/visitor.glb?url'
import suv from '../../../assets/patient/hospital/suv.glb?url'
import sedan from '../../../assets/patient/hospital/sedan.glb?url'
import ambulance from '../../../assets/patient/hospital/ambulance.glb?url'
import { ambulancePaint } from './vehicles'

const models = { plant, nurse, physician, visitor, suv, sedan, ambulance }

const files = import.meta.glob('../../../assets/patient/hospital/*.webp', { eager: true, query: '?url', import: 'default' })
const sources = Object.fromEntries(Object.entries(files).map(([key, value]) => [key.split('/').pop().split('.')[0], value]))

// 贴图覆盖的实际米数，实例缩放不拉伸地砖、石材或木纹。
const repeat = {
  asphalt: 7, paving: 3.6, grass: 4, stone: 3.2, limestone: 4.8,
  render: 3, bark: 1.85, timber: 1.6
}
function metricUV(shader) {
  shader.vertexShader = shader.vertexShader.replace('#include <uv_vertex>', `
    #include <uv_vertex>
    vec3 size = vec3(length(instanceMatrix[0].xyz), length(instanceMatrix[1].xyz), length(instanceMatrix[2].xyz));
    vec2 meters = abs(normal.y) > .75 ? size.xz : abs(normal.x) > .75 ? size.zy : size.xy;
    vMapUv *= meters;
    #ifdef USE_NORMALMAP
      vNormalMapUv = vMapUv;
    #endif
  `)
}

// 固定的细拉丝和宽反光带，电梯门和轿厢壁板共用一张贴图。
function brushedSteel() {
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = 256
  const ctx = canvas.getContext('2d')
  ctx.fillStyle = '#eeeae7'
  ctx.fillRect(0, 0, 256, 256)
  const gradient = ctx.createLinearGradient(0, 0, 256, 0)
  for (const [at, color] of [[0, '#a1adba'], [.16, '#f2f1e8'], [.28, '#b4bfc9'], [.67, '#eceeea'], [1, '#a1adba']]) {
    gradient.addColorStop(at, color)
  }
  ctx.globalAlpha = .58
  ctx.fillStyle = gradient
  ctx.fillRect(0, 0, 256, 256)
  ctx.globalAlpha = .048
  for (let i = 0; i < 950; i++) {
    ctx.fillStyle = i % 3 ? '#ffffff' : '#343c42'
    ctx.fillRect((i * 137) % 256, i * 31 % 292 - 36, 1, 8 + (i * 89) % 44)
  }
  const map = new CanvasTexture(canvas)
  map.colorSpace = SRGBColorSpace
  map.userData.shared = true
  return map
}

// 材质可随楼层销毁，院区内共享的贴图由查看器统一释放。
export function createSurfaces(invalidate) {
  const loader = new TextureLoader()
  const shared = new Map()
  const waiters = new Map()
  let closed = false
  function load(key, sky = false) {
    if (shared.has(key)) return shared.get(key)
    let settle
    waiters.set(key, new Promise(resolve => { settle = resolve }))
    const done = ok => {
      settle()
      if (closed) {
        if (ok) map.dispose()
      } else if (ok) invalidate()
    }
    const map = loader.load(sources[key], () => done(true), undefined, () => done(false))
    map.userData.shared = true
    if (!key.endsWith('-normal')) map.colorSpace = SRGBColorSpace
    if (sky) map.mapping = EquirectangularReflectionMapping
    else {
      map.wrapS = map.wrapT = RepeatWrapping
      map.anisotropy = 4
      map.repeat.setScalar(1 / (repeat[key] || 1))
    }
    shared.set(key, map)
    return map
  }
  function whenSky(evening = false, timeoutMs = 250) {
    const key = evening ? 'dusk' : 'day'
    load(key, true)
    const ready = waiters.get(key)
    if (!ready) return Promise.resolve()
    let timer
    return Promise.race([
      ready.then(() => clearTimeout(timer)),
      new Promise(resolve => { timer = setTimeout(resolve, timeoutMs) })
    ])
  }
  const loaded = new Map()
  const pending = new Map()
  function release(source) {
    source.geometry.dispose()
    source.material.map.dispose()
    source.material.dispose()
  }
  function addModel(mesh) {
    if (mesh.userData.requested) return
    mesh.userData.requested = true
    // 楼层只保存实例。离开楼层时复用原始网格和颜色贴图，关闭导览时一并释放。
    const key = mesh.name
    let alive = true
    mesh.visible = false
    mesh.addEventListener('dispose', () => { alive = false })
    if (!pending.has(key)) {
      const request = Promise.all([
        import('three/addons/loaders/GLTFLoader.js'),
        import('three/addons/libs/meshopt_decoder.module.js')
      ]).then(([{ GLTFLoader }, { MeshoptDecoder }]) =>
        new GLTFLoader().setMeshoptDecoder(MeshoptDecoder).loadAsync(models[key]))
        .then(({ scene }) => {
          const source = scene.children[0]
          source.geometry.userData.shared = source.material.map.userData.shared = true
          if (closed) release(source)
          else loaded.set(key, source)
          return source
        }).catch(() => null)
      pending.set(key, request)
    }
    pending.get(key).then(source => {
      if (!source || closed || !alive) return
      mesh.geometry.dispose()
      mesh.geometry = source.geometry
      mesh.material.map = source.material.map
      if (key === 'ambulance') {
        mesh.material.onBeforeCompile = ambulancePaint
        mesh.parent.getObjectByName('ambulance-markings').visible = true
      }
      mesh.material.needsUpdate = true
      mesh.computeBoundingSphere()
      mesh.visible = true
      invalidate(true)
    })
  }
  function apply(model) {
    model.traverse(mesh => {
      const { material, name } = mesh
      if (!material || material.map) return
      if (Object.hasOwn(models, name)) return addModel(mesh)
      if (name === 'brushed') {
        if (!shared.has(name)) shared.set(name, brushedSteel())
        material.map = shared.get(name)
        material.needsUpdate = true
        return
      }
      if (name === 'tree' || name === 'branch') {
        material.map = load(name)
        material.needsUpdate = true
        return
      }
      if (!Object.hasOwn(repeat, name)) return
      material.map = load(name)
      if (sources[name + '-normal']) {
        material.normalMap = load(name + '-normal')
        material.normalScale.setScalar(name === 'limestone' ? .21 : .52)
      }
      material.onBeforeCompile = metricUV
      material.needsUpdate = true
    })
    return model
  }
  function dispose() {
    closed = true
    for (const source of loaded.values()) release(source)
    loaded.clear()
    pending.clear()
    for (const map of shared.values()) map.dispose()
    shared.clear()
  }
  return { apply, sky: evening => load(evening ? 'dusk' : 'day', true), whenSky, dispose }
}
