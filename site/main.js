import { Drift, Tilt, autoDrift, fetchScene } from './drift.js'

const $ = s => document.querySelector(s), clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v)), ease = t => t * t * (3 - 2 * t)
/** 0 before a, 1 after b, smooth in between. */
const between = (t, a, b) => ease(clamp((t - a) / (b - a)))
const calm = matchMedia('(prefers-reduced-motion: reduce)')
document.documentElement.classList.add('js')

// ---- Where the visitor is looking from: mouse, tilt, or a slow drift when neither moves.
const tilt = new Tilt(); let tilting = false, mouse = null, moved = -1e9
addEventListener('pointermove', e => { if (e.pointerType === 'mouse') { mouse = [e.clientX, e.clientY]; moved = performance.now() } }, { passive: true })
document.documentElement.addEventListener('pointerleave', () => { moved = -1e9 })
const onTilt = e => { if (tilt.on(e)) { tilting = true; $('.tilt').hidden = true } }
if (typeof DeviceOrientationEvent !== 'undefined' && DeviceOrientationEvent.requestPermission) {
  const b = $('.tilt'); addEventListener('deviceorientation', onTilt)
  if (matchMedia('(hover: none)').matches) setTimeout(() => { b.hidden = tilting }, 1500)
  b.onclick = async () => { try { if (await DeviceOrientationEvent.requestPermission() === 'granted') addEventListener('deviceorientation', onTilt) } catch {} b.hidden = true }
} else addEventListener('deviceorientation', onTilt)

/** Eye position for a box on the page, in -1..1. */
function look(box, now, self) {
  if (tilting) return [tilt.x, tilt.y]
  if (mouse && now - moved < 2600) return [clamp((mouse[0] - box.left) / box.width * 2 - 1, -1, 1), clamp(1 - (mouse[1] - box.top) / box.height * 2, -1, 1)]
  return self && !calm.matches ? autoDrift(now / 1000) : [0, 0]
}
class Eye { x = 0; y = 0; to([x, y], dt, speed = 5) { const k = calm.matches ? 1 : 1 - Math.exp(-dt * speed); this.x += (x - this.x) * k; this.y += (y - this.y) * k } }

// ---- One clock for everything. Parts that are off screen do nothing.
const parts = []
function part(el, frame) { const p = { el, frame, seen: false }; parts.push(p); new IntersectionObserver(e => { p.seen = e.at(-1).isIntersecting }, { rootMargin: '60px' }).observe(el) }
let before = performance.now()
requestAnimationFrame(function tick(now) {
  const dt = clamp((now - before) / 1000, 0, .1); before = now
  for (const p of parts) if (p.seen) p.frame(now, dt, p.el.getBoundingClientRect())
  requestAnimationFrame(tick)
})
const near = (el, f) => { const o = new IntersectionObserver(e => { if (e.some(x => x.isIntersecting)) { o.disconnect(); f() } }, { rootMargin: '120% 0px' }); o.observe(el) }

/** Draws text on a see-through picture. */
function letters(w, h, paint) { const c = document.createElement('canvas'); c.width = w; c.height = h; paint(c.getContext('2d')); return c }

// ---- Opening: the name stands behind the dog.
async function hero() {
  const el = $('#hero'), canvas = $('#hero .scene'), d = new Drift(canvas), eye = new Eye()
  const [scene] = await Promise.all([fetchScene('beach'), document.fonts.load('300 100px Commissioner', 'Drift')])
  d.load(scene)
  const word = letters(2048, 1000, g => { g.font = '300 860px Commissioner'; g.letterSpacing = '-30px'; const m = g.measureText('Drift'); g.fillStyle = '#fffdf8'; g.shadowColor = '#5a463455'; g.shadowBlur = 50; g.fillText('Drift', (2048 - m.width) / 2, 800) })
  let shape = 0, framing, start = performance.now()
  const place = aspect => {
    shape = aspect; const wide = aspect > 1
    framing = wide ? { panX: 0, panY: .62 } : { panX: .36, panY: 0 }
    const v = d.view(framing, aspect)
    if (wide) d.setOverlay(word, v.cx - v.hw * .47, v.cy + v.hh * .34, v.hw * 1.02, .3)
    else d.setOverlay(word, v.cx - v.hw * .02, v.cy + v.hh * .6, v.hw * 1.9, .3)
  }
  part(el, (now, dt, box) => {
    const a = canvas.clientWidth / canvas.clientHeight; if (Math.abs(a - shape) > .002) place(a)
    const gone = clamp(-box.top / box.height), intro = calm.matches ? 1 : 1 - Math.pow(1 - clamp((now - start) / 2200), 4)
    const [x, y] = look(box, now, true); eye.to([x, y], dt)
    d.draw({ ...framing, zoom: 1.03 + gone * .14 + (1 - intro) * .1 }, eye.x * intro - (1 - intro), eye.y - gone * .8, { strength: 1.5, dim: 1 - gone * .65, overlay: intro, lift: (gone * .22 - (1 - intro) * .16) })
  })
  canvas.classList.add('ready')
}

