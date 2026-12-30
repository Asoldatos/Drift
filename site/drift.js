// The same scene maths as the app (core/Renderer.kt, core/Motion.kt), in WebGL.
import scenes from './scenes/scenes.js'

const K = .9 // perspective strength

const VERTEX = `#version 300 es
layout(location=0) in vec3 aPos; layout(location=1) in vec2 aUv;
uniform mat4 uMat; out vec2 vUv; out vec3 vPos;
void main(){ gl_Position = uMat * vec4(aPos, 1.); vUv = aUv; vPos = aPos; }`
const FRAGMENT = `#version 300 es
precision highp float;
uniform sampler2D uTex; uniform vec4 uTint; uniform float uWipe, uHole, uApart; uniform vec2 uCard;
in vec2 vUv; in vec3 vPos; out vec4 colour;
vec3 dusk(float d){
  vec3 a = vec3(.075,.09,.16), b = vec3(.40,.35,.47), c = vec3(.86,.63,.45), e = vec3(1.,.94,.83);
  return d < .4 ? mix(a, b, d / .4) : d < .75 ? mix(b, c, (d - .4) / .35) : mix(c, e, (d - .75) / .25);
}
void main(){
  vec4 t = texture(uTex, vUv);
  float edge = vPos.x - uWipe;
  if (uHole > 0.) { if (edge < 0.) t *= 0.; else t.rgb *= 0.; }
  else if (edge < 0.) t.rgb = dusk(clamp(vPos.z, 0., 1.)) * t.a;
  t.rgb += vec3(1., .85, .65) * t.a * smoothstep(.022, 0., abs(edge)) * .8;
  // Half see-through edges only have the right colour in front of their own background.
  t.rgb = mix(t.rgb, vec3(dot(t.rgb, vec3(1. / 3.))), uApart * smoothstep(.98, .8, t.a));
  if (uCard.x > 0.) { // the exploded view shows the photo as a card with round corners
    vec2 q = abs(vPos.xy) - uCard + .05; float r = length(max(q, 0.)) + min(max(q.x, q.y), 0.) - .05, soft = fwidth(r);
    t *= smoothstep(soft, -soft, r);
  }
  colour = t * uTint;
}`

const picture = async url => {
  const b = await (await fetch(url)).blob()
  return createImageBitmap(b, { premultiplyAlpha: 'premultiply', colorSpaceConversion: 'none' })
}
const cache = new Map()
/** Downloads a scene once, however many canvases use it. */
export function fetchScene(name) {
  if (!cache.has(name)) cache.set(name, (async () => {
    const m = scenes[name]
    const [raw, ...pics] = await Promise.all([fetch(`scenes/${name}.depth`).then(r => { if (!r.ok) throw Error(name); return r.arrayBuffer() }), ...m.layers.map((_, i) => picture(`scenes/${name}-${i}.webp`))])
    const all = new Uint16Array(raw); let at = 0; let dev = .05
    const layers = m.layers.map((l, i) => {
      const depth = Float32Array.from(all.subarray(at, at += l.gw * l.gh), v => v / 65535)
      for (const d of depth) dev = Math.max(dev, Math.abs(d - m.focus))
      return { ...l, depth, pic: pics[i] }
    })
    const pw = m.w - 2 * m.pad, ph = m.h - 2 * m.pad, short = Math.min(pw, ph)
    return { ...m, layers, dev, short, pw: pw / short / 2, ph: ph / short / 2, fw: m.w / short / 2, fh: m.h / short / 2 }
  })().catch(e => { cache.delete(name); throw e }))
  return cache.get(name)
}

