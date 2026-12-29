import {
  BufferAttribute,
  BufferGeometry,
  Mesh,
  OrthographicCamera,
  Raycaster,
  Scene,
  ShaderMaterial,
  Vector2,
  WebGLRenderer,
  DoubleSide
} from 'three'
import {
  createProjection, createZoom, framing, fullBody, hitRegion, maskFor,
  projectedRegions, refineRegion, regions, restingAngle, viewAngle
} from './projection'
import { focusOf } from '../../../utils/visitIndex.js'

function loadMesh(buffer) {
  const [size, count] = new Uint32Array(buffer, 0, 2)
  const vertices = Float32Array.from(new Int16Array(buffer, 8, size * 3), (v) => v / 3000)
  const faces = new Uint16Array(buffer, 8 + size * 6, count)
  const part = Float32Array.from(new Uint8Array(buffer, 8 + size * 6 + count * 2, size), (v) => v / 80)
  const geometry = new BufferGeometry()
  geometry.setAttribute('position', new BufferAttribute(vertices, 3))
  geometry.setAttribute('piece', new BufferAttribute(part, 1))
  geometry.setIndex(new BufferAttribute(faces, 1))
  geometry.computeVertexNormals()
  // Subtle contact shading in the small recesses of the porcelain surface.
  const normals = geometry.attributes.normal.array
  const bend = new Float32Array(size)
  const valence = new Float32Array(size)
  for (let i = 0; i < count; i++) {
    const v = faces[i],
      u = faces[i % 3 === 2 ? i - 2 : i + 1]
    const a = v * 3,
      b = u * 3
    const dx = vertices[b] - vertices[a],
      dy = vertices[b + 1] - vertices[a + 1],
      dz = vertices[b + 2] - vertices[a + 2]
    const d = Math.hypot(dx, dy, dz)
    if (!d) continue
    bend[v] += (dx * normals[a] + dy * normals[a + 1] + dz * normals[a + 2]) / d
    valence[v]++
  }
  geometry.setAttribute(
    'recess',
    new BufferAttribute(
      bend.map((n, i) => Math.max(0, Math.min(0.22, (n * 1.28) / (valence[i] || 1)))),
      1
    )
  )
  return geometry
}
// 近景已选部位和正在预览的部位各自投影。两者可以同时出现，只有选中区带描边。
const neutral = { centers: [[0, 0, 0]], radius: [1, 1, 1] }
function patchFor(id) {
  const { centers, radius } = regions[id] || neutral
  return { first: centers[0], second: centers[1] || centers[0], radius }
}

