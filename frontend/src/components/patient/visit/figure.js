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
import { fullBody, createProjection, createZoom, framing, hitRegion, maskFor, regions, refineRegion, restingAngle } from './projection'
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
function porcelain() {
  return new ShaderMaterial({
    side: DoubleSide,
    uniforms: {
      target: { value: 0 },
      mixFocus: { value: 0 },
      region: { value: [0, 0, 0] },
      secondRegion: { value: [0, 0, 0] },
      radius: { value: [1, 1, 1] },
      neckline: { value: 0 },
      emphasis: { value: 0 }
    },
    vertexShader: [
      'attribute float piece; attribute float recess;',
      'varying vec3 n; varying vec3 p; varying float a; varying float ao;',
      'uniform vec3 region; uniform vec3 secondRegion;',
      'varying vec3 offsetA; varying vec3 offsetB;',
      'void main(){',
      '  n=normalMatrix*normal; p=position; a=piece; ao=recess;',
      '  offsetA=mat3(modelViewMatrix)*(position-region);',
      '  offsetB=mat3(modelViewMatrix)*(position-secondRegion);',
      '  gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.0);',
      '}'
    ].join('\n'),
    fragmentShader: [
      'varying vec3 n; varying vec3 p; varying float a; varying float ao;',
      'uniform float target;uniform float mixFocus;uniform float emphasis;uniform float neckline;',
      'varying vec3 offsetA; varying vec3 offsetB; uniform vec3 radius;',
      'float band(float y,float lo,float hi){return smoothstep(lo-.34,lo+.11,y)*(1.-smoothstep(hi-.11,hi+.34,y));}',
      'void main(){',
      'vec3 N=normalize(n)*(gl_FrontFacing?1.:-1.);',
      'float L=dot(N,normalize(vec3(-.26,.94,.49)));',
      'float rim=pow(max(0.,1.0-abs(N.z)),2.2);',
      'float soft=smoothstep(-.79,.97,L);',
      'vec3 cold=vec3(.662,.64,.631);vec3 pearl=vec3(.963,.953,.949);',
      'vec3 col=mix(cold,pearl,soft*.92+.07)+vec3(.015,.015,.015)*pow(max(0.,dot(N,normalize(vec3(-.48,.59,1.55)))),12.);',
      'col+=rim*vec3(.085,.085,.084)+max(0.,N.x)*vec3(.018,.017,.016);',
      'col-=ao*.57;',
      'col-=.054*exp(-(p.y-5.94)*(p.y-5.94)*5.5225)*exp(-p.x*p.x*2.1)*smoothstep(.02,.45,p.z);',
      'col*=.97+.03*smoothstep(-8.75,-7.45,p.y);',
      // 原网格的脚尖是连续的光滑表面。沿双脚各自的朝向补入趾缝的浅色接触阴影。
      'if(p.y < -8.1 && p.z > 1.02) {',
      '  float x=abs(p.x)-.21*(p.z-1.32);',
      '  vec4 gap=abs(vec4(x)-vec4(1.421,1.601,1.758,1.898));',
      '  float depth=p.z+.21*(abs(p.x)-1.52);',
      '  vec4 fade=smoothstep(vec4(1.36,1.32,1.27,1.22),vec4(1.66,1.65,1.61,1.55),vec4(depth));',
      '  float seam=dot(fade,exp(-gap*gap*1650.));',
      '  col-=seam*.17*smoothstep(-8.66,-8.49,p.y);',
      '}',
      'float arm=band(a,.64,1.21);float trunk=(1.-arm)*smoothstep(-.7,1.36,p.y);',
      'float hit=0.;',
      'if(target==1.) hit=smoothstep(5.99,6.42,p.y+neckline);',
      'if(target==2.) hit=band(p.y,4.92,6.12)*(1.-smoothstep(1.25,2.42,abs(p.x)));',
      'if(target==3.) hit=trunk*(1.-smoothstep(.82,1.16,length((p.xy-vec2(0.,4.03))/vec2(1.65,1.16))));',
      'if(target==4.) hit=trunk*(1.-smoothstep(.87,1.21,length((p.xy-vec2(0.,1.98))/vec2(1.34,1.33))));',
      'if(target==5.) hit=arm;',
      'if(target==6.) hit=(1.-arm)*(1.-smoothstep(-.58,.38,p.y));',
      'if(target==7.) hit=(1.-arm)*(1.-smoothstep(.85,1.18,length((p.xy-vec2(0.,2.58))/vec2(1.55,2.53))));',
      'if(target==8.) hit=1.;',
      'if(target==9.) hit=trunk*band(p.y,.3,5.25);',
      'if(target==10.) hit=1.-smoothstep(-7.45,-6.83,p.y);',
      'vec3 shadow=vec3(.058,.155,.3)+vec3(.051,.060,.084)*soft+rim*vec3(.24,.27,.33);',
      'float coverage=1.;',
      'if(target==1.) coverage=smoothstep(5.52,6.3,p.y+neckline);',
      'if(target==10.) coverage=1.-smoothstep(-7.36,-6.43,p.y);',
      'float alpha=mix(1.,coverage,mixFocus);',
      'vec3 litZone=mix(shadow,col*vec3(1.01,1.,.99),hit);',
      // 轮廓宽度只从连续的画面坐标求导。深度单独遮挡，避免截断边缘出现虚线。
      'float da=length(offsetA.xy/radius.xy), db=length(offsetB.xy/radius.xy);',
      'float d=min(da,db);',
      'float depth=abs(da<=db ? offsetA.z : offsetB.z)/radius.z;',
      'float visible=1.-smoothstep(.9,1.,depth);',
      'float zone=(1.-smoothstep(.90,1.04,d))*visible;',
      'float edge=clamp(fwidth(d),.004,.115);',
      'float outline=(1.-smoothstep(.47*edge,1.58*edge,abs(d-1.)))*visible;',
      'vec3 accent=mix(col,col*vec3(1.045,.886,.795),.91);',
      'litZone=mix(litZone,accent,zone*emphasis);',
      'litZone=mix(litZone,vec3(.53,.384,.325),outline*.76*emphasis);',
      'gl_FragColor=vec4(mix(col,litZone,mixFocus)*alpha,alpha);',
      '}'
    ].join('\n')
  })
}

