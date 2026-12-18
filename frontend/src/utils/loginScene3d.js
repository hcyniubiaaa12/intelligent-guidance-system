/**
 * 登录页 3D 光学雕塑交互引擎（纯原生 WebGL，零外部依赖）。
 *
 * 将「点选部位」「有据推荐」「安全守护」三幕程序化粒子形态、自定义旋涡形变着色器、
 * 3D-to-2D 空间投影浮标、鼠标视差/拖拽旋转与无障碍降级封装在此模块，并在销毁时彻底释放资源。
 */

export const SWITCH_INTERVAL_MS = 7000

export const LOGIN_SCENES = [
  {
    key: 'bodymap',
    label: '点选部位',
    kicker: '01 · 点选部位',
    titlePrefix: '哪里不舒服点哪里，',
    titleAccent: '描述不清',
    titleLead: '告别',
    desc: '在人体图上点选不适位置，再用平常话补充症状，导诊助手更快听懂您。',
    anchors: [
      { pos: [0.06, 0.36, 0.42], text: '胸口 · 不适标记', tag: '已选部位', tone: 'apricot', side: 'right' },
      { pos: [-0.88, 0.24, 0.12], text: '左侧上肢 · 点选位置', tag: '体表标选', tone: 'leaf', side: 'left' },
      { pos: [0.55, -0.25, 0.34], text: '直观标明不适范围', tag: '表达更轻松', tone: 'leaf', side: 'right' }
    ]
  },
  {
    key: 'evidence',
    label: '有据推荐',
    kicker: '02 · 有据推荐',
    titlePrefix: '参考医学资料，',
    titleAccent: '对的科室',
    titleLead: '找到',
    desc: '结合权威医学指南为您推荐合适科室，每条建议都附带参考依据，看病更有底。',
    anchors: [
      { pos: [0.0, 0.92, 0.18], text: '参考呼吸科临床指南', tag: '证据引用', tone: 'leaf', side: 'right' },
      { pos: [0.22, 0.05, 0.55], text: '呼吸内科 · 优先推荐', tag: '把握度 92%', tone: 'apricot', side: 'right' },
      { pos: [-0.62, -0.58, 0.24], text: '支持展开查看参考原文', tag: '有据可查', tone: 'leaf', side: 'left' }
    ]
  },
  {
    key: 'guard',
    label: '安全守护',
    kicker: '03 · 安全守护',
    titlePrefix: '记住过敏与用药，',
    titleAccent: '更安心',
    titleLead: '就医提醒',
    desc: '结合您的过敏、用药与手术记录主动提醒潜在风险，确认科室后还能直接帮您挂号。',
    anchors: [
      { pos: [0.74, 0.42, 0.36], text: '青霉素过敏提醒', tag: '安全提示', tone: 'alert', side: 'right' },
      { pos: [-0.72, 0.12, 0.44], text: '近期用药 · 二甲双胍', tag: '健康档案', tone: 'leaf', side: 'left' },
      { pos: [0.35, -0.78, 0.42], text: '确认科室后直接挂号', tag: '快捷挂号', tone: 'apricot', side: 'right' }
    ]
  }
]

const PARTICLE_COUNT = 5600
const DESKTOP_BREAKPOINT = 1024

function mat4Perspective(fovRad, aspect, near, far) {
  const f = 1.0 / Math.tan(fovRad * 0.5)
  const nf = 1 / (near - far)
  return new Float32Array([
    f / aspect, 0, 0, 0,
    0, f, 0, 0,
    0, 0, (far + near) * nf, -1,
    0, 0, 2 * far * near * nf, 0
  ])
}

function mat4Mul(a, b) {
  const out = new Float32Array(16)
  for (let col = 0; col < 4; col++) {
    for (let row = 0; row < 4; row++) {
      out[col * 4 + row] =
        a[0 * 4 + row] * b[col * 4 + 0] +
        a[1 * 4 + row] * b[col * 4 + 1] +
        a[2 * 4 + row] * b[col * 4 + 2] +
        a[3 * 4 + row] * b[col * 4 + 3]
    }
  }
  return out
}

function mat4Model(tx, ty, tz, rx, ry) {
  const cx = Math.cos(rx), sx = Math.sin(rx)
  const cy = Math.cos(ry), sy = Math.sin(ry)
  return new Float32Array([
    cy, sx * sy, -cx * sy, 0,
    0, cx, sx, 0,
    sy, -sx * cy, cx * cy, 0,
    tx, ty, tz, 1
  ])
}