// ---- How it works: scrolling takes the photo apart and puts it back together.
async function how() {
  const el = $('#how'), canvas = $('#how .scene'), items = [...el.querySelectorAll('li')], eye = new Eye()
  let d, at = 0
  part(el, (now, dt, box) => {
    const t = clamp(-box.top / (box.height - innerHeight)); at += (t - at) * (calm.matches ? 1 : 1 - Math.exp(-dt * 9))
    const step = at * items.length
    items.forEach((li, i) => { li.classList.toggle('on', Math.min(items.length - 1, Math.floor(step)) === i); li.style.setProperty('--fill', clamp(step - i)) })
    if (!d?.scene) return
    eye.to(look(box, now, true), dt)
    const read = between(step, .9, 1.75), photo = between(step, 2, 2.45), apart = between(step, 2, 2.9), fill = between(step, 3.1, 3.75), join = between(step, 3.95, 4.6)
    const open = apart * (1 - join), s = d.scene
    d.orbit({
      yaw: -.6 * open + eye.x * (.07 + .13 * join), pitch: .16 * open - eye.y * (.05 + .07 * join),
      relief: .04 + .1 * read + .16 * open + .22 * join, gap: .42 * open,
      // The depth picture sweeps in from the left, then the photo returns.
      wipe: photo > 0 ? s.fw * 1.1 - photo * s.fw * 2.4 : -s.fw * 1.3 + read * s.fw * 2.4,
      hole: open, fill: -s.fw * 1.1 + fill * s.fw * 2.2, slide: -.1 * open, size: s.ph * (1.2 + .22 * open),
    })
  })
  d = new Drift(canvas); d.load(await fetchScene('pug')); canvas.classList.add('ready')
}

