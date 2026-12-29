// 车体原点在地面，纵轴为 +Z，尺寸、朝向与院前道路对齐。
export function vehicle(b, markings, x, z, type) {
  const van = type === 'ambulance'
  const length = van ? 5.89 : 4.72
  const direction = z > 25 ? 1 : -1
  const tint = type === 'suv' ? '#bacddd' : type === 'sedan' ? '#cdd5d9' : '#ffffff'
  b.instance('box', tint, x, .036, z, 1, 1, 1, type, direction * Math.PI / 2)
  b.spot(x, .052, z, length * 1.61, 3.74)
  b.spot(x, .045, z, length * 1.45, 3.05)
  if (!van) return
  const { box, sign } = markings

  // 救护车采用独立车顶灯架、急救字样和侧窗。车身腰线由局部坐标着色，贴合曲面。
  box('#384450', x - .77, 2.693, z, .379, .081, 1.62, 'metal')
  box('#f5f4f0', x - .77, 2.795, z, .309, .161, .435, 'enamel')
  for (const s of [-1, 1]) {
    const yaw = s > 0 ? 0 : Math.PI
    box('#0462bd', x - .77, 2.796, z + s * .53, .294, .167, .616, 'enamel')
    box('#1168a8', x + 2.483, 2.758, z + s * .562, .276, .134, .448, 'enamel')
    sign('急 救    1 2 0', x + .75, 1.845, z + s * 1.038, 2.542, .433, '#b71924', '', yaw, -.14)
    box('#363c45', x + 2.915, 1.789, z + s * .468, .072, .666, .789, 'facade')
    box('#efeeeb', x + 2.966, 1.738, z + s * .467, .04, .208, .781)
    box('#0a5da8', x + 2.27, 1.802, z + s * 1.018, .184, .646, .023, 'enamel', yaw, -.14)
    box('#0a5da8', x + 2.27, 1.802, z + s * 1.023, .654, .175, .025, 'enamel', yaw, -.14)
  }
}

export function ambulancePaint(shader) {
  shader.vertexShader = 'varying vec3 van;\n' + shader.vertexShader.replace(
    '#include <begin_vertex>', '#include <begin_vertex>\n van = position;'
  )
  shader.fragmentShader = 'varying vec3 van;\n' + shader.fragmentShader.replace('#include <map_fragment>', `
    #include <map_fragment>
    if (van.z < 2.36 && (abs(van.x) > .9 || van.z < -2.76)) {
      if ((van.y > 1.07 && van.y < 1.23) || (van.y > .993 && van.y < 1.037))
        diffuseColor.rgb *= vec3(.72, .024, .039);
      if (van.y > 2.235 && van.y < 2.296 && van.z < 1.25)
        diffuseColor.rgb *= vec3(.028, .16, .48);
    }
  `)
}