function projectPoint(mvp, x, y, z, width, height) {
  const cx = mvp[0] * x + mvp[4] * y + mvp[8] * z + mvp[12]
  const cy = mvp[1] * x + mvp[5] * y + mvp[9] * z + mvp[13]
  const cz = mvp[2] * x + mvp[6] * y + mvp[10] * z + mvp[14]
  const cw = mvp[3] * x + mvp[7] * y + mvp[11] * z + mvp[15]
  if (cw <= 0.01) return null
  return {
    x: (cx / cw * 0.5 + 0.5) * width,
    y: (-cy / cw * 0.5 + 0.5) * height,
    depth: cz / cw
  }
}

function createRng(initialSeed = 1337) {
  let seed = initialSeed
  return () => {
    seed = (seed * 16807) % 2147483647
    return (seed - 1) / 2147483646
  }
}

function setPoint(pos, col, siz, i, x, y, z, colorType, sizeScale) {
  const i3 = i * 3
  pos[i3] = x
  pos[i3 + 1] = y
  pos[i3 + 2] = z
  let r = 0.12, g = 0.43, b = 0.55
  if (colorType === 1) {
    r = 0.26; g = 0.54; b = 0.67
  } else if (colorType === 2) {
    r = 0.72; g = 0.45; b = 0.14
  } else if (colorType === 3) {
    r = 0.64; g = 0.23; b = 0.23
  }
  col[i3] = r
  col[i3 + 1] = g
  col[i3 + 2] = b
  siz[i] = sizeScale
}

function buildBodyMorph(rand) {
  const pos = new Float32Array(PARTICLE_COUNT * 3)
  const col = new Float32Array(PARTICLE_COUNT * 3)
  const siz = new Float32Array(PARTICLE_COUNT)

  for (let i = 0; i < PARTICLE_COUNT; i++) {
    const t = i / PARTICLE_COUNT
    if (t < 0.16) {
      const u = rand() * Math.PI * 2
      const v = Math.acos(2 * rand() - 1)
      const r = 0.24 * (0.94 + 0.06 * Math.sin(v * 10))
      const x = r * Math.sin(v) * Math.cos(u) * 0.86
      const y = 0.94 + r * Math.cos(v) * 1.12
      const z = r * Math.sin(v) * Math.sin(u) * 0.92
      setPoint(pos, col, siz, i, x, y, z, rand() > 0.75 ? 1 : 0, 0.9 + rand() * 0.6)
    } else if (t < 0.21) {
      const u = rand() * Math.PI * 2
      const h = rand()
      const r = 0.125 + 0.03 * (1 - h)
      setPoint(pos, col, siz, i, r * Math.cos(u), 0.56 + h * 0.17, r * Math.sin(u) * 0.88, 0, 0.85)
    } else if (t < 0.58) {
      const h = rand()
      const y = -0.55 + h * 1.12
      const profileW =
        h > 0.78
          ? 0.52 - (h - 0.78) * 1.45
          : h > 0.35
          ? 0.36 + (h - 0.35) * 0.38
          : 0.39 - Math.sin((h / 0.35) * Math.PI) * 0.05
      const profileD = 0.19 + 0.07 * Math.sin(h * Math.PI)
      const angle = rand() * Math.PI * 2
      const shell = 0.90 + rand() * 0.12
      const x = Math.cos(angle) * profileW * shell
      const z = Math.sin(angle) * profileD * shell
      const isChest = Math.hypot(x - 0.06, y - 0.32, z - 0.20) < 0.22
      setPoint(
        pos, col, siz, i, x, y, z,
        isChest ? 2 : (rand() > 0.7 ? 1 : 0),
        isChest ? 1.55 + rand() * 0.6 : 0.85 + rand() * 0.55
      )
    } else if (t < 0.82) {
      const isLeft = (i % 2 === 0)
      const side = isLeft ? -1 : 1
      const s = rand()
      const baseX = side * (0.50 + s * 0.27)
      const baseY = 0.49 - s * 0.96
      const baseZ = 0.02 + Math.sin(s * Math.PI) * 0.08
      const rad = 0.115 * (1 - s * 0.32)
      const ang = rand() * Math.PI * 2
      const x = baseX + Math.cos(ang) * rad
      const y = baseY
      const z = baseZ + Math.sin(ang) * rad
      const isShoulder = isLeft && s < 0.42
      setPoint(
        pos, col, siz, i, x, y, z,
        isShoulder ? 2 : 0,
        isShoulder ? 1.35 + rand() * 0.5 : 0.85 + rand() * 0.45
      )
    } else {
      const ringIdx = i % 3
      const ang = rand() * Math.PI * 2
      if (ringIdx === 0) {
        const r = 0.76 + (rand() - 0.5) * 0.03
        setPoint(pos, col, siz, i, Math.cos(ang) * r, 0.26 + Math.sin(ang) * 0.16, Math.sin(ang) * r, rand() > 0.4 ? 2 : 1, 1.1)
      } else {
        const r = 1.05 + ringIdx * 0.16 + (rand() - 0.5) * 0.04
        setPoint(pos, col, siz, i, Math.cos(ang) * r, -0.78 + (rand() - 0.5) * 0.03, Math.sin(ang) * r, 1, 0.75)
      }
    }
  }
  return { pos, col, siz }
}