export function createFigure(canvas, root, buffer, { select, side, fail, picker = false, back = false }) {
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
  const project = createProjection(root, picker)
  const input = picker ? root : canvas
  let width = 1,
    height = 1,
    frame = 0,
    stopped = false,
    view = '',
    active = '',
    flipped = back,
    drag = null,
    hover = ''
  const state = { ...fullBody, angle: restingAngle(back), fader: 0, neckline: 0 }
  const zoom = createZoom(state)
  const dest = { angle: state.angle, fader: 0, neckline: 0 }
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
    const ratio = width / height
    const { mid, span, center } = project(width, height, state, view)
    camera.left = -mid * ratio * span
    camera.right = (1 - mid) * ratio * span
    camera.top = center + span / 2
    camera.bottom = center - span / 2
    camera.updateProjectionMatrix()
    model.rotation.set(state.pitch, state.angle, 0)
    renderer.render(scene, camera)
    if (picker) root.classList.toggle('turning', !!drag?.moved || Math.abs(state.angle - dest.angle) > 0.005)
    if (busy) invalidate()
  }
  function invalidate() {
    if (!frame && !stopped) frame = requestAnimationFrame(tick)
  }
  function frameTarget() {
    return framing(active, width / height, { compact: matchMedia('(max-width: 820px)').matches })
  }
  function resize() {
    if (!canvas.clientWidth || !canvas.clientHeight) return
    width = canvas.clientWidth
    height = canvas.clientHeight
    renderer.setSize(width, height, false)
    zoom.resize(frameTarget())
    invalidate()
  }
  function shade(id) {
    const key = view || id
    if (key) mat.uniforms.target.value = maskFor(key)
    const detail = !regions[active] && id && view === focusOf(id) ? id : active
    const patch = regions[detail]
    dest.neckline = detail === 'throat' ? 0.64 : 0
    if (patch) {
      mat.uniforms.region.value = patch.centers[0]
      mat.uniforms.secondRegion.value = patch.centers[1] || patch.centers[0]
      mat.uniforms.radius.value = patch.radius
    }
    mat.uniforms.emphasis.value = patch ? (detail === active ? 1 : 0.58) : 0
    dest.fader = view ? 1 : key ? 0.5 : 0
    invalidate()
  }
  function face(back) {
    if (drag) return
    flipped = back
    const angle = restingAngle(back)
    dest.angle = angle + Math.round((state.angle - angle) / (2 * Math.PI)) * Math.PI * 2
    side(back)
    invalidate()
  }
  function focus(id) {
    active = id || ''
    view = focusOf(active)
    if (view) face(view === 'back')
    else face(flipped)
    zoom.move(frameTarget(), reduced.matches)
    hover = ''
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
    const exact = hitRegion(view, hit.point.x, hit.point.y, state)
    if (exact) return exact
    const p = model.worldToLocal(hit.point)
    const a = geo.attributes.piece.getX(hit.face.a)
    if (view === 'head' && p.y > 5.6) return refineRegion(view, p.x, p.y, p.z)
    if (view === 'foot' && p.y < -6.85) return refineRegion(view, p.x, p.y, p.z)
    if (a > 0.53 && a < 1.4) return view === 'arm' ? refineRegion(view, p.x, p.y) : 'arm'
    if (view === 'neck' && p.y > 4.8 && p.y < 6.32) return refineRegion(view, p.x, p.y)
    if (p.y < -7.35) return 'foot'
    if (view === 'leg' && p.y < 0.34) return refineRegion(view, p.x, p.y)
    if (view === 'belly' && p.y > 0.3 && p.y <= 3.08) return refineRegion(view, p.x, p.y)
    if (view === 'back' && p.y > 0.3 && p.y < 4.99) return refineRegion(view, p.x, p.y)
    if (p.y > 6.22) return 'head'
    if (p.y > 4.99) return 'neck'
    if (p.y < 0.34) return 'leg'
    if (flipped) return 'back'
    return p.y > 3.08 ? 'chest' : 'belly'
  }
  function start(e) {
    if (!e.isPrimary || e.button !== 0) return
    drag = { at: e.clientX, y: e.clientY, initial: state.angle, moved: false }
    if (!picker) canvas.setPointerCapture(e.pointerId)
  }
  function move(e) {
    if (!e.isPrimary) return
    if (drag) {
      if (!drag.moved && Math.hypot(e.clientX - drag.at, e.clientY - drag.y) > 5) {
        drag.moved = true
        if (picker) input.setPointerCapture(e.pointerId)
      }
      if (drag.moved) {
        state.angle = dest.angle = drag.initial + ((e.clientX - drag.at) * Math.PI * 2) / Math.max(380, width)
        const back = Math.cos(state.angle) < 0
        if (flipped !== back) {
          flipped = back
          if (!picker) side(back)
        }
        shade('')
      }
    } else if (!picker && e.pointerType !== 'touch') {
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
    if (!picker) {
      const key = pick(e)
      if (key) select(key)
    }
  }
  const listeners = {
    pointerdown: start,
    pointermove: move,
    pointerup: end,
    pointercancel: end,
    pointerleave: () => {
      if (!drag) {
        hover = ''
        canvas.classList.remove('pointing')
        shade('')
      }
    }
  }
  canvas.addEventListener('webglcontextlost', fail)
  for (const [type, f] of Object.entries(listeners)) input.addEventListener(type, f)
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
      canvas.removeEventListener('webglcontextlost', fail)
      for (const [type, f] of Object.entries(listeners)) input.removeEventListener(type, f)
      mat.dispose()
      geo.dispose()
      renderer.dispose()
      renderer.forceContextLoss()
    }
  }
}
