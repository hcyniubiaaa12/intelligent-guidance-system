import { PCFShadowMap, PerspectiveCamera, Scene, Vector3, WebGLRenderer } from 'three'
import { lightHospital } from './lighting'
import { createOcclusion } from './occlusion'
import { OrbitControls } from 'three/addons/controls/OrbitControls.js'
import { builder, disposeModel } from './geometry'
import { buildExterior } from './exterior'
import { createWalk } from './walk'
import { buildInterior, drawLine } from './interior'
import { BUILDINGS, ROOM_X, STOREY, hasRoom } from '../../../utils/hospitalLocation'

function pinDepth(row) {
  if (row.building === 'emergency') return row.floor > 4 ? 13.6 : 15
  return row.floor === 7 ? 3.85 : 16.3
}

function facadeHighlight(row, route) {
  const b = builder()
  const outside = route?.lines.find(line => !line.building)
  if (outside) drawLine(b, outside, true, 3.45)
  const x = BUILDINGS[row.building].x + ROOM_X[row.slot]
  const y = (row.floor - 1) * STOREY + 2.2
  const z = pinDepth(row)
  const width = 4.86
  b.box('#029bff', x, y, z, width, 3.9, .17, 'tint')
  for (const s of [-1, 1]) {
    b.box('#00caff', x, y + s * 1.95, z + .1, width, .13, .1, 'lamp')
    b.box('#00caff', x + s * width / 2, y, z + .1, .13, 3.9, .1, 'lamp')
  }
  return b.finish()
}

