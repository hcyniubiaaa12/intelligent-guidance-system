import { CubeCamera, DirectionalLight, Fog, HemisphereLight, NeutralToneMapping, Vector3, WebGLCubeRenderTarget } from 'three'
import { createSurfaces } from './surfaces'

export function lightHospital(scene, renderer, invalidate) {
  let dusk = false
  let plan = false
  let reflectedSky
  const reflections = new WebGLCubeRenderTarget(128)
  const probe = new CubeCamera(.55, 530, reflections)
  probe.position.set(47, 10, 21)
  const sun = new DirectionalLight()
  const sky = new HemisphereLight()
  const haze = new Fog(0xcad8e4, 114, 480)
  const surfaces = createSurfaces(shadowChanged => {
    if (shadowChanged) renderer.shadowMap.needsUpdate = true
    horizon()
    invalidate()
  })
  renderer.toneMapping = NeutralToneMapping
  renderer.toneMappingExposure = 1.04
  sun.castShadow = true
  const size = renderer.capabilities.maxTextureSize
  sun.shadow.mapSize.setScalar(Math.min(2048, size))
  sun.shadow.radius = 2
  scene.add(sun, sun.target, sky)

  function horizon() {
    const map = surfaces.sky(dusk)
    scene.environment = map.image ? map : null
    scene.background = plan ? null : scene.environment || haze.color
    scene.fog = plan ? null : haze
  }

  // 只在天气贴图变化后采集一次附近街区和植被的六面反射，避免每帧重画整座医院。
  function reflect(campus, overlays) {
    if (plan || !scene.environment || reflectedSky === scene.environment) return
    if (overlays) overlays.visible = false
    probe.update(renderer, scene)
    if (overlays) overlays.visible = true
    reflectedSky = scene.environment
    campus.traverse(obj => {
      if (obj.name === 'facade' || obj.name === 'windowPane') {
        obj.material.envMap = reflections.texture
        obj.material.needsUpdate = true
      }
    })
  }

  function fogDistance(distance) {
    haze.near = Math.max(100, distance - 4)
    haze.far = haze.near + 339
  }

  function set(evening, inside, walking, x = 47, y = 0) {
    plan = inside && !walking
    fogDistance(0)
    dusk = evening
    const focus = walking && inside
    horizon()
    haze.color.setHex(dusk ? 0x9b93aa : 0xc6d4df)
    scene.backgroundIntensity = dusk ? .86 : 1.08
    scene.environmentIntensity = dusk ? .34 : .38
    scene.backgroundRotation.y = scene.environmentRotation.y = dusk ? 1.42 : 2.24
    sun.color.setHex(dusk ? 0xffb781 : 0xffefda)
    sun.intensity = plan ? 1.67 : dusk ? 1.2 : 2.72
    sun.target.position.set(plan ? 0 : x, y, plan ? 0 : 10)
    sun.position.copy(sun.target.position).add(dusk ? new Vector3(93, 32, 85) : new Vector3(-70, 104, 75))
    sky.color.setHex(focus ? 0xfff8ef : dusk ? 0xa3b7f9 : 0xd3e4ff)
    sky.groundColor.setHex(focus ? 0xd9e1ee : dusk ? 0x7d89ad : 0xc4bfba)
    sky.intensity = focus ? 1.92 : plan ? 1.56 : dusk ? .77 : 1.19
    const span = plan || focus ? 46 : 115
    sun.shadow.bias = span > 50 ? -.00018 : -.00009
    sun.shadow.normalBias = span > 50 ? .066 : .022
    Object.assign(sun.shadow.camera, { left: -span, right: span, top: span, bottom: -span, near: .5, far: 327 })
    sun.shadow.camera.updateProjectionMatrix()
    surfaces.apply(scene)
    scene.traverse(obj => {
      if (obj.name === 'pool') obj.visible = dusk || focus
      if (obj.name === 'window') obj.material.emissiveIntensity = dusk ? 1.45 : .028
      if (obj.name === 'glass') {
        obj.material.envMapIntensity = inside ? .36 : dusk ? .64 : .89
      }
      if (obj.name === 'facade' || obj.name === 'windowPane') {
        if (obj.name === 'windowPane') obj.material.emissiveIntensity = dusk ? .72 : .013
        obj.material.envMapIntensity = dusk ? .69 : 1.16
      }
    })
    renderer.shadowMap.needsUpdate = true
  }
  function dispose() {
    scene.environment = null
    scene.background = null
    reflections.dispose()
    surfaces.dispose()
    sun.shadow.dispose()
  }
  return { set, reflect, fogDistance, whenSky: surfaces.whenSky, dispose }
}