// ---- Playground.
const LOOKS = { pug: { back: '#e7b21c', panX: .2, panY: 0, clockY: .3 }, cat: { back: '#7dbb98', panX: 0, panY: 0, clockY: .62 }, valley: { back: '#e2a78f', panX: -.1, panY: 0, clockY: .16 }, city: { back: '#d9b48a', panX: .1, panY: 0, clockY: .56 } }
async function play() {
  const el = $('#try'), phone = $('#phone'), canvas = phone.querySelector('canvas'), d = new Drift(canvas), eye = new Eye()
  const depth = $('#depth'), clock = $('#clock'), auto = $('#auto')
  let name, shown = 0, wanted = 1, minute = -1, drag = null, held = null, turn = 0
  const paintDepth = () => depth.style.setProperty('--at', depth.value / 1.5 * 100 + '%'); depth.oninput = paintDepth; paintDepth()
  const setClock = () => {
    minute = new Date().getMinutes(); const now = new Date(), l = LOOKS[name], v = d.view(l, canvas.clientWidth / canvas.clientHeight)
    const pic = letters(1024, 560, g => {
      g.fillStyle = '#fff'; g.textAlign = 'center'; g.shadowColor = '#000a'; g.shadowBlur = 44
      g.font = '500 62px Commissioner'; g.fillText(now.toLocaleDateString('en', { weekday: 'long', month: 'long', day: 'numeric' }), 512, 90)
      g.font = '400 360px Commissioner'; g.letterSpacing = '-8px'; g.fillText(`${now.getHours()}`.padStart(2, 0) + ':' + `${minute}`.padStart(2, 0), 512, 440)
    })
    d.setOverlay(pic, v.cx, v.cy + v.hh * l.clockY, v.hw * 1.72, Math.min(.35, d.scene.focus))
  }
  const show = async next => {
    const mine = ++turn; wanted = 0; el.style.setProperty('--back', LOOKS[next].back)
    try {
      const [scene] = await Promise.all([fetchScene(next), document.fonts.load('400 100px Commissioner', '0123'), new Promise(r => setTimeout(r, name && !calm.matches ? 260 : 0))])
      if (mine !== turn) return
      name = next; d.load(scene); setClock(); canvas.classList.add('ready')
    } catch { if (mine === turn && name) el.querySelector(`input[value=${name}]`).checked = true }
    if (mine === turn) wanted = 1
  }
  el.querySelectorAll('[name=photo]').forEach(i => { i.onchange = () => show(i.value) })
  phone.onpointerdown = e => { if (e.pointerType !== 'mouse') { drag = [e.clientX, e.clientY]; held = [eye.x, eye.y]; phone.setPointerCapture(e.pointerId) } }
  phone.onpointermove = e => { if (drag) held = [clamp((e.clientX - drag[0]) / 110, -1, 1), clamp((drag[1] - e.clientY) / 110, -1, 1)] }
  phone.onpointerup = phone.onpointercancel = () => { drag = held = null }
  await show($('[name=photo]:checked').value)
  part(phone, (now, dt) => {
    if (!d.scene) return
    if (new Date().getMinutes() !== minute) setClock()
    shown += (wanted - shown) * (1 - Math.exp(-dt * 11))
    const box = $('.phone-space').getBoundingClientRect(); eye.to(held || look(box, now, auto.checked), dt, 7)
    d.draw(LOOKS[name], eye.x, eye.y, { strength: +depth.value, dim: shown, overlay: clock.checked ? 1 : 0 })
    phone.style.transform = `rotateY(${eye.x * -13}deg) rotateX(${eye.y * -8}deg)`
  })
}

// ---- Words light up one by one.
{
  const h = $('.private h2'), text = h.textContent; h.setAttribute('aria-label', text)
  h.replaceChildren(...text.split(' ').flatMap(w => { const s = document.createElement('span'); s.textContent = w; s.ariaHidden = 'true'; return [s, ' '] }))
  const spans = [...h.querySelectorAll('span')]
  if (!calm.matches) part(h, (_, __, box) => { const t = clamp((innerHeight * .88 - box.top) / (innerHeight * .5 + box.height * .3)); spans.forEach((s, i) => s.style.setProperty('--lit', clamp(t * (spans.length + 1) - i))) })
}
{
  const o = new IntersectionObserver(es => es.forEach(e => { if (e.isIntersecting) { e.target.classList.add('in'); o.unobserve(e.target) } }), { rootMargin: '0px 0px -12% 0px' })
  document.querySelectorAll('.more dl > div').forEach(d => o.observe(d))
}

// ---- Dusk: the sun goes down as you arrive.
{
  const el = $('#get'), eye = new Eye(), sun = $('.sun'), hills = [...document.querySelectorAll('.sky svg')]
  part(el, (now, dt, box) => {
    const t = calm.matches ? .6 : clamp((innerHeight - box.top) / (innerHeight * 2)); eye.to(look({ left: 0, top: 0, width: innerWidth, height: innerHeight }, now, true), dt, 3)
    sun.style.transform = `translate(${eye.x * 4}px, ${t * 42}vh)`
    hills.forEach((h, i) => { h.style.transform = `translate(${eye.x * (i + 1) * -9}px, ${(1 - t) * (i + 1) * 7}vh)` })
  })
}

// If 3D isn't available the still photo stays, and everything else works.
hero().catch(e => console.warn('Drift: still picture instead of 3D.', e))
near($('#how'), () => how().catch(e => { console.warn(e); $('#how').classList.add('flat') }))
near($('#try'), () => play().catch(e => { console.warn(e); $('#try').hidden = true }))