export function createHospital(host, rows, onSelect, onLost, onStatus) {
  const canvas = document.createElement('canvas')
  const context = canvas.getContext('webgl2', { antialias: true, alpha: true })
  if (!context) throw new Error('WebGL 2 unavailable')
  const renderer = new WebGLRenderer({ canvas, context, antialias: true, alpha: true })
  const scene = new Scene()
  const camera = new PerspectiveCamera(31, 1, .25, 1200)
  const controls = new OrbitControls(camera, canvas)
  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)')
  const compact = window.matchMedia('(max-width: 835px), (max-height: 795px)')
  const lighting = lightHospital(scene, renderer, invalidate)
  const occlusion = createOcclusion(renderer)
  const pins = []
  let active, routeLine, focusNext = false, evening = false
  let exterior, model, floor, frame, walk, disposed = false
  let radius = 120
  let width = 0
  let height = 0
  let ratio = 1
  let tween, overlays, skyline
  let street = false
  let building = 'outpatient'
  let campusView = true
  let skyReady = false
  const axis = new Vector3(0, 1, 0)

  function resize() {
    width = host.clientWidth
    height = host.clientHeight
    if (!width || !height) return
    camera.aspect = width / height
    camera.updateProjectionMatrix()
    // 限制高分屏绘制面积，普通显示器略微超采样以减少窗框和导向线锯齿。
    ratio = Math.min(Math.max(walk ? 1 : 1.15, devicePixelRatio), walk ? 1.35 : 1.75, Math.sqrt((walk ? 1480000 : 2400000) / (width * height)))
    overlays = null
    for (const pin of pins) pin.width = 0
    if (walk) {
      walk.resize(width, height)
      invalidate()
    } else if (street) {
      if (!tween) setFov(camera.aspect < 1 ? 81 : 69)
      invalidate()
    } else reset(false, floor !== undefined)
  }

  function setFov(value) {
    if (value === camera.fov) return
    camera.fov = value
    camera.updateProjectionMatrix()
  }

  function moveTo(position, target, animate = true, fov = camera.fov) {
    controls.enableDamping = false
    controls.update()
    if (animate && !reduced.matches) {
      tween = {
        start: performance.now(), from: camera.position.clone(), look: controls.target.clone(),
        startFov: camera.fov, fov, position, target
      }
    } else {
      tween = null
      setFov(fov)
      camera.position.copy(position)
      controls.target.copy(target)
      controls.update()
    }
    invalidate()
  }

  function reset(animate = true, preserve = false, frameRoute = false) {
    const previous = radius
    street = false
    const inside = !!floor
    const small = compact.matches
    const entire = !inside && campusView
    const emergency = building === 'emergency'
    const fov = inside ? 31 : entire ? 49 : 53
    const fitWidth = (inside ? 89 : entire ? 192 : emergency ? 114 : 102) / Math.max(.2, camera.aspect * (small ? .95 : .91))
    const reserved = inside ? (small ? (height < 280 ? 70 : 92) : 66)
      : small && camera.aspect > 1.7 ? 75 : 27
    const fitHeight = (inside ? 43 : entire ? 97 : emergency ? 99 : 59) * height / Math.max(100, height - reserved)
    radius = Math.max(fitWidth, fitHeight) / (2 * Math.tan(Math.PI * fov / 360))
    controls.minDistance = inside ? 12 : 37
    controls.maxDistance = Math.max(radius * 1.7, 145)
    controls.maxPolarAngle = inside ? Math.PI * .41 : Math.PI * .496
    controls.minPolarAngle = .06
    controls.cursor.set(inside ? 0 : entire ? 47 : BUILDINGS[building].x, 0, 0)
    controls.maxTargetRadius = inside ? 53 : 110
    // 展开、收起科室列表或转屏时，保留用户已经旋转过的角度和当前焦点。
    if (preserve) {
      const target = (tween?.target || controls.target).clone()
      const offset = (tween?.position || camera.position).clone().sub(target)
      const position = offset.multiplyScalar(radius / previous).add(target)
      // 切楼时路线栏可能换行。只修正终点，保留当前帧和剩余的过渡时间。
      if (tween) {
        tween.position = position
        tween.fov = fov
        return invalidate()
      }
      return moveTo(position, target, false, fov)
    }
    // 竖屏优先框住整段步行路线，避免电梯和目标科室挤成一个点。重置仍显示整层。
    if (inside && frameRoute && routeLine && camera.aspect < 1.15) {
      const xs = routeLine.points.map(([x]) => x)
      const left = Math.min(...xs)
      const right = Math.max(...xs)
      const center = new Vector3((left + right) * .5, 0, .5)
      const span = Math.max(35, (right - left + 18) / camera.aspect, 35 * height / Math.max(100, height - 145))
      const length = Math.min(radius, span / (2 * Math.tan(Math.PI * fov / 360)))
      return moveTo(new Vector3(.078, 1.41, .99).setLength(length).add(center), center, animate, fov)
    }
    const interiorZ = small && height < 288 ? -1 : 2.5
    const look = inside ? new Vector3(small ? 0 : 2, 0, interiorZ)
      : new Vector3(entire ? 47 : BUILDINGS[building].x, entire ? 23 : emergency ? 30 : 12, 5)
    const offset = inside ? new Vector3(.13, 1.3, .98) : entire ? new Vector3(-.17, camera.aspect < 1 ? .4 : .228, 1) : new Vector3(.32, .11, 1)
    moveTo(offset.setLength(radius).add(look), look, animate, fov)
  }

  function focusRoom(row) {
    if (!hasRoom(row) || row.floor !== floor || row.building !== building) return
    const look = new Vector3(ROOM_X[row.slot], 1.25, -4.6)
    const distance = Math.max(24, 19 / camera.aspect)
    moveTo(look.clone().add(new Vector3(.035, .86, 1).setLength(distance)), look)
  }

  function control(action) {
    if (action === 'reset' || action === 'building') {
      campusView = action === 'reset'
      return reset()
    }
    if (action === 'focus') return focusRoom(active)
    if (action === 'entrance') {
      // 从落客区对面看向玻璃雨棚，采用接近人眼的高度和广角透视。
      street = true
      controls.minDistance = 18
      controls.maxPolarAngle = Math.PI * .68
      const portrait = camera.aspect < 1
      const x = BUILDINGS[building].x
      const eye = new Vector3(x + (portrait ? 2.1 : 4.6), 1.73, 32.4)
      const look = new Vector3(x + (portrait ? 0 : -3), 10.7, 14.2)
      return moveTo(eye, look, true, portrait ? 81 : 69)
    }
    if (action === 'plan') {
      const look = new Vector3(0, 0, 0)
      return moveTo(look.clone().add(new Vector3(0, 1, .06).setLength(radius)), look)
    }
    const offset = camera.position.clone().sub(controls.target)
    if (action === 'left' || action === 'right') offset.applyAxisAngle(axis, (action === 'left' ? -1 : 1) * Math.PI / 6)
    else offset.multiplyScalar(action === 'in' ? .8 : 1.25)
    offset.clampLength(controls.minDistance, controls.maxDistance)
    moveTo(offset.add(controls.target), controls.target.clone())
  }

  function setEvening(value) {
    evening = value
    lighting.set(value, !!floor, !!walk)
    invalidate()
  }

  function pin(row, point, primary, origin = false) {
    const el = document.createElement('button')
    el.type = 'button'
    el.className = 'p-scene__pin' + (origin ? ' is-origin' : primary ? ' is-active' : '')
    el.textContent = floor ? (origin ? '起 · ' : '') + row.name : BUILDINGS[row.building].name + ' ' + row.floor + 'F · ' + row.name
    el.title = floor ? '近看' + row.name : '进入' + row.floor + '楼'
    el.addEventListener('click', () => {
      if (floor && primary) return focusRoom(row)
      focusNext = !!floor
      onSelect(row)
    })
    host.appendChild(el)
    pins.push({ el, point, primary, origin })
  }

  // 工具栏在横屏和竖屏的位置不同，只在切换场景、布局或尺寸时重新测量。
  function overlayBounds() {
    const view = host.getBoundingClientRect()
    const sx = width / view.width
    const sy = height / view.height
    return Array.from(host.parentElement.children)
      .filter(el => el !== host && el.offsetWidth)
      .map(el => {
        const rect = el.getBoundingClientRect()
        return {
          x: (rect.left - view.left + rect.width / 2) * sx, half: rect.width * sx / 2,
          top: (rect.top - view.top) * sy, bottom: (rect.bottom - view.top) * sy
        }
      })
  }

  // 按实际文字宽度分行避让，连线末端保持在诊室门口的投影点上。
  function projectPins() {
    overlays ??= overlayBounds()
    const occupied = [...overlays]
    const small = compact.matches
    const far = camera.position.distanceTo(controls.target) > 72 && (width < 684 || height < 325)
    const top = small ? (height < 288 ? 38 : 44) : 7
    const right = width - (small ? 6 : 81)
    for (const pin of pins) {
      const { el, point, primary, origin } = pin
      const p = point.clone().project(camera)
      const x = (p.x + 1) * width / 2
      const y = (1 - p.y) * height / 2
      if (p.z > 1 || p.z < -1 || x < 0 || x > width || y < 0 || y > height ||
          (!floor && camera.position.z < point.z) || (!primary && !origin && far)) {
        el.hidden = true
        continue
      }
      if (!pin.width) {
        el.hidden = false
        pin.width = el.offsetWidth
        pin.height = el.offsetHeight
      }
      const half = pin.width / 2
      let center = Math.max(half + 6, Math.min(right - half, x))
      let bottom = Math.min(height - 59, y - 22)
      if ((primary || origin) && bottom < top + pin.height && y >= top + pin.height + 4) bottom = top + pin.height
      const hits = (box, at) => Math.abs(box.x - at) < half + box.half + 5 &&
        bottom > box.top - 5 && bottom - pin.height < box.bottom + 5
      for (let level = 0; level < occupied.length; level++) {
        const collision = occupied.find(box => hits(box, center))
        if (!collision) break
        // 矮屏上方还有楼栋切换栏。上下空间不足时给起终点找一个横向空位，连线仍指向原来的门。
        if ((primary || origin) && collision.top - 6 < top + pin.height) {
          const options = occupied.flatMap(box => [box.x - box.half - half - 6, box.x + box.half + half + 6])
          const room = options.filter(at => at >= half + 6 && at <= right - half &&
            !occupied.some(box => hits(box, at))).sort((a, b) => Math.abs(a - x) - Math.abs(b - x))[0]
          if (room != null) {
            center = room
            break
          }
        }
        bottom = collision.top - 6
      }
      const hide = bottom < top + pin.height || (!primary && !origin && y - bottom > 130)
      el.hidden = hide
      if (hide) continue
      occupied.push({ x: center, half, top: bottom - pin.height, bottom })
      const dx = center - x
      const dy = y - bottom
      el.style.left = x + 'px'
      el.style.top = y + 'px'
      el.style.setProperty('--offset-x', dx + 'px')
      el.style.setProperty('--offset-y', dy + 'px')
      el.style.setProperty('--stem-length', Math.hypot(dx, dy) + 'px')
      el.style.setProperty('--stem-angle', Math.atan2(dx, dy) + 'rad')
    }
  }

  function clearView() {
    if (model) disposeModel(model)
    model = null
    for (const p of pins) p.el.remove()
    pins.length = 0
    overlays = null
  }

  function ensureExterior() {
    if (exterior) return exterior
    exterior = buildExterior()
    scene.add(exterior.campus)
    skyline = exterior.campus.getObjectByName('district').children.filter(o => o.userData.direction != null)
    return exterior
  }

  function update({ selected, floor: next, building: wing, route, origin }, walking = false) {
    const leaving = !!walk
    if (walk) {
      walk.dispose()
      walk = null
    }
    // 两栋楼共用院区外景。切换楼栋时保留当前镜头，由 focusBuilding 从这里平移。
    const sceneChanged = next !== floor || (next !== 0 && wing !== building) || leaving
    const switched = active?.id !== selected.id
    active = selected
    clearView()
    floor = next
    building = wing
    controls.enabled = !walking
    if (walking || !floor) ensureExterior()
    if (exterior) exterior.campus.visible = walking || !floor
    if (walking) {
      tween = null
      street = false
      for (const block of skyline) block.visible = true
      walk = createWalk(scene, canvas, invalidate, {
        selected, origin, rows, exterior, lighting, evening, onStatus, reduced: reduced.matches
      })
      canvas.setAttribute('aria-label', '第一人称医院漫游，使用方向键或触屏摇杆走动，拖动环视')
      resize()
      return
    }
    canvas.setAttribute('aria-label', '三维医院院区，拖动旋转，滚轮或双指缩放')
    routeLine = route?.lines.find(line => line.floor === floor && line.building === building)
    if (floor) {
      model = buildInterior(building, floor, rows, selected, route)
      const shown = new Set()
      for (const row of [selected, origin, ...rows]) {
        if (row?.building === building && row.floor === floor && hasRoom(row) && !shown.has(row.slot)) {
          shown.add(row.slot)
          pin(row, new Vector3(ROOM_X[row.slot], 3.38, -3.12), row.id === selected.id, row.id === origin?.id)
        }
      }
    } else if (hasRoom(selected)) {
      model = facadeHighlight(selected, route)
      pin(selected, new Vector3(BUILDINGS[selected.building].x + ROOM_X[selected.slot],
        (selected.floor - 1) * STOREY + 2.4, pinDepth(selected) + .2), true)
    }
    pins.sort((a, b) => Number(b.primary) - Number(a.primary) || Number(b.origin) - Number(a.origin))
    if (model) scene.add(model)
    setEvening(evening)
    if (leaving) resize()
    if (sceneChanged) {
      if (!floor && !leaving) campusView = true
      reset(false, false, true)
    } else if (floor && (switched || focusNext)) {
      const closeUp = camera.position.distanceTo(controls.target) < radius * .6
      if (focusNext || (closeUp && hasRoom(active))) focusRoom(active)
      else reset(true, false, true)
    }
    focusNext = false
  }

  // 交互结束后停止渲染，不让静止模型常驻 GPU 帧循环。
  function invalidate() {
    if (!frame && !disposed) frame = requestAnimationFrame(render)
  }
  function draw(eye) {
    if (occlusion) occlusion.render(scene, eye, !!walk)
    else renderer.render(scene, eye)
  }
  function render(time) {
    frame = 0
    if (disposed || !width || !height || !skyReady) return
    // 修改画布尺寸会清空 WebGL 缓冲。和绘制放在同一帧，换楼或改变路线栏高度时不闪白。
    if (canvas.width !== Math.floor(width * ratio) || canvas.height !== Math.floor(height * ratio) ||
        renderer.getPixelRatio() !== ratio) renderer.setDrawingBufferSize(width, height, ratio)
    if (walk) {
      walk.update(time)
      draw(walk.camera)
      return
    }
    if (tween) {
      const t = Math.min(1, Math.max(0, (time - tween.start) / 380))
      const k = 1 - (1 - t) ** 3
      setFov(tween.startFov + (tween.fov - tween.startFov) * k)
      camera.position.lerpVectors(tween.from, tween.position, k)
      controls.target.lerpVectors(tween.look, tween.target, k)
      if (t === 1) tween = null
      else invalidate()
    }
    controls.enableDamping = !tween && !reduced.matches
    if (street) {
      const range = camera.position.distanceTo(controls.target)
      controls.maxPolarAngle = Math.acos(Math.max(-.54, (.8 - controls.target.y) / range))
    }
    controls.update()
    // 竖屏或远距离环绕时隐藏相机与院区之间的远景街区。
    if (!floor) {
      lighting.reflect(exterior.campus, model)
      lighting.fogDistance(camera.position.distanceTo(controls.target))
      const direction = Math.atan2(camera.position.z, camera.position.x - 47)
      for (const block of skyline) block.visible = Math.cos(block.userData.direction - direction) < .35
    }
    draw(camera)
    projectPins()
  }
  function start() { tween = null; invalidate() }
  function lost(event) { event.preventDefault(); onLost() }
  const observer = new ResizeObserver(resize)

  function dispose() {
    if (disposed) return
    disposed = true
    observer.disconnect()
    cancelAnimationFrame(frame)
    canvas.removeEventListener('webglcontextlost', lost)
    walk?.dispose()
    controls.dispose()
    clearView()
    if (exterior) disposeModel(exterior.campus)
    lighting.dispose()
    occlusion?.dispose()
    renderer.dispose()
    if (!context.isContextLost()) context.getExtension('WEBGL_lose_context')?.loseContext()
    canvas.remove()
  }

  try {
    controls.rotateSpeed = .57
    controls.dampingFactor = .12
    controls.screenSpacePanning = false
    controls.maxTargetRadius = 53
    controls.addEventListener('start', start)
    controls.addEventListener('change', invalidate)
    renderer.debug.checkShaderErrors = false
    renderer.shadowMap.enabled = true
    renderer.shadowMap.autoUpdate = false
    renderer.shadowMap.type = PCFShadowMap
    canvas.setAttribute('role', 'img')
    canvas.addEventListener('webglcontextlost', lost)
    host.appendChild(canvas)
    observer.observe(host)
    resize()
    lighting.whenSky(false, 250).then(() => {
      if (disposed) return
      skyReady = true
      lighting.set(evening, !!floor, !!walk)
      invalidate()
    })
    return { control, update, dispose, setEvening, walkCommand: (action, value) => walk?.command(action, value) }
  } catch (err) {
    dispose()
    throw err
  }
}