function buildKnowledgeMorph(rand) {
  const pos = new Float32Array(PARTICLE_COUNT * 3)
  const col = new Float32Array(PARTICLE_COUNT * 3)
  const siz = new Float32Array(PARTICLE_COUNT)

  for (let i = 0; i < PARTICLE_COUNT; i++) {
    const t = i / PARTICLE_COUNT
    if (t < 0.48) {
      const strand = (i % 2 === 0) ? 0 : Math.PI
      const u = rand()
      const y = (u - 0.5) * 2.25
      const theta = u * Math.PI * 4.5 + strand
      const radius = 0.58 + (rand() - 0.5) * 0.07
      const x = Math.cos(theta) * radius
      const z = Math.sin(theta) * radius
      const nearCenter = Math.abs(y) < 0.24
      setPoint(pos, col, siz, i, x, y, z, nearCenter ? 2 : (strand === 0 ? 0 : 1), nearCenter ? 1.4 : 1.05)
    } else if (t < 0.68) {
      const rung = Math.floor(rand() * 14)
      const u = rung / 13
      const y = (u - 0.5) * 2.1
      const theta = u * Math.PI * 4.5
      const lerp = rand() * 2 - 1
      setPoint(pos, col, siz, i, Math.cos(theta) * 0.56 * lerp, y, Math.sin(theta) * 0.56 * lerp, Math.abs(lerp) < 0.25 ? 2 : 1, 0.85)
    } else if (t < 0.86) {
      const u = rand() * Math.PI * 2
      const v = Math.acos(2 * rand() - 1)
      const r = 0.28 * Math.cbrt(0.5 + 0.5 * rand())
      setPoint(
        pos, col, siz, i,
        r * Math.sin(v) * Math.cos(u),
        r * Math.cos(v),
        r * Math.sin(v) * Math.sin(u),
        2,
        1.4 + rand() * 0.6
      )
    } else {
      const ang = rand() * Math.PI * 2
      const r = 1.18 + (rand() - 0.5) * 0.14
      const tilt = 0.42
      const x = Math.cos(ang) * r
      const y0 = (rand() - 0.5) * 0.08
      const z0 = Math.sin(ang) * r
      setPoint(
        pos, col, siz, i,
        x,
        y0 * Math.cos(tilt) - z0 * Math.sin(tilt),
        y0 * Math.sin(tilt) + z0 * Math.cos(tilt),
        0,
        0.8
      )
    }
  }
  return { pos, col, siz }
}

