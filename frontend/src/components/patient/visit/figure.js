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
import { fullBody, createProjection } from './projection'

// Orthographic scale, vertical centre, and selection mask for each view.
const views = {
  head: [6.1, 6.6, 1],
  neck: [8.3, 5.18, 2],
  chest: [8.65, 4.12, 3],
  belly: [8.8, 2.15, 4],
  arm: [11.9, 2.16, 5],
  leg: [12.7, -3.67, 6],
  back: [10.7, 2.51, 7],
  all: [fullBody.span, fullBody.y, 8]
}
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
function porcelain() {
  return new ShaderMaterial({
    side: DoubleSide,
    uniforms: { target: { value: 0 }, mixFocus: { value: 0 } },
    vertexShader:
      'attribute float piece; attribute float recess; varying vec3 n; varying vec3 p; varying float a; varying float ao; void main(){n=normalMatrix*normal;p=position;a=piece;ao=recess;gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.0);}',
    fragmentShader: [
      'varying vec3 n; varying vec3 p; varying float a; varying float ao;',
      'uniform float target;uniform float mixFocus;',
      'float band(float y,float lo,float hi){return smoothstep(lo-.34,lo+.11,y)*(1.-smoothstep(hi-.11,hi+.34,y));}',
      'void main(){',
      'vec3 N=normalize(n)*(gl_FrontFacing?1.:-1.);',
      'float L=dot(N,normalize(vec3(-.59,.88,.71)));',
      'float rim=pow(max(0.,1.0-abs(N.z)),2.2);',
      'float soft=smoothstep(-.79,.97,L);',
      'vec3 cold=vec3(.58,.67,.79);vec3 pearl=vec3(1.,.976,.94);',
      'vec3 col=mix(cold,pearl,soft*.92+.07)+vec3(.085,.081,.066)*pow(max(0.,dot(N,normalize(vec3(-.48,.59,1.55)))),12.);',
      'col+=rim*vec3(.095,.135,.17)+max(0.,N.x)*vec3(.044,.033,.024);',
      'col-=ao*.82;',
      'col-=.115*exp(-(p.y-5.94)*(p.y-5.94)*5.5225)*exp(-p.x*p.x*2.1)*smoothstep(.02,.45,p.z);',
      'col*=.92+.08*smoothstep(-8.75,-7.45,p.y);',
      'float arm=band(a,.64,1.21);float trunk=(1.-arm)*smoothstep(-.7,1.36,p.y);',
      'float hit=0.;',
      'if(target==1.) hit=smoothstep(6.03,6.5,p.y);',
      'if(target==2.) hit=band(p.y,4.92,6.12)*(1.-smoothstep(1.25,2.42,abs(p.x)));',
      'if(target==3.) hit=trunk*(1.-smoothstep(.82,1.16,length((p.xy-vec2(0.,4.03))/vec2(1.65,1.16))));',
      'if(target==4.) hit=trunk*(1.-smoothstep(.87,1.21,length((p.xy-vec2(0.,1.98))/vec2(1.34,1.33))));',
      'if(target==5.) hit=arm;',
      'if(target==6.) hit=(1.-arm)*(1.-smoothstep(-.58,.38,p.y));',
      'if(target==7.) hit=(1.-arm)*(1.-smoothstep(.85,1.18,length((p.xy-vec2(0.,2.58))/vec2(1.55,2.53))));',
      'if(target==8.) hit=1.;',
      'vec3 shadow=vec3(.082,.196,.369)+vec3(.071,.13,.18)*soft+rim*vec3(.36,.44,.49);',
      'vec3 litZone=mix(shadow,col*vec3(1.06,1.012,.963),hit);',
      'gl_FragColor=vec4(mix(col,litZone,mixFocus),1.);',
      '}'
    ].join('\n')
  })
}