export class Drift {
  constructor(canvas) {
    this.canvas = canvas
    const gl = this.gl = canvas.getContext('webgl2', { alpha: true, antialias: true, premultipliedAlpha: true, powerPreference: 'low-power' })
    if (!gl) throw Error('no webgl')
    const shader = (type, src) => { const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s); return s }
    const p = gl.createProgram(); gl.attachShader(p, shader(gl.VERTEX_SHADER, VERTEX)); gl.attachShader(p, shader(gl.FRAGMENT_SHADER, FRAGMENT)); gl.linkProgram(p)
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw Error(gl.getProgramInfoLog(p) || 'shader')
    this.u = Object.fromEntries(['uMat', 'uTint', 'uWipe', 'uHole', 'uCard', 'uApart'].map(n => [n, gl.getUniformLocation(p, n)]))
    gl.useProgram(p); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true)
    this.sheets = []; this.overlay = null; this.lost = false
    canvas.addEventListener('webglcontextlost', () => { this.lost = true; canvas.classList.remove('ready') })
  }

  load(scene) {
    this.sheets.forEach(s => this.free(s)); if (this.overlay) this.free(this.overlay)
    this.overlay = null; this.scene = scene
    this.sheets = scene.layers.map(l => this.sheet(l.x, l.y, l.w, l.h, l.gw, l.gh, l.depth, l.pic))
  }

  /** A picture between the background and the subject. Centre and width are in photo short sides, y up. */
  setOverlay(pic, cx, cy, width, depth) {
    if (this.overlay) this.free(this.overlay); this.overlay = null
    if (!pic) return
    const s = this.scene, w = width * s.short, h = w * pic.height / pic.width
    this.overlay = this.sheet(cx * s.short + s.w / 2 - w / 2, s.h / 2 - cy * s.short - h / 2, w, h, 2, 2, new Float32Array(4).fill(depth), pic)
  }

  sheet(lx, ly, lw, lh, gw, gh, depth, pic) {
    const gl = this.gl, s = this.scene, v = new Float32Array(gw * gh * 5), n = (gw - 1) * (gh - 1) * 6, idx = new Uint16Array(n)
    for (let y = 0, i = 0; y < gh; y++) for (let x = 0; x < gw; x++) {
      const u = x / (gw - 1), t = y / (gh - 1)
      v[i++] = (lx + u * lw - s.w / 2) / s.short; v[i++] = (s.h / 2 - ly - t * lh) / s.short; v[i++] = depth[y * gw + x]; v[i++] = u; v[i++] = t
    }
    for (let y = 0, i = 0; y < gh - 1; y++) for (let x = 0; x < gw - 1; x++) {
      const a = y * gw + x
      idx[i++] = a; idx[i++] = a + gw; idx[i++] = a + 1; idx[i++] = a + 1; idx[i++] = a + gw; idx[i++] = a + gw + 1
    }
    const vao = gl.createVertexArray(), vb = gl.createBuffer(), ib = gl.createBuffer(); gl.bindVertexArray(vao)
    gl.bindBuffer(gl.ARRAY_BUFFER, vb); gl.bufferData(gl.ARRAY_BUFFER, v, gl.STATIC_DRAW)
    gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 3, gl.FLOAT, false, 20, 0); gl.enableVertexAttribArray(1); gl.vertexAttribPointer(1, 2, gl.FLOAT, false, 20, 12)
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, idx, gl.STATIC_DRAW)
    const tex = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, tex); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, pic); gl.generateMipmap(gl.TEXTURE_2D)
    for (const [k, q] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, k, q)
    return { vao, vb, ib, tex, n }
  }
  free(s) { const gl = this.gl; gl.deleteTexture(s.tex); gl.deleteVertexArray(s.vao); gl.deleteBuffer(s.vb); gl.deleteBuffer(s.ib) }

  /** Matches the drawing size to the size on the page. */
  fit(limit = 2) {
    const c = this.canvas, r = Math.min(devicePixelRatio || 1, limit), w = Math.max(1, Math.round(c.clientWidth * r)), h = Math.max(1, Math.round(c.clientHeight * r))
    if (c.width !== w || c.height !== h) { c.width = w; c.height = h }
    this.gl.viewport(0, 0, w, h); return w / h
  }

  /** The part of the photo on screen. */
  view({ zoom = 1, panX = 0, panY = 0 }, aspect) {
    const s = this.scene; let hw = s.pw, hh = s.pw / aspect
    if (hh > s.ph) { hh = s.ph; hw = hh * aspect }
    hw /= zoom; hh /= zoom
    return { cx: panX * (s.pw - hw), cy: panY * (s.ph - hh), hw, hh }
  }

  /** The app's own picture: eye in -1..1, never showing an empty edge. */
  draw(framing, ex, ey, { dim = 1, strength = 1, overlay = 1, lift = 0 } = {}) {
    const s = this.scene; if (!s || this.lost) return
    const v = this.view(framing, this.fit()), f = s.focus, e = Math.min(s.maxShift / K * strength, s.maxShift * 1.5 / K)
    ex *= Math.min(e, Math.max(0, s.fw * .994 - Math.abs(v.cx) - v.hw) * .97 / (K * s.dev))
    ey *= Math.min(e, Math.max(0, s.fh * .994 - Math.abs(v.cy) - v.hh) * .97 / (K * s.dev))
    const dist = Math.sqrt(Math.max(.5, 1 - ex * ex - ey * ey)), back = 1 - dist, q0 = 1 - K * f, wd = -back * K, w1 = 1 - back * q0
    const m = up => new Float32Array([
      dist / v.hw, 0, 0, 0, 0, dist / v.hh, 0, 0,
      (-ex * K - v.cx * wd) / v.hw, (-ey * K - v.cy * wd) / v.hh, 0, wd,
      (ex * (1 - q0) - v.cx * w1) / v.hw, (ey * (1 - q0) - v.cy * w1 + up) / v.hh, 0, w1])
    this.clear(); const flat = m(0)
    this.sheets.forEach((q, i) => {
      this.put(q, flat, dim, 1, -9)
      if (!i && this.overlay && overlay > 0) this.put(this.overlay, m(lift), dim, overlay, -9)
    })
  }

  /** The exploded view: the same sheets seen from outside. */
  orbit({ yaw, pitch, relief, gap, wipe, size, slide, hole, fill }) {
    const s = this.scene; if (!s || this.lost) return
    const aspect = this.fit(), D = 4.2, half = Math.max(size, size * 1.02 / aspect * s.pw / s.ph)
    const cy = Math.cos(yaw), sy = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch), fx = D / (half * aspect), fy = D / half
    this.clear(); this.gl.uniform2f(this.u.uCard, s.pw, s.ph)
    const place = (relief, z, dx) => {
      const z0 = -s.focus * relief + z
      // Turn about y, then about x, then look from distance D.
      const X = [cy, 0, sy * relief, sy * z0 + cy * dx], Z = [-sy, 0, cy * relief, cy * z0 - sy * dx]
      const Y = [-sp * Z[0], cp, -sp * Z[2], -sp * Z[3]], W = [-cp * Z[0], -sp, -cp * Z[2], D - cp * Z[3]]
      const m = new Float32Array(16)
      for (let c = 0; c < 4; c++) { m[c * 4] = X[c] * fx; m[c * 4 + 1] = Y[c] * fy; m[c * 4 + 3] = W[c] }
      return m
    }
    this.put(this.sheets[0], place(relief, -gap / 2, 0), 1, 1, wipe)
    // What the subject leaves behind, until it is painted in.
    if (hole > .002) { this.gl.uniform1f(this.u.uHole, 1); this.put(this.sheets.at(-1), place(0, -gap / 2 - s.focus * relief, 0), 1, hole, fill); this.gl.uniform1f(this.u.uHole, 0) }
    this.gl.uniform1f(this.u.uApart, hole)
    for (const q of this.sheets.slice(1)) this.put(q, place(relief, gap / 2, slide), 1, 1, wipe)
    this.gl.uniform1f(this.u.uApart, 0); this.gl.uniform2f(this.u.uCard, 0, 0)
  }

  clear() { this.gl.clearColor(0, 0, 0, 0); this.gl.clear(this.gl.COLOR_BUFFER_BIT) }
  put(q, m, dim, alpha, wipe) {
    if (alpha <= .002) return
    const gl = this.gl, c = dim * alpha
    gl.uniformMatrix4fv(this.u.uMat, false, m); gl.uniform4f(this.u.uTint, c, c, c, alpha); gl.uniform1f(this.u.uWipe, wipe)
    gl.bindTexture(gl.TEXTURE_2D, q.tex); gl.bindVertexArray(q.vao); gl.drawElements(gl.TRIANGLES, q.n, gl.UNSIGNED_SHORT, 0)
  }
}