function buildShieldMorph(rand) {
  const pos = new Float32Array(PARTICLE_COUNT * 3)
  const col = new Float32Array(PARTICLE_COUNT * 3)
  const siz = new Float32Array(PARTICLE_COUNT)
  const golden = Math.PI * (3 - Math.sqrt(5))
  const shellCount = Math.floor(PARTICLE_COUNT * 0.54)

  for (let i = 0; i < PARTICLE_COUNT; i++) {
    const t = i / PARTICLE_COUNT
    if (t < 0.54) {
      const y = 1 - (i / (shellCount - 1)) * 2
      const rad = Math.sqrt(Math.max(0, 1 - y * y))
      const theta = golden * i
      const R = 1.02 + (rand() - 0.5) * 0.025
      const x = Math.cos(theta) * rad * R
      const z = Math.sin(theta) * rad * R
      const isAlertNode = x > 0.52 && y > 0.25 && z > 0.1
      setPoint(
        pos, col, siz, i,
        x, y * R, z,
        isAlertNode ? 3 : (rand() > 0.65 ? 1 : 0),
        isAlertNode ? 1.65 : 0.95
      )
    } else if (t < 0.78) {
      const u = rand() * Math.PI * 2
      const s = 0.026
      const hx = 16 * Math.pow(Math.sin(u), 3) * s
      const hy = (13 * Math.cos(u) - 5 * Math.cos(2 * u) - 2 * Math.cos(3 * u) - Math.cos(4 * u)) * s + 0.05
      const hz = (rand() - 0.5) * 0.34 * Math.sqrt(Math.max(0.05, 1 - Math.abs(hx) * 1.4))
      setPoint(pos, col, siz, i, hx, hy, hz, rand() > 0.25 ? 2 : 3, 1.45 + rand() * 0.5)
    } else {
      const ring = i % 2
      const ang = rand() * Math.PI * 2
      const R = 1.24 + (rand() - 0.5) * 0.03
      const x = Math.cos(ang) * R
      const y0 = (rand() - 0.5) * 0.02
      const z0 = Math.sin(ang) * R
      const tilt = ring === 0 ? 0.48 : -0.58
      setPoint(
        pos, col, siz, i,
        x,
        y0 * Math.cos(tilt) - z0 * Math.sin(tilt),
        y0 * Math.sin(tilt) + z0 * Math.cos(tilt),
        ring === 0 ? 1 : 2,
        0.9
      )
    }
  }
  return { pos, col, siz }
}

const VS_SOURCE = `
  attribute vec3 aPosA;
  attribute vec3 aPosB;
  attribute vec3 aColA;
  attribute vec3 aColB;
  attribute float aSizeA;
  attribute float aSizeB;
  attribute float aSeed;

  uniform mat4 uMvp;
  uniform float uTime;
  uniform float uMorph;
  uniform float uPrivacy;
  uniform float uPulseTime;
  uniform vec2 uMouse;
  uniform float uPixelRatio;

  varying vec3 vColor;
  varying float vAlpha;

  void main() {
    float t = smoothstep(0.0, 1.0, uMorph);
    vec3 pos = mix(aPosA, aPosB, t);

    float arc = sin(t * 3.14159265);
    float swirl = arc * (1.25 + aSeed * 0.8);
    float cs = cos(swirl);
    float sn = sin(swirl);
    pos.xz = mat2(cs, -sn, sn, cs) * pos.xz;
    pos += normalize(pos + vec3(0.001)) * arc * 0.18;

    float breathe = sin(uTime * 1.4 + aSeed * 6.2831) * 0.014;
    pos += normalize(pos + vec3(0.001)) * breathe;

    pos *= (1.0 - uPrivacy * 0.14);

    float mouseDist = length(pos.xy - uMouse * 1.15);
    float repel = smoothstep(0.55, 0.0, mouseDist) * 0.085;
    pos.xy += normalize(pos.xy - uMouse * 1.15 + vec2(0.001)) * repel;

    float pAge = uTime - uPulseTime;
    float wave = 0.0;
    if (pAge >= 0.0 && pAge < 1.6) {
      float radius = pAge * 2.2;
      wave = exp(-abs(length(pos) - radius) * 5.0) * (1.0 - pAge / 1.6);
      pos += normalize(pos + vec3(0.001)) * wave * 0.09;
    }

    vec4 clip = uMvp * vec4(pos, 1.0);
    gl_Position = clip;

    float baseSize = mix(aSizeA, aSizeB, t);
    gl_PointSize = (baseSize * (5.2 + wave * 3.4) * uPixelRatio) / max(1.0, clip.w * 0.42);

    vColor = mix(aColA, aColB, t) + vec3(0.08, 0.14, 0.18) * wave;
    float depthFade = clamp(1.25 - clip.w * 0.11, 0.52, 0.98);
    vAlpha = depthFade * (0.82 + 0.18 * sin(uTime * 1.8 + aSeed * 12.0));
  }
`

