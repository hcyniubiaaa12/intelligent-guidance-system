import { PerspectiveCamera, PlaneGeometry, PointLight, Raycaster, UnsignedByteType } from 'three'
import { Reflector } from 'three/addons/objects/Reflector.js'
import { builder, disposeModel } from './geometry'
import { buildInterior } from './interior'
import { liftCabin } from './elevator'
import { BUILDINGS, ROOM_X, STOREY } from '../../../utils/hospitalLocation'
import { nearestBuilding } from '../../../utils/campusLayout'
import { createJourney } from '../../../utils/hospitalWalk'

// 地砖只反射低分辨率的室内场景。斜视时反光稍强，纵向柔化灯带倒影。
function floorReflection() {
  const shader = {
    ...Reflector.ReflectorShader,
    fragmentShader: `
      uniform sampler2D tDiffuse;
      varying vec4 vUv;
      void main() {
        vec2 uv = vUv.xy / vUv.w;
        vec2 dy = vec2(0., .005);
        vec3 light = texture2D(tDiffuse, uv).rgb * .4;
        light += (texture2D(tDiffuse, uv - dy).rgb + texture2D(tDiffuse, uv + dy).rgb) * .23;
        light += (texture2D(tDiffuse, uv - 2. * dy).rgb + texture2D(tDiffuse, uv + 2. * dy).rgb) * .07;
        gl_FragColor = vec4(light, .11 + .16 * smoothstep(1., 10., vUv.w));
        #include <colorspace_fragment>
      }
    `
  }
  const plane = new Reflector(new PlaneGeometry(77.8, 17), {
    textureWidth: 512, textureHeight: 320, multisample: 0, shader
  })
  plane.getRenderTarget().texture.type = UnsignedByteType
  plane.rotation.x = -Math.PI / 2
  plane.position.set(0, .108, 5.44)
  plane.material.transparent = true
  plane.material.depthWrite = false
  return plane
}

// 剖视时拆去吊顶。切到人眼高度后，使用同一套地面、门、座椅和指示线。
function ceiling(building, floor, selected) {
  const b = builder()
  const { box } = b
  box('#f3f1ec', 0, 3.89, 0, 78.1, .22, 28.35)
  box('#f6f7f8', 0, 3.683, 0, 77.96, .225, 4.9)
  for (const side of [-1, 1]) {
    box('#bdc6ca', 0, 3.64, 2.38 * side, 78, .34, .135)
    box('#fff5df', 0, 3.47, 2.29 * side, 77.8, .074, .067, 'lamp')
  }
  for (let x = -38; x <= 38; x += 2) {
    box('#c1cbd0', x, 3.768, 0, .015, .03, 28)
    box('#b7c7d1', x, 3.57, 0, .017, .018, 4.88)
  }
  for (let x = -36; x <= 36; x += 4) {
    for (const z of [-9, 0, 4, 9, 12]) {
      const y = z ? 3.75 : 3.552
      box('#a8bcc7', x, y, z, 1.72, .054, .69, 'metal')
      box('#fffbee', x, y - .031, z, 1.64, .036, .62, 'lamp')
    }
  }
  // 幕墙窗楣和外侧竖框。
  box('#e3e3dc', 0, 3.62, 13.81, 78, .69, .23)
  for (const side of [-1, 1]) {
    box('#e0e3e6', side * 38.87, 3.54, 0, .29, .53, 28)
    box('#dae0e1', side * 38.72, .25, 0, .09, .39, 28)
    box('#e5e9eb', side * 22.4, 3.54, -3.13, 28.22, .53, .24)
    box('#adc1cb', side * 22.4, 3.34, -3, 28.22, .039, .13)
    for (let i = 0; i < 10; i++) {
      box('#2797c3', side * 38.71, 2.16, -9.48 + i * 2, .12, 1.63, 1.81)
      box('#bfe3f6', side * 38.64, 2.16, -9.48 + i * 2, .045, 1.47, 1.63, 'lamp')
    }
    box('#fdfefe', side * 1.81, 3.47, 6.87, .048, .69, .05, 'metal')
  }
  box('#18385d', 0, 3.03, 6.87, 4.06, .67, .12)
  b.sign('↑    电 梯    ELEVATORS', 0, 3.03, 6.95, 3.93, .42, '#ffffff')
  b.sign(floor === 1 ? '↑    出 口    EXIT' : floor + 'F   ' + BUILDINGS[building].name, 0, 3.03, 6.79, 3.93, .42, '#ffffff', '', Math.PI)
  box('#48677f', 0, 3.28, 13.67, 78, .1, .19, 'metal')
  for (const side of [-1, 1]) {
    const active = selected.building === building && selected.floor === floor && side * ROOM_X[selected.slot] > 0
    const dir = side > 0 ? 'C · D 区' : 'A · B 区'
    const label = active ? selected.name : dir
    const x = side * 4.7
    box('#15385b', x, 2.98, -.14, 4.25, .68, .118)
    b.sign((side < 0 ? '←  ' : '') + label + (side > 0 ? '  →' : ''), x, 2.978, -.068, 4.02, .479, '#ffffff')
    for (const dx of [-1.83, 1.83]) box('#81888a', x + dx, 3.382, -.14, .032, .196, .038, 'metal')
    const yaw = -side * Math.PI / 2
    for (let i = 0; i < 3; i++) {
      const u = side * (7.94 + i * 10.97)
      box('#15385b', u, 2.969, .29, .129, .491, 3.41)
      b.sign('↑   ' + (i === 0 ? label : dir), u - side * .07, 2.969, .29, 3.35, .347, '#ffffff', '', yaw)
      b.sign('↑   电梯厅', u + side * .07, 2.969, .29, 3.35, .347, '#ffffff', '', -yaw)
      for (const dz of [-1.2, 1.78]) box('#81888a', u, 3.309, dz, .032, .26, .032, 'metal')
    }
  }
  return b.finish()
}