/** The app's tilt tracker: measured from a resting pose that slowly follows the phone. */
export class Tilt {
  rest = null; last = 0; x = 0; y = 0
  on(e) {
    if (e.beta == null || e.gamma == null) return false
    const r = Math.PI / 360, a = (e.alpha || 0) * r, b = e.beta * r, g = e.gamma * r
    const ca = Math.cos(a), sa = Math.sin(a), cb = Math.cos(b), sb = Math.sin(b), cg = Math.cos(g), sg = Math.sin(g)
    const q = [ca * sb * cg - sa * cb * sg, ca * cb * sg + sa * sb * cg, ca * sb * sg + sa * cb * cg, ca * cb * cg - sa * sb * sg]
    const t = performance.now(), dt = this.last ? Math.min(.25, (t - this.last) / 1000) : .016
    if (!this.rest || t - this.last > 3000) this.rest = q
    this.last = t; const range = 16 * Math.PI / 180; let d = this.delta(q); let k = 1 - Math.exp(-dt / 9)
    if (Math.hypot(...d) > range * 1.6) k = Math.max(k, 1 - Math.exp(-dt / .7))
    const sign = this.rest.reduce((n, v, i) => n + v * q[i], 0) < 0 ? -1 : 1, m = this.rest.map((v, i) => v * (1 - k) + sign * q[i] * k), n = Math.hypot(...m)
    this.rest = m.map(v => v / n); d = this.delta(q)
    let ex = -d[1], ey = d[0]
    const turn = ((screen.orientation?.angle || 0) / 90) & 3
    if (turn === 1) [ex, ey] = [-ey, ex]; else if (turn === 2) [ex, ey] = [-ex, -ey]; else if (turn === 3) [ex, ey] = [ey, -ex]
    this.x = Math.tanh(ex / range); this.y = Math.tanh(ey / range); return true
  }
  delta(c) {
    const [x, y, z] = this.rest.map(v => -v), w = this.rest[3]
    let o = [w * c[0] + x * c[3] + y * c[2] - z * c[1], w * c[1] - x * c[2] + y * c[3] + z * c[0], w * c[2] + x * c[1] - y * c[0] + z * c[3], w * c[3] - x * c[0] - y * c[1] - z * c[2]]
    if (o[3] < 0) o = o.map(v => -v)
    const s = Math.hypot(o[0], o[1], o[2]); if (s < 1e-7) return [0, 0]
    const k = 2 * Math.atan2(s, o[3]) / s; return [o[0] * k, o[1] * k]
  }
}

/** The app's slow movement for when nobody is tilting. Loops every 14 seconds. */
export const autoDrift = s => { const t = 2 * Math.PI * (s % 14) / 14; return [.72 * Math.sin(t), .266 * Math.sin(2 * t + .6) + .2 * Math.cos(t)] }
