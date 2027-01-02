import {
  BoxGeometry, CanvasTexture, Color, CylinderGeometry, Group, DoubleSide, InstancedMesh,
  Mesh, MeshBasicMaterial, MeshStandardMaterial, Object3D, PlaneGeometry,
  SRGBColorSpace, SphereGeometry, Vector3
} from 'three'
import { signage } from './signage'

// 以米为单位。墙、梁、窗框、座椅、植被等按几何和表面分批实例化。
let cachedSpot = null
function softSpot() {
  if (cachedSpot) return cachedSpot
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = 64
  const ctx = canvas.getContext('2d')
  const glow = ctx.createRadialGradient(32, 32, 0, 32, 32, 32)
  glow.addColorStop(0, '#ffffffff')
  glow.addColorStop(.54, '#ffffff77')
  glow.addColorStop(1, '#ffffff00')
  ctx.fillStyle = glow
  ctx.fillRect(0, 0, 64, 64)
  cachedSpot = new CanvasTexture(canvas)
  cachedSpot.userData.shared = true
  return cachedSpot
}

export function builder() {
  const group = new Group()
  const batches = new Map()
  const dummy = new Object3D()
  let seed = 37
  function random() {
    seed = seed * 16807 % 2147483647
    return seed / 2147483647
  }

  const surfaces = {
    paint: { roughness: .76 },
    asphalt: { roughness: .93 },
    paving: { roughness: .81 },
    stone: { roughness: .43 },
    render: { roughness: .78 },
    grass: { roughness: 1 },
    timber: { roughness: .56 },
    bark: { roughness: .92 },
    limestone: { roughness: .31 },
    facade: { roughness: .097, metalness: .66 },
    windowPane: { roughness: .122, metalness: .48, emissive: '#f7c57f', emissiveIntensity: 0 },
    enamel: { roughness: .21, metalness: .31 },
    window: { roughness: .71, emissive: '#ffcc86', emissiveIntensity: 0 },
    contact: { unlit: true, transparent: true, opacity: .49, depthWrite: false },
    pool: { unlit: true, transparent: true, opacity: .44, depthWrite: false },
    metal: { metalness: .42, roughness: .38 },
    brushed: { metalness: .55, roughness: .46 },
    glass: { roughness: .12, metalness: .49, transparent: true, opacity: .31, depthWrite: false },
    branch: { side: DoubleSide, roughness: 1, alphaTest: .38, emissive: '#71814c', emissiveIntensity: .094 },
    tree: { side: DoubleSide, roughness: 1, alphaTest: .35 },
    plant: { side: DoubleSide, roughness: .61 },
    nurse: { roughness: .73 },
    physician: { roughness: .73 },
    visitor: { roughness: .73 },
    ambulance: { roughness: .38, metalness: .13 },
    suv: { roughness: .29, metalness: .239 },
    sedan: { roughness: .32, metalness: .215 },
    lamp: { unlit: true },
    poster: { roughness: .62 },
    kiosk: { unlit: true },
    tint: { unlit: true, transparent: true, opacity: .42, depthWrite: false }
  }
  function instance(shape, color, x, y, z, w, h, d, surface = 'paint', yaw = 0, tilt = 0, roll = 0) {
    const key = shape + surface
    if (!batches.has(key)) batches.set(key, { shape, surface, items: [] })
    dummy.position.set(x, y, z)
    dummy.scale.set(w, h, d)
    dummy.rotation.set(tilt, yaw, roll, 'YXZ')
    dummy.updateMatrix()
    batches.get(key).items.push({ matrix: dummy.matrix.clone(), color: new Color(color) })
  }
  const box = (...args) => instance('box', ...args)
  const ball = (...args) => instance('sphere', ...args)
  const cylinder = (color, x, y, z, radius, height, surface, roll = 0, tilt = 0) =>
    instance('tube', color, x, y, z, radius, height, radius, surface, 0, tilt, roll)

  function spot(x, y, z, width, depth, light = false) {
    instance('plane', light ? '#ffe2a2' : '#20324a', x, y, z, width, depth, 1,
      light ? 'pool' : 'contact', 0, -Math.PI / 2)
  }

  function rod(color, a, b, radius, surface = 'metal') {
    const from = new Vector3(...a)
    const to = new Vector3(...b)
    const delta = to.clone().sub(from)
    const mid = from.lerp(to, .5)
    cylinder(color, mid.x, mid.y, mid.z, radius, delta.length(), surface)
    const item = batches.get('tube' + surface).items.at(-1)
    dummy.quaternion.setFromUnitVectors(new Vector3(0, 1, 0), delta.normalize())
    item.matrix.compose(mid, dummy.quaternion, dummy.scale)
  }

  // 标牌文字由科室目录生成，随楼层一起遮挡、旋转和缩放。
  function sign(text, x, y, z, w, h, ink = '#164371', bg = '', yaw = 0, tilt = 0) {
    const canvas = document.createElement('canvas')
    canvas.width = Math.min(1536, Math.ceil(112 * w / h))
    canvas.height = 112
    const ctx = canvas.getContext('2d')
    if (bg) {
      ctx.fillStyle = bg
      ctx.fillRect(0, 0, canvas.width, 112)
    }
    ctx.fillStyle = ink
    ctx.font = 'bold 83px "Microsoft YaHei", "PingFang SC", sans-serif'
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'
    ctx.fillText(text, canvas.width / 2, 57, canvas.width * .95)
    const map = new CanvasTexture(canvas)
    map.colorSpace = SRGBColorSpace
    map.anisotropy = 4
    const mesh = new Mesh(new PlaneGeometry(w, h), new MeshBasicMaterial({ map, alphaTest: .25, alphaToCoverage: true }))
    mesh.position.set(x, y, z)
    mesh.rotation.set(tilt, yaw, 0, 'YXZ')
    group.add(mesh)
    return mesh
  }

  function finish() {
    const shapes = {
      plane: () => new PlaneGeometry(),
      box: () => new BoxGeometry(),
      tube: () => new CylinderGeometry(1, 1, 1, 14),
      sphere: () => new SphereGeometry(.5, 12, 9),
      sprig: () => new PlaneGeometry(),
      sign: () => new PlaneGeometry()
    }
    for (const { shape, surface, items } of batches.values()) {
      const { unlit, ...options } = surfaces[surface]
      if (shape === 'plane') options.map = softSpot()
      if (shape === 'sign') options.map = signage(surface)
      const material = unlit ? new MeshBasicMaterial(options) : new MeshStandardMaterial(options)
      const batch = new InstancedMesh(shapes[shape](), material, items.length)
      items.forEach(({ matrix, color }, i) => {
        batch.setMatrixAt(i, matrix)
        batch.setColorAt(i, color)
      })
      batch.name = surface
      if (surface === 'pool') batch.visible = false
      batch.castShadow = !unlit && !options.transparent
      batch.receiveShadow = !unlit
      group.add(batch)
    }
    batches.clear()
    return group
  }
  return { group, box, cylinder, ball, rod, sign, spot, random, instance, finish }
}

export function disposeModel(group) {
  group.traverse(obj => {
    if (!obj.isMesh) return
    if (!obj.geometry.userData.shared) obj.geometry.dispose()
    if (!obj.material.map?.userData.shared) obj.material.map?.dispose()
    obj.material.dispose()
    if (obj.isInstancedMesh) obj.dispose()
  })
  group.removeFromParent()
}