// 始终在行进方向前方地面绘制一小段箭头，转身或偏离时重新计算。
function arrows() {
  const b = builder()
  for (const side of [-1, 1]) {
    for (let i = 0; i < 3; i++) {
      b.box('#134062', .166 * side, 0, -.529 * i, .491, .011, .151, 'lamp', -side * .628)
      b.box('#50e8e2', .166 * side, .008, -.529 * i, .437, .012, .109, 'lamp', -side * .628)
    }
  }
  return b.finish()
}

const walkKeys = new Set(['KeyW', 'KeyA', 'KeyS', 'KeyD', 'KeyE', 'ArrowUp', 'ArrowDown',
  'ArrowLeft', 'ArrowRight', 'PageUp', 'PageDown', 'ShiftLeft', 'ShiftRight'])

export function createWalk(scene, canvas, invalidate, options) {
  const { rows, selected, origin, exterior, lighting, evening, onStatus, reduced } = options
  const journey = createJourney(selected, origin)
  const state = journey.state
  const camera = new PerspectiveCamera(65, 1, .042, 680)
  camera.rotation.order = 'YXZ'
  const tile = floorReflection()
  const lamp = new PointLight(0xfff4e7, 6.5, 11, 2)
  const corridor = new PointLight(0xfffaf3, 18, 16, 2)
  const markers = arrows()
  scene.add(tile, lamp, corridor, markers)
  const ray = new Raycaster()
  const keys = new Set()
  const stick = { side: 0, forward: 0 }
  let interior, lift, callPanel, drag
  let canCall = false
  let canChoose = false
  let level, building, litInside
  let previous = 0
  let active = false
  let paused = false
  const { shells, doors, lobbies } = exterior
  const abort = new AbortController()

  function clearFloor() {
    if (interior) disposeModel(interior)
    if (lift) disposeModel(lift.cabin)
    lift = interior = callPanel = null
  }
  function prepareFloor(next, n) {
    clearFloor()
    building = next
    level = n
    const x = BUILDINGS[next].x
    interior = buildInterior(next, n, rows, selected, null, true)
    interior.add(ceiling(next, n, selected))
    interior.position.set(x, (n - 1) * STOREY, 0)
    callPanel = interior.getObjectByName('public-lift-call')
    lift = liftCabin(next)
    lift.cabin.position.x = x
    tile.position.set(x, interior.position.y + .109, 5.44)
    scene.add(interior, lift.cabin)
  }

  function syncScene() {
    const { x, z, y, floor, yaw, pitch } = state
    const nearest = nearestBuilding(x)
    const mid = BUILDINGS[nearest].x
    const near = z < 37 && Math.abs(x - mid) < 26 || z < 14
    const inside = z <= 14.2
    // 出发时先准备目标楼的大厅。跨楼时沿用刚经过的楼层，接近另一栋再切换。
    const next = near ? nearest : building || selected.building
    const changed = next !== building || level !== floor
    if (changed) prepareFloor(next, floor)
    for (const key of Object.keys(shells)) {
      shells[key].visible = key !== building || (floor === 1 && state.lift !== 'riding')
      lobbies[key].visible = key !== building
      doors[key].forEach((p, i) => { p.position.x = (i ? 1 : -1) * (1.018 + state.entrances[key] * 2.018) })
    }
    if (lift) {
      lift.cabin.position.y = y
      lift.sync(state.open, state.indicator, state.arrival)
      callPanel.material.color.set(state.lift === 'closed' ? '#a3ddff' : '#ffce69')
      interior.visible = state.lift !== 'riding'
    }
    if (changed || litInside !== inside) {
      lighting.set(evening, inside, true, inside ? mid : 47, y)
      litInside = inside
    }
    tile.visible = inside && z > -3 && state.lift !== 'riding'
    // 保持点光源数量不变，避免走近楼门时整个院区重新编译着色器。
    lamp.intensity = near ? 6.5 : 0
    corridor.intensity = near ? 18 : 0
    lamp.position.set(x + .75, y + (z < -3 ? 2.36 : 3.21), z - .22)
    corridor.position.set(x - Math.sin(yaw) * 6.6, y + 3.18, z - Math.cos(yaw) * 6.6)
    const bob = reduced ? 0 : Math.sin(state.stride * 7.8) * .014
    camera.position.set(x, y + 1.661 + bob, z)
    camera.rotation.set(pitch, yaw, 0, 'YXZ')
    const info = journey.status()
    canCall = info.call
    canChoose = info.cabin && state.lift === 'open'
    if (!canCall && !canChoose && canvas.style.cursor) canvas.style.cursor = ''
    const [u, v] = info.point
    const angle = Math.atan2(x - u, z - v)
    const reach = Math.max(3.5, 2.4 + 1.52 / Math.tan(Math.max(.22, camera.fov * Math.PI / 360 - pitch)))
    const dist = Math.min(reach, Math.hypot(x - u, z - v) - .76)
    markers.visible = !!info.points.length && !info.cabin && dist > .9
    markers.position.set(x - Math.sin(angle) * dist, y + .168, z - Math.cos(angle) * dist)
    markers.rotation.y = angle
    onStatus({ ...info, x, z, yaw })
  }

  function update(time) {
    const dt = previous && active ? (time - previous) / 1000 : 1 / 60
    previous = time
    const down = code => +keys.has(code)
    const input = {
      forward: down('KeyW') + down('ArrowUp') - down('KeyS') - down('ArrowDown') + stick.forward,
      side: down('KeyD') - down('KeyA') + stick.side,
      turn: down('ArrowLeft') - down('ArrowRight'),
      look: down('PageUp') - down('PageDown'),
      fast: keys.has('ShiftLeft') || keys.has('ShiftRight')
    }
    active = !paused && (journey.advance(dt, input) || !!(input.forward || input.side || input.turn || input.look))
    syncScene()
    if (active) invalidate()
  }
  function resize(width, height) {
    camera.aspect = width / height
    camera.fov = camera.aspect < 1 ? Math.min(98, Math.max(83, 360 / Math.PI * Math.atan(.44 / camera.aspect)))
      : Math.max(56, Math.min(67, 360 / Math.PI * Math.atan(1.49 / camera.aspect)))
    camera.updateProjectionMatrix()
  }

  function command(action, value) {
    if (action === 'toggle') journey.toggleAuto()
    if (action === 'speed') state.speed = state.speed === 1 ? 2 : 1
    if (action === 'gate') journey.reset(true)
    if (action === 'call') journey.callLift()
    if (action === 'floor') {
      if (value !== journey.status().next) journey.stop()
      journey.chooseFloor(value)
    }
    if (action === 'stick') Object.assign(stick, value)
    if (action === 'face') {
      const [x, z] = journey.status().point
      state.yaw = Math.atan2(state.x - x, state.z - z)
      state.pitch = 0
    }
    invalidate()
  }

  function press(event) {
    if (event.ctrlKey || event.altKey || event.metaKey || !walkKeys.has(event.code)) return
    event.preventDefault()
    if (event.code === 'KeyE' && !event.repeat) journey.operate()
    else keys.add(event.code)
    invalidate()
  }
  function pointerDown(event) {
    if (event.button !== 0 || drag) return
    canvas.setPointerCapture(event.pointerId)
    drag = { id: event.pointerId, x: event.clientX, y: event.clientY, yaw: state.yaw, pitch: state.pitch }
  }
  function pointerMove(event) {
    if (!drag) {
      if (event.pointerType === 'mouse' && (canCall || canChoose)) {
        canvas.style.cursor = liftAction(event) ? 'pointer' : ''
      }
      return
    }
    if (event.pointerId !== drag.id) return
    if (!drag.moved && Math.hypot(event.clientX - drag.x, event.clientY - drag.y) < 4) return
    drag.moved = true
    canvas.style.cursor = ''
    journey.stop()
    state.faceExit = false
    const sensitivity = event.pointerType === 'touch' ? .0085 : .0052
    state.yaw = drag.yaw + (event.clientX - drag.x) * sensitivity
    state.pitch = Math.max(-1.16, Math.min(1.27, drag.pitch + (event.clientY - drag.y) * sensitivity))
    invalidate()
  }
  function liftAction(event) {
    if (!lift || (!canCall && !canChoose)) return null
    const rect = canvas.getBoundingClientRect()
    ray.setFromCamera({
      x: 2 * (event.clientX - rect.left) / rect.width - 1,
      y: 1 - 2 * (event.clientY - rect.top) / rect.height
    }, camera)
    if (canCall) {
      return ray.intersectObject(callPanel, false).length || lift.hitsDoor(ray) ? ['call'] : null
    }
    const floor = lift.floorAt(ray)
    return floor && floor !== state.floor ? ['floor', floor] : null
  }
  function pointerUp(event) {
    if (!drag || event.pointerId !== drag.id || drag.moved) return
    const action = liftAction(event)
    if (action) command(...action)
  }
  let bgTimer = 0
  let bgPrevious = 0
  function stopBackground() {
    if (bgTimer) {
      window.clearInterval(bgTimer)
      bgTimer = 0
    }
    bgPrevious = 0
  }
  function stepBackground() {
    if (!document.hidden) return stopBackground()
    const now = performance.now()
    const dt = bgPrevious ? Math.min(.3, (now - bgPrevious) / 1000) : 1 / 60
    bgPrevious = now
    active = journey.advance(dt, {})
    syncScene()
    if (!active) stopBackground()
  }
  function startBackground() {
    if (bgTimer || !document.hidden) return
    bgPrevious = performance.now()
    bgTimer = window.setInterval(stepBackground, 50)
  }
  // 失焦或切后台只清理手动按键与拖拽，不打断已开启的自动带路。
  function clearInput() {
    drag = null
    keys.clear()
    stick.forward = stick.side = 0
  }
  function listen(target, type, fn) {
    target.addEventListener(type, fn, { signal: abort.signal })
  }
  listen(window, 'keydown', press)
  listen(window, 'keyup', event => keys.delete(event.code))
  listen(window, 'blur', clearInput)
  listen(document, 'visibilitychange', () => {
    paused = document.hidden
    if (paused) {
      clearInput()
      if (state.auto || active) startBackground()
    } else {
      stopBackground()
      previous = 0
      invalidate()
    }
  })
  listen(canvas, 'pointerdown', pointerDown)
  listen(canvas, 'pointermove', pointerMove)
  listen(canvas, 'pointerup', pointerUp)
  listen(canvas, 'lostpointercapture', () => { drag = null })

  function dispose() {
    stopBackground()
    abort.abort()
    canvas.style.cursor = ''
    clearFloor()
    for (const key of Object.keys(shells)) {
      shells[key].visible = lobbies[key].visible = true
      doors[key].forEach((p, i) => { p.position.x = (i ? 1 : -1) * 1.018 })
    }
    lamp.removeFromParent()
    corridor.removeFromParent()
    disposeModel(markers)
    tile.removeFromParent()
    tile.geometry.dispose()
    tile.dispose()
  }
  return { camera, update, resize, command, dispose }
}
