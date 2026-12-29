import {
  DepthTexture, HalfFloatType, Mesh, OrthographicCamera, PlaneGeometry, Scene, ShaderMaterial,
  Vector2, WebGLRenderTarget
} from 'three'

// 从同一次绘制的深度重建近邻表面，补足座椅、窗檐及墙角的短距离遮蔽。
// 不对文字覆盖层做滤镜。没有浮点颜色附件的设备保留直接渲染路径。
export function createOcclusion(renderer) {
  if (!renderer.extensions.has('EXT_color_buffer_float') || renderer.capabilities.maxSamples < 2) return null
  const target = new WebGLRenderTarget(1, 1, {
    type: HalfFloatType, depthTexture: new DepthTexture(1, 1), samples: 2
  })
  const scene = new Scene()
  const camera = new OrthographicCamera(-1, 1, 1, -1, 0, 1)
  const size = new Vector2()
  const uniforms = {
    tScene: { value: target.texture },
    tDepth: { value: target.depthTexture },
    pixel: { value: new Vector2() },
    scale: { value: new Vector2() },
    clip: { value: new Vector2() },
    radius: { value: 1 }
  }
  const material = new ShaderMaterial({
    uniforms,
    depthTest: false, depthWrite: false,
    vertexShader: `
      varying vec2 screen;
      void main() {
        screen = uv;
        gl_Position = vec4(position.xy, 0., 1.);
      }
    `,
    fragmentShader: `
      uniform sampler2D tScene;
      uniform sampler2D tDepth;
      uniform vec2 pixel;
      uniform vec2 scale;
      uniform vec2 clip;
      uniform float radius;
      varying vec2 screen;
      vec3 view(vec2 pos) {
        float raw = texture2D(tDepth, pos).x;
        float z = clip.x * clip.y / (clip.y - raw * (clip.y - clip.x));
        return vec3((pos * 2.0 - 1.0) * scale, -1.0) * z;
      }
      vec3 tangent(vec3 p, vec2 dir) {
        vec3 a = view(screen + dir) - p;
        vec3 b = p - view(screen - dir);
        return abs(a.z) < abs(b.z) ? a : b;
      }
      float ambient(vec3 p) {
        vec3 n = normalize(cross(tangent(p, vec2(pixel.x, 0.)), tangent(p, vec2(0., pixel.y))));
        float stepSize = -2.0 * p.z * pixel.y * scale.y;
        float reach = min(45.0, radius / stepSize);
        float sum = 0.;
        float a = 6.28318 * fract(52.982 * fract(dot(gl_FragCoord.xy, vec2(.06711, .005838))));
        vec2 dir = vec2(cos(a), sin(a));
        mat2 spin = mat2(-.73737, .67549, -.67549, -.73737);
        for (int i = 0; i < 14; ++i) {
          float t = (float(i) + .5) / 14.;
          vec3 delta = view(screen + dir * pixel * (1.3 + reach * t * t)) - p;
          float d = max(length(delta), 1e-5);
          sum += max(0., dot(n, delta) / d - .105) * (1. - smoothstep(.02, radius, d));
          dir = spin * dir;
        }
        return min(.48, sum * .136);
      }
      void main() {
        vec4 sampleColor = texture2D(tScene, screen);
        vec3 p = view(screen);
        float occlusion = p.z > -255. && sampleColor.a > .95 ? ambient(p) : 0.;
        gl_FragColor = vec4(sampleColor.rgb * (1. - occlusion), sampleColor.a);
        #include <tonemapping_fragment>
        #include <colorspace_fragment>
      }
    `
  })
  const plane = new Mesh(new PlaneGeometry(2, 2), material)
  scene.add(plane)

  function render(world, eye, walk) {
    renderer.getDrawingBufferSize(size)
    target.setSize(size.x, size.y)
    uniforms.pixel.value.set(1 / size.x, 1 / size.y)
    uniforms.scale.value.set(1 / eye.projectionMatrix.elements[0], 1 / eye.projectionMatrix.elements[5])
    uniforms.clip.value.set(eye.near, eye.far)
    uniforms.radius.value = walk ? .95 : 2.6
    renderer.setRenderTarget(target)
    renderer.render(world, eye)
    renderer.setRenderTarget(null)
    renderer.render(scene, camera)
  }

  function dispose() {
    target.dispose()
    plane.geometry.dispose()
    material.dispose()
  }
  return { render, dispose }
}