export function createFigure(canvas, root, buffer, { select, side, fail }) {
  const reduced = matchMedia('(prefers-reduced-motion: reduce)')
  const context = canvas.getContext('webgl2', { alpha: true, antialias: true })
  if (!context) throw new Error('WebGL unavailable')
  const renderer = new WebGLRenderer({ canvas, context, alpha: true, antialias: true })
  renderer.setPixelRatio(Math.min(2.25, devicePixelRatio || 1))
  const scene = new Scene(),
    camera = new OrthographicCamera(-10, 10, 10, -10, 0.5, 94)
  camera.position.set(0, 0, 36)
  const geo = loadMesh(buffer),
    mat = porcelain(),
    model = new Mesh(geo, mat)
  scene.add(model)
  const ray = new Raycaster(),
    mouse = new Vector2()
  const project = createProjection(root)
  let width = 1,
    height = 1,
    frame = 0,
    stopped = false,
    view = '',
    flipped = false,
    drag = null,
    hover = ''
  const state = { ...fullBody, angle: reduced.matches ? 0 : -0.29, fader: 0 }
  const dest = { ...state, angle: 0 }
  let last = 0
  const tick = (now) => {
    frame = 0
    if (stopped) return
    const dt = Math.min(0.05, Math.max(0.01, (now - last) / 1000))
    last = now
    let busy = false
    for (const k in state) {
      if (reduced.matches || Math.abs(state[k] - dest[k]) < 0.0006) state[k] = dest[k]
      else {
        state[k] += (dest[k] - state[k]) * (1 - Math.exp(-dt * (k === 'fader' ? 13 : k === 'angle' ? 9 : 8)))
        busy = true
      }
    }
    mat.uniforms.mixFocus.value = state.fader
    const ratio = width / height
    const { mid, span } = project(width, height, state, view)
    camera.left = -mid * ratio * span
    camera.right = (1 - mid) * ratio * span
    camera.top = state.y + span / 2
    camera.bottom = state.y - span / 2
    camera.updateProjectionMatrix()
    model.rotation.y = state.angle
    renderer.render(scene, camera)
    if (busy) invalidate()
  }
  function invalidate() {
    if (!frame && !stopped) frame = requestAnimationFrame(tick)
  }
  function resize() {
    if (!canvas.clientWidth || !canvas.clientHeight) return
    width = canvas.clientWidth
    height = canvas.clientHeight
    renderer.setSize(width, height, false)
    invalidate()
  }
  function shade(id) {
    const key = view || id
    if (key) mat.uniforms.target.value = views[key][2]
    dest.fader = view ? 1 : key ? 0.48 : 0
    invalidate()
  }
  function face(back) {
    flipped = back
    const angle = back ? Math.PI : 0
    dest.angle = angle + Math.round((state.angle - angle) / (2 * Math.PI)) * Math.PI * 2
    side(back)
    invalidate()
  }
  function focus(id) {
    view = id || ''
    if (id) face(id === 'back')
    const [span, y] = views[id || 'all']
    Object.assign(dest, { span, y })
    hover = ''
    shade('')
  }
  function pick(e) {
    const rect = canvas.getBoundingClientRect()
    mouse.set((2 * (e.clientX - rect.left)) / rect.width - 1, 1 - (2 * (e.clientY - rect.top)) / rect.height)
    ray.setFromCamera(mouse, camera)
    const hit = ray.intersectObject(model, false)[0]
    if (!hit) return ''
    const p = model.worldToLocal(hit.point)
    const a = geo.attributes.piece.getX(hit.face.a)
    if (a > 0.53 && a < 1.4) return 'arm'
    if (p.y > 6.22) return 'head'
    if (p.y > 4.99) return 'neck'
    if (p.y < 0.34) return 'leg'
    if (flipped) return 'back'
    return p.y > 3.08 ? 'chest' : 'belly'
  }
  function start(e) {
    if (!e.isPrimary || e.button !== 0) return
    drag = { at: e.clientX, y: e.clientY, initial: state.angle, moved: false }
    canvas.setPointerCapture(e.pointerId)
  }
  function move(e) {
    if (!e.isPrimary) return
    if (drag) {
      if (Math.hypot(e.clientX - drag.at, e.clientY - drag.y) > 5) drag.moved = true
      if (drag.moved) {
        state.angle = dest.angle = drag.initial + ((e.clientX - drag.at) * Math.PI * 2) / Math.max(380, width)
        const back = Math.cos(state.angle) < 0
        if (flipped !== back) side((flipped = back))
        shade('')
      }
    } else if (!view && e.pointerType !== 'touch') {
      const key = pick(e)
      if (hover === key) return
      hover = key
      canvas.classList.toggle('pointing', !!key)
      shade(key)
    }
  }
  function end(e) {
    if (!drag || !e.isPrimary) return
    const wasDrag = drag.moved
    drag = null
    if (e.type === 'pointercancel' || wasDrag) {
      face(view ? view === 'back' : flipped)
      return
    }
    const key = pick(e)
    if (key) select(key)
  }
  const listeners = {
    pointerdown: start,
    pointermove: move,
    pointerup: end,
    pointercancel: end,
    pointerleave: () => {
      if (!drag) {
        hover = ''
        shade('')
      }
    },
    webglcontextlost: fail
  }
  for (const [type, f] of Object.entries(listeners)) canvas.addEventListener(type, f)
  const obs = new ResizeObserver(resize)
  obs.observe(canvas)
  resize()
  return {
    focus,
    face,
    shade,
    dispose() {
      stopped = true
      cancelAnimationFrame(frame)
      obs.disconnect()
      for (const [type, f] of Object.entries(listeners)) canvas.removeEventListener(type, f)
      mat.dispose()
      geo.dispose()
      renderer.dispose()
      renderer.forceContextLoss()
    }
  }
}