function porcelain() {
  const shared = `
    struct Patch { vec3 first; vec3 second; vec3 radius; };
    uniform Patch selected, preview;
    varying vec3 n, p;
    varying float a, ao;
    varying vec3 selectedA, selectedB, previewA, previewB;
  `
  return new ShaderMaterial({
    side: DoubleSide,
    uniforms: {
      target: { value: 0 },
      mixFocus: { value: 0 },
      selected: { value: patchFor('') },
      preview: { value: patchFor('') },
      accent: { value: 0 },
      hoverTarget: { value: 0 },
      hoverMix: { value: 0 },
      neckline: { value: 0 }
    },
    vertexShader: shared + `
      attribute float piece, recess;
      void main() {
        n = normalMatrix * normal;
        p = position;
        a = piece;
        ao = recess;
        mat3 rot = mat3(modelViewMatrix);
        selectedA = rot * (p - selected.first);
        selectedB = rot * (p - selected.second);
        previewA = rot * (p - preview.first);
        previewB = rot * (p - preview.second);
        gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.);
      }
    `,
    fragmentShader: shared + `
      uniform float target, mixFocus, accent, hoverTarget, hoverMix, neckline;
      float band(float y, float lo, float hi) {
        return smoothstep(lo-.34, lo+.11, y) * (1.-smoothstep(hi-.11, hi+.34, y));
      }

      // 全身图悬停与近景共用轮廓，避免选区在镜头推进时改变。
      float area(float key) {
        float arm = band(a, .64, 1.21);
        float front = smoothstep(-.42,.34,p.z);
        float trunk = (1.-arm) * smoothstep(-.7, 1.36, p.y) * front;
        if (key == 1.) return smoothstep(6.00, 6.39, p.y + neckline);
        if (key == 2.) return 1.-smoothstep(.73,1.13,length((p.xy-vec2(0.,5.47))/vec2(2.25,.99)));
        if (key == 3.) return trunk * (1.-smoothstep(.82,1.16,length((p.xy-vec2(0.,4.03))/vec2(1.65,1.16))));
        if (key == 4.) return trunk * (1.-smoothstep(.87,1.21,length((p.xy-vec2(0.,1.98))/vec2(1.34,1.33))));
        if (key == 5.) return arm;
        if (key == 6.) return (1.-arm) * band(p.y,-7.32,-.22-.42*abs(p.x));
        if (key == 7.) return (1.-arm) * (1.-front) * (1.-smoothstep(.85,1.18,length((p.xy-vec2(0.,2.58))/vec2(1.55,2.53))));
        if (key == 9.) return (1.-arm) * (1.-smoothstep(.86,1.11,length((p.xy-vec2(0.,2.94))/vec2(1.63,2.32))));
        if (key == 10.) return 1.-smoothstep(-7.45,-6.83,p.y);
        return 0.;
      }

      // 只用连续的屏幕距离计算描边宽度，再按深度剔除背面的标记。
      vec2 zone(vec3 one, vec3 two, vec3 radius) {
        float da = length(one.xy / radius.xy), db = length(two.xy / radius.xy);
        float d = min(da, db);
        float depth = abs(da <= db ? one.z : two.z) / radius.z;
        float pixel = clamp(fwidth(d), .004, .115);
        float line = 1.-smoothstep(.55*pixel, 2.1*pixel, abs(d-1.));
        return vec2(1.-smoothstep(.62,.99,d), line) * (1.-smoothstep(.87,1.,depth));
      }

      void main() {
        vec3 N = normalize(n) * (gl_FrontFacing ? 1. : -1.);
        float L = dot(N,normalize(vec3(-.3,.88,.67)));
        float rim = pow(max(0.,1.-abs(N.z)),2.2);
        float soft = smoothstep(-.79,.97,L);
        vec3 col = mix(vec3(.608,.591,.580),vec3(.93,.916,.904),soft*.92+.07);
        col += .012 * pow(max(0.,dot(N,normalize(vec3(-.48,.59,1.55)))),12.);
        col += rim*.084 + max(0.,N.x)*.012;
        col -= ao*.78;
        col -= .054*exp(-(p.y-5.94)*(p.y-5.94)*5.5225)*exp(-p.x*p.x*2.1)*smoothstep(.02,.45,p.z);
        col *= .97+.03*smoothstep(-8.75,-7.45,p.y);

        vec3 shadow = vec3(.055,.161,.333) + vec3(.019,.022,.028)*soft + rim*vec3(.39,.36,.32);
        vec3 body = mix(col, mix(shadow,col,area(target)), mixFocus);
        vec2 chosen = zone(selectedA,selectedB,selected.radius) * accent * mixFocus;
        float hover = hoverTarget > 0. ? area(hoverTarget) : zone(previewA,previewB,preview.radius).x;
        vec3 peach = col * vec3(1.012,.921,.865);
        body = mix(body,peach,max(chosen.x,hover*hoverMix));
        body = mix(body,vec3(.534,.396,.35),chosen.y*.81);
        gl_FragColor = vec4(body,1.);
      }
    `
  })
}