const FS_SOURCE = `
  precision mediump float;
  varying vec3 vColor;
  varying float vAlpha;

  void main() {
    vec2 d = gl_PointCoord - vec2(0.5);
    float r = length(d);
    if (r > 0.5) discard;
    float core = smoothstep(0.5, 0.08, r);
    float sparkle = smoothstep(0.22, 0.0, r) * 0.25;
    gl_FragColor = vec4(vColor + sparkle, core * vAlpha);
  }
`

export function mountLoginScene3d({ canvas, getHudNodes, onSceneChange, onCardPointer }) {
  const reducedMotion = Boolean(
    typeof window !== 'undefined' &&
    window.matchMedia &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  )
  const rand = createRng(1337)
  const morphs = [buildBodyMorph(rand), buildKnowledgeMorph(rand), buildShieldMorph(rand)]

  const state = {
    sceneIdx: 0,
    fromIdx: 0,
    toIdx: 0,
    morphT: 1,
    morphStart: performance.now(),
    rotX: 0.14,
    rotY: -0.24,
    targetRotX: 0.14,
    targetRotY: -0.24,
    autoSpinY: 0,
    mouseX: 0,
    mouseY: 0,
    dragging: false,
    lastDragX: 0,
    lastDragY: 0,
    privacyTight: 0,
    privacyTarget: 0,
    pulseTime: -10,
    paused: false
  }

  let dpr = Math.min(window.devicePixelRatio || 1, 2)
  let vw = window.innerWidth
  let vh = window.innerHeight
  let rafId = 0
  let autoTimer = null
  let destroyed = false

  const gl = canvas ? canvas.getContext('webgl', { alpha: true, antialias: true, powerPreference: 'high-performance' }) : null
  let glReady = false
  let program = null
  let vs = null
  let fs = null
  const buffers = []
  let bufPosA, bufPosB, bufColA, bufColB, bufSizeA, bufSizeB
  let uMvp, uTime, uMorph, uPrivacy, uPulseTime, uMouse, uPixelRatio

  function resize() {
    if (!canvas) return
    dpr = Math.min(window.devicePixelRatio || 1, 2)
    vw = window.innerWidth
    vh = window.innerHeight
    canvas.width = Math.floor(vw * dpr)
    canvas.height = Math.floor(vh * dpr)
    if (gl && glReady) gl.viewport(0, 0, canvas.width, canvas.height)
  }

  if (gl) {
    const compile = (type, src) => {
      const shader = gl.createShader(type)
      if (!shader) return null
      gl.shaderSource(shader, src)
      gl.compileShader(shader)
      if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) {
        gl.deleteShader(shader)
        return null
      }
      return shader
    }

    vs = compile(gl.VERTEX_SHADER, VS_SOURCE)
    fs = compile(gl.FRAGMENT_SHADER, FS_SOURCE)
    if (vs && fs) {
      program = gl.createProgram()
      gl.attachShader(program, vs)
      gl.attachShader(program, fs)
      gl.linkProgram(program)
      if (gl.getProgramParameter(program, gl.LINK_STATUS)) {
        glReady = true
        gl.useProgram(program)

        const makeBuffer = (data, name, size) => {
          const loc = gl.getAttribLocation(program, name)
          const buf = gl.createBuffer()
          buffers.push(buf)
          gl.bindBuffer(gl.ARRAY_BUFFER, buf)
          gl.bufferData(gl.ARRAY_BUFFER, data, gl.STATIC_DRAW)
          gl.enableVertexAttribArray(loc)
          gl.vertexAttribPointer(loc, size, gl.FLOAT, false, 0, 0)
          return buf
        }

        const seeds = new Float32Array(PARTICLE_COUNT)
        for (let i = 0; i < PARTICLE_COUNT; i++) seeds[i] = rand()

        bufPosA = makeBuffer(morphs[0].pos, 'aPosA', 3)
        bufPosB = makeBuffer(morphs[0].pos, 'aPosB', 3)
        bufColA = makeBuffer(morphs[0].col, 'aColA', 3)
        bufColB = makeBuffer(morphs[0].col, 'aColB', 3)
        bufSizeA = makeBuffer(morphs[0].siz, 'aSizeA', 1)
        bufSizeB = makeBuffer(morphs[0].siz, 'aSizeB', 1)
        makeBuffer(seeds, 'aSeed', 1)

        uMvp = gl.getUniformLocation(program, 'uMvp')
        uTime = gl.getUniformLocation(program, 'uTime')
        uMorph = gl.getUniformLocation(program, 'uMorph')
        uPrivacy = gl.getUniformLocation(program, 'uPrivacy')
        uPulseTime = gl.getUniformLocation(program, 'uPulseTime')
        uMouse = gl.getUniformLocation(program, 'uMouse')
        uPixelRatio = gl.getUniformLocation(program, 'uPixelRatio')

        gl.enable(gl.BLEND)
        gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA)
      }
    }
  }

  resize()

  function uploadMorphPair(fromIdx, toIdx) {
    if (!glReady) return
    gl.bindBuffer(gl.ARRAY_BUFFER, bufPosA)
    gl.bufferData(gl.ARRAY_BUFFER, morphs[fromIdx].pos, gl.STATIC_DRAW)
    gl.bindBuffer(gl.ARRAY_BUFFER, bufPosB)
    gl.bufferData(gl.ARRAY_BUFFER, morphs[toIdx].pos, gl.STATIC_DRAW)
    gl.bindBuffer(gl.ARRAY_BUFFER, bufColA)
    gl.bufferData(gl.ARRAY_BUFFER, morphs[fromIdx].col, gl.STATIC_DRAW)
    gl.bindBuffer(gl.ARRAY_BUFFER, bufColB)
    gl.bufferData(gl.ARRAY_BUFFER, morphs[toIdx].col, gl.STATIC_DRAW)
    gl.bindBuffer(gl.ARRAY_BUFFER, bufSizeA)
    gl.bufferData(gl.ARRAY_BUFFER, morphs[fromIdx].siz, gl.STATIC_DRAW)
    gl.bindBuffer(gl.ARRAY_BUFFER, bufSizeB)
    gl.bufferData(gl.ARRAY_BUFFER, morphs[toIdx].siz, gl.STATIC_DRAW)
  }

  function switchScene(nextIdx, triggerPulse = true) {
    if (destroyed) return
    const normalized = ((nextIdx % LOGIN_SCENES.length) + LOGIN_SCENES.length) % LOGIN_SCENES.length
    if (normalized === state.sceneIdx && state.morphT >= 1) return
    state.fromIdx = state.toIdx
    state.toIdx = normalized
    state.sceneIdx = normalized
    state.morphT = reducedMotion ? 1 : 0
    state.morphStart = performance.now()
    if (triggerPulse) {
      state.pulseTime = performance.now() * 0.001
    }
    uploadMorphPair(state.fromIdx, state.toIdx)
    onSceneChange?.(normalized)
  }

  function restartAutoTimer() {
    if (autoTimer) clearInterval(autoTimer)
    if (reducedMotion || destroyed) return
    autoTimer = setInterval(() => {
      if (!state.paused && !state.dragging) {
        switchScene((state.sceneIdx + 1) % LOGIN_SCENES.length, false)
      }
    }, SWITCH_INTERVAL_MS)
  }
  restartAutoTimer()

  function onPointerMove(e) {
    state.mouseX = (e.clientX / Math.max(1, vw)) * 2 - 1
    state.mouseY = -(e.clientY / Math.max(1, vh)) * 2 + 1
    if (state.dragging) {
      const dx = e.clientX - state.lastDragX
      const dy = e.clientY - state.lastDragY
      state.targetRotY += dx * 0.0065
      state.targetRotX = Math.max(-0.85, Math.min(0.85, state.targetRotX + dy * 0.0055))
      state.lastDragX = e.clientX
      state.lastDragY = e.clientY
    }
    onCardPointer?.(e.clientX, e.clientY)
  }

  function onPointerDown(e) {
    if (vw <= DESKTOP_BREAKPOINT) return
    state.dragging = true
    state.lastDragX = e.clientX
    state.lastDragY = e.clientY
    canvas?.classList.add('is-dragging')
    try { canvas?.setPointerCapture(e.pointerId) } catch {}
  }

  function endDrag(e) {
    if (!state.dragging) return
    state.dragging = false
    canvas?.classList.remove('is-dragging')
    try { canvas?.releasePointerCapture(e.pointerId) } catch {}
  }

  window.addEventListener('resize', resize)
  window.addEventListener('pointermove', onPointerMove)
  canvas?.addEventListener('pointerdown', onPointerDown)
  canvas?.addEventListener('pointerup', endDrag)
  canvas?.addEventListener('pointercancel', endDrag)

  function render(now) {
    if (destroyed) return
    rafId = requestAnimationFrame(render)
    const sec = now * 0.001

    if (state.morphT < 1) {
      state.morphT = Math.min(1, (now - state.morphStart) / 920)
    }

    if (!state.dragging && !reducedMotion) {
      state.autoSpinY += 0.0032
    }
    state.privacyTight += (state.privacyTarget - state.privacyTight) * 0.08

    const aimX = state.targetRotX + state.mouseY * -0.14
    const aimY = state.targetRotY + state.autoSpinY + state.mouseX * 0.22
    state.rotX += (aimX - state.rotX) * 0.075
    state.rotY += (aimY - state.rotY) * 0.075

    const isDesktop = vw > DESKTOP_BREAKPOINT
    const modelX = isDesktop ? -0.92 : 0.0
    const modelY = isDesktop ? 0.06 : 0.48
    const modelZ = isDesktop ? -4.35 : -5.1

    const proj = mat4Perspective((42 * Math.PI) / 180, vw / Math.max(1, vh), 0.1, 100)
    const model = mat4Model(modelX, modelY, modelZ, state.rotX, state.rotY)
    const mvp = mat4Mul(proj, model)

    if (glReady) {
      gl.clearColor(0, 0, 0, 0)
      gl.clear(gl.COLOR_BUFFER_BIT)
      gl.uniformMatrix4fv(uMvp, false, mvp)
      gl.uniform1f(uTime, sec)
      gl.uniform1f(uMorph, state.morphT)
      gl.uniform1f(uPrivacy, state.privacyTight)
      gl.uniform1f(uPulseTime, state.pulseTime)
      gl.uniform2f(uMouse, state.mouseX, state.mouseY)
      gl.uniform1f(uPixelRatio, dpr)
      gl.drawArrays(gl.POINTS, 0, PARTICLE_COUNT)
    }

    const nodes = getHudNodes?.() || []
    if (isDesktop && state.morphT > 0.72) {
      const anchors = LOGIN_SCENES[state.sceneIdx].anchors
      nodes.forEach((el, i) => {
        if (!el || !anchors[i]) return
        const p = projectPoint(mvp, anchors[i].pos[0], anchors[i].pos[1], anchors[i].pos[2], vw, vh)
        if (!p) {
          el.classList.remove('is-visible')
          return
        }
        const isLeftCard = anchors[i].side === 'left'
        const minX = isLeftCard ? 236 : 24
        const maxX = isLeftCard ? vw - 24 : vw - 236
        const x = Math.max(minX, Math.min(maxX, p.x))
        const y = Math.max(76, Math.min(vh - 48, p.y))
        el.style.transform = `translate3d(${(x - 5).toFixed(1)}px, ${(y - 5).toFixed(1)}px, 0)`
        el.classList.add('is-visible')
      })
    } else {
      nodes.forEach((el) => el?.classList.remove('is-visible'))
    }
  }
  rafId = requestAnimationFrame(render)

  return {
    reducedMotion,
    switchScene(idx, pulse = true) {
      switchScene(idx, pulse)
      restartAutoTimer()
    },
    setPrivacy(active) {
      state.privacyTarget = active ? 1 : 0
    },
    triggerPulse() {
      state.pulseTime = performance.now() * 0.001
    },
    setPaused(paused) {
      state.paused = Boolean(paused)
    },
    destroy() {
      destroyed = true
      if (rafId) cancelAnimationFrame(rafId)
      if (autoTimer) clearInterval(autoTimer)
      window.removeEventListener('resize', resize)
      window.removeEventListener('pointermove', onPointerMove)
      canvas?.removeEventListener('pointerdown', onPointerDown)
      canvas?.removeEventListener('pointerup', endDrag)
      canvas?.removeEventListener('pointercancel', endDrag)
      if (gl) {
        buffers.forEach((b) => b && gl.deleteBuffer(b))
        if (vs) gl.deleteShader(vs)
        if (fs) gl.deleteShader(fs)
        if (program) gl.deleteProgram(program)
      }
    }
  }
}