export function createFigure(canvas, root, buffer, { select, point, side, fail, picker = false, back = false }) {
  const reduced = matchMedia('(prefers-reduced-motion: reduce)')
  const compact = matchMedia('(max-width: 820px)')
  const context = canvas.getContext('webgl2', { alpha: true, antialias: true })
  if (!context) throw new Error('WebGL unavailable')
  const renderer = new WebGLRenderer({ canvas, context, alpha: true, antialias: true })
  renderer.setPixelRatio(Math.min(2.25, Math.max(picker ? 1 : 1.5, devicePixelRatio || 1)))
  const scene = new Scene(),
    camera = new OrthographicCamera(-10, 10, 10, -10, 0.5, 94)
  camera.position.set(0, 0, 36)
  const geo = loadMesh(buffer),
    mat = porcelain(),
    model = new Mesh(geo, mat)
  scene.add(model)
  const ray = new Raycaster(),
    mouse = new Vector2()
  const project = createProjection(root, picker)
  const input = picker ? root : canvas
  let width = 1,
    height = 1,
    renderHeight = 1,
    frame = 0,
    stopped = false,
    view = '',
    active = '',
    flipped = back,
    drag = null,
    pendingPick = '',
    hover = '',
    onScreen = true,
    idleTimer = 0,
    idleTime = 0,
    idleSince = 0,
    manual = false
  const poseAngle = () => {
    if (picker) return restingAngle(flipped)
    if (flipped) return Math.PI
    return viewAngle(view === 'back' ? '' : active, false, compact.matches)
  }
  const idleAngle = () => poseAngle() + (compact.matches ? 0.14 : 0.265) * (Math.cos(idleTime * Math.PI / 14000) - 1)
  const dest = { angle: poseAngle(), fader: 0, neckline: 0, hoverMix: 0 }
  const state = { ...fullBody, ...dest }
  const zoom = createZoom(state)
  let last = 0
  const tick = (now) => {
    frame = 0
    if (stopped) return
    const dt = Math.min(0.05, Math.max(0.01, (now - last) / 1000))
    last = now
    let busy = zoom.tick(now, reduced.matches)
    for (const k in dest) {
      if (reduced.matches || Math.abs(state[k] - dest[k]) < 0.0006) state[k] = dest[k]
      else {
        state[k] += (dest[k] - state[k]) * (1 - Math.exp(-dt * (k === 'fader' ? 13 : k === 'angle' ? 9 : 8)))
        busy = true
      }
    }
    mat.uniforms.mixFocus.value = state.fader * (view ? zoom.focus : 1)
    mat.uniforms.neckline.value = state.neckline
    mat.uniforms.hoverMix.value = state.hoverMix
    // 只有首页全身静置时才轻微摆动。指向、拖动、切换页面和减少动态效果时都停止。
    const idle = !busy && !reduced.matches && !picker && !view && !drag && !manual && !flipped && !dest.hoverMix
    if (idle) {
      // 只累计可见且未被指向的时间。恢复时从暂停的角度继续，不让目标从指针下移走。
      if (idleSince) idleTime += Math.min(160, now - idleSince)
      turnTo(idleAngle())
      state.angle = dest.angle
    }
    idleSince = idle ? now : 0
    const ratio = width / height
    const { mid, span, center } = project(width, height, state, view)
    camera.left = -mid * ratio * span
    camera.right = (1 - mid) * ratio * span
    camera.top = center + span / 2
    camera.bottom = camera.top - span * renderHeight / height
    camera.updateProjectionMatrix()
    model.rotation.set(state.pitch, state.angle, 0)
    renderer.render(scene, camera)
    root.classList.toggle('turning', !!drag?.moved || Math.abs(state.angle - dest.angle) > (picker ? 0.005 : 0.45))
    if (!picker) root.classList.toggle('profile', !view && Math.abs(Math.cos(state.angle)) < 0.52)
    if (busy) invalidate()
    else if (idle) idleTimer = setTimeout(invalidate, 64)
  }
  function invalidate() {
    clearTimeout(idleTimer)
    if (!frame && !stopped && onScreen) frame = requestAnimationFrame(tick)
  }
  function frameTarget() {
    return framing(active, width / height, { compact: compact.matches, picker })
  }
  function resize() {
    if (!canvas.clientWidth || !root.clientHeight) return
    width = canvas.clientWidth
    height = root.clientHeight
    renderHeight = canvas.clientHeight
    renderer.setSize(width, renderHeight, false)
    zoom.resize(frameTarget())
    if (!manual && !drag) turnTo(!view && !flipped && !picker ? idleAngle() : poseAngle())
    invalidate()
  }
  function turnTo(angle) {
    const circle = Math.PI * 2
    dest.angle = angle + Math.round((state.angle - angle) / circle) * circle
  }
  function shade(id = '') {
    const group = focusOf(id)
    const related = !view || group === view || (view === 'torso' && ['chest', 'belly'].includes(id)) ||
      (view === 'leg' && id === 'foot')
    const show = id && related && id !== active && id !== view
    if (show) {
      const u = mat.uniforms
      u.hoverTarget.value = regions[id] ? 0 : maskFor(id)
      u.preview.value = patchFor(id)
    }
    dest.hoverMix = show ? 1 : 0
    dest.neckline = active === 'throat' || id === 'throat' ? 0.64 : 0
    // 标签可引导全身图转向正面，直接指向模型时保持命中点稳定。
    if (!view && !manual && !flipped && !drag && !hover && !picker) {
      turnTo(['head', 'neck', 'leg', 'foot'].includes(id) ? 0 : idleAngle())
    }
    invalidate()
  }
  function face(back, reset = false) {
    if (drag || (back === flipped && !reset)) return
    flipped = back
    manual = false
    idleTime = 0
    turnTo(poseAngle())
    invalidate()
  }
  function pointAt(id) {
    if (hover === id) return
    hover = id
    canvas.classList.toggle('pointing', !!id)
    point(id)
  }
  function focus(id) {
    active = id || ''
    view = focusOf(active)
    face(view ? view === 'back' : flipped, true)
    zoom.move(frameTarget(), reduced.matches)
    pointAt('')
    const u = mat.uniforms
    if (view) u.target.value = maskFor(view)
    u.selected.value = patchFor(active)
    u.accent.value = regions[active] ? 1 : 0
    dest.fader = view ? 1 : 0
    state.hoverMix = 0
    shade('')
  }
  function pick(e) {
    const rect = canvas.getBoundingClientRect()
    mouse.set((2 * (e.clientX - rect.left)) / rect.width - 1, 1 - (2 * (e.clientY - rect.top)) / rect.height)
    ray.setFromCamera(mouse, camera)
    let hit = ray.intersectObject(model, false)[0]
    // 触屏上给较小的头、脚轮廓留一点容差，不改变拖动或滚动判据。
    if (!hit && e.pointerType === 'touch' && !view) {
      for (const [dx, dy] of [[-7, 0], [7, 0], [0, -7], [0, 7]]) {
        ray.setFromCamera(new Vector2(mouse.x + 2 * dx / rect.width, mouse.y + 2 * dy / rect.height), camera)
        hit = ray.intersectObject(model, false)[0]
        if (hit) break
      }
    }
    if (!hit) return ''
    const exact = hitRegion(view, hit.point.x, hit.point.y, state, hit.point.z)
    if (exact) return exact
    const p = model.worldToLocal(hit.point)
    const a = geo.attributes.piece.getX(hit.face.a)
    if (view === 'head' && p.y > 5.6) {
      const detail = refineRegion(view, p.x, p.y, p.z)
      return projectedRegions(detail, state).length ? detail : ''
    }
    if (view === 'foot' && p.y < -6.85) return refineRegion(view, p.x, p.y, p.z)
    if (a > 0.53 && a < 1.4) return view === 'arm' ? refineRegion(view, p.x, p.y) : 'arm'
    if (view === 'neck' && p.y > 4.8 && p.y < 6.32) return refineRegion(view, p.x, p.y)
    if (p.y < -7.35) return 'foot'
    if (view === 'leg' && p.y < 0.34) return refineRegion(view, p.x, p.y)
    if (view === 'belly' && !flipped && p.y > 0.3 && p.y <= 3.08) return refineRegion(view, p.x, p.y)
    if (view === 'back' && flipped && p.y > 0.3 && p.y < 4.99) return refineRegion(view, p.x, p.y)
    if (p.y > 6.22) return 'head'
    if (p.y > 4.99) return 'neck'
    if (p.y < 0.34) return 'leg'
    if (flipped) return 'back'
    return p.y > 3.08 ? 'chest' : 'belly'
  }
  function start(e) {
    if (!e.isPrimary || e.button !== 0) return
    pendingPick = ''
    drag = { at: e.clientX, y: e.clientY, initial: model.rotation.y, moved: false, x: e.clientX, time: e.timeStamp, speed: 0 }
    if (!picker) canvas.setPointerCapture(e.pointerId)
  }
  function move(e) {
    if (!e.isPrimary) return
    if (drag) {
      if (!drag.moved && Math.hypot(e.clientX - drag.at, e.clientY - drag.y) > 5) {
        drag.moved = true
        pointAt('')
        if (picker) input.setPointerCapture(e.pointerId)
      }
      if (drag.moved) {
        const rate = Math.PI * 2 / Math.max(380, width)
        state.angle = dest.angle = drag.initial + (e.clientX - drag.at) * rate
        drag.speed = (e.clientX - drag.x) * rate / Math.max(12, e.timeStamp - drag.time)
        drag.time = e.timeStamp
        drag.x = e.clientX
        const back = Math.cos(state.angle) < 0
        if (flipped !== back) {
          flipped = back
          if (!picker) side(back)
        }
        invalidate()
      }
    } else if (!picker && e.pointerType !== 'touch') {
      pointAt(pick(e))
    }
  }
  function end(e) {
    if (!drag || !e.isPrimary) return
    const gesture = drag
    drag = null
    if (e.type === 'pointercancel' || gesture.moved) {
      if (picker || e.type === 'pointercancel') {
        face(view ? view === 'back' : flipped, true)
      } else {
        // 松手后保留查看角度，短促滑动略有惯性。对话选区则须贴回正反面的静态轮廓。
        manual = true
        if (!reduced.matches && e.timeStamp - gesture.time < 80)
          dest.angle += Math.max(-0.56, Math.min(0.56, gesture.speed * 82))
        flipped = Math.cos(dest.angle) < 0
        invalidate()
      }
      side(flipped)
      return
    }
    if (!picker) {
      // 在原画面拾取，等 click 再切换布局。若在 pointerup 就放大，触屏合成的
      // click 可能落在刚移到指下的细分按钮上，一次点按就选了两级。
      pendingPick = pick(e)
      invalidate()
    }
  }
  function click() {
    if (!pendingPick) return
    select(pendingPick)
    pendingPick = ''
  }
  const listeners = {
    pointerdown: start,
    pointermove: move,
    pointerup: end,
    pointercancel: end,
    click,
    pointerleave: () => { if (!drag) pointAt('') }
  }
  canvas.addEventListener('webglcontextlost', fail)
  for (const [type, f] of Object.entries(listeners)) input.addEventListener(type, f)
  const obs = new ResizeObserver(resize)
  obs.observe(canvas)
  const visibility = new IntersectionObserver(([entry]) => {
    onScreen = entry.isIntersecting
    if (onScreen) invalidate()
  })
  visibility.observe(canvas)
  reduced.addEventListener('change', invalidate)
  resize()
  return {
    focus,
    face,
    shade,
    dispose() {
      stopped = true
      cancelAnimationFrame(frame)
      clearTimeout(idleTimer)
      obs.disconnect()
      visibility.disconnect()
      reduced.removeEventListener('change', invalidate)
      canvas.removeEventListener('webglcontextlost', fail)
      for (const [type, f] of Object.entries(listeners)) input.removeEventListener(type, f)
      mat.dispose()
      geo.dispose()
      renderer.dispose()
      renderer.forceContextLoss()
    }
  }
}
