package app.drift.core

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** An opaque or straight-alpha picture, packed 0xAARRGGBB. */
class Picture(val w: Int, val h: Int, val px: IntArray = IntArray(w * h)) {
    init { require(w > 0 && h > 0 && px.size == w * h) }
}

/** A single-channel float image. */
class Plane(val w: Int, val h: Int, val v: FloatArray = FloatArray(w * h)) {
    init { require(w > 0 && h > 0 && v.size == w * h) }
    operator fun get(x: Int, y: Int) = v[y * w + x]
    operator fun set(x: Int, y: Int, f: Float) { v[y * w + x] = f }
    inline fun map(crossinline f: (Float) -> Float): Plane {
        val o = Plane(w, h); rows(h) { y -> for (i in y * w until (y + 1) * w) o.v[i] = f(v[i]) }; return o
    }

    /** Bilinear sample in pixel units, clamped to the edge. */
    fun sample(fx: Float, fy: Float): Float {
        val x = fx.coerceIn(0f, w - 1f); val y = fy.coerceIn(0f, h - 1f)
        val x0 = x.toInt(); val y0 = y.toInt()
        val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
        val ax = x - x0; val ay = y - y0
        val a = v[y0 * w + x0] * (1 - ax) + v[y0 * w + x1] * ax
        val b = v[y1 * w + x0] * (1 - ax) + v[y1 * w + x1] * ax
        return a * (1 - ay) + b * ay
    }
}

fun rows(n: Int, body: (Int) -> Unit) {
    if (n < 32) for (i in 0 until n) body(i) else IntStream.range(0, n).parallel().forEach(body)
}

fun smoothstep(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t)
}

fun clamp255(i: Int) = if (i < 0) 0 else if (i > 255) 255 else i

object Ops {
    fun resize(s: Plane, w: Int, h: Int): Plane {
        if (s.w == w && s.h == h) return s
        val kx = s.w.toFloat() / w; val ky = s.h.toFloat() / h
        if (kx > 1.5f || ky > 1.5f) return area(s, w, h)
        val o = Plane(w, h)
        rows(h) { y -> for (x in 0 until w) o.v[y * w + x] = s.sample((x + .5f) * kx - .5f, (y + .5f) * ky - .5f) }
        return o
    }

    private fun area(s: Plane, w: Int, h: Int): Plane {
        val o = Plane(w, h); val kx = s.w.toFloat() / w; val ky = s.h.toFloat() / h
        rows(h) { y ->
            val y0 = (y * ky).toInt(); val y1 = max(y0 + 1, min(s.h, ceil((y + 1) * ky).toInt()))
            for (x in 0 until w) {
                val x0 = (x * kx).toInt(); val x1 = max(x0 + 1, min(s.w, ceil((x + 1) * kx).toInt()))
                var t = 0f
                for (b in y0 until y1) for (a in x0 until x1) t += s.v[b * s.w + a]
                o.v[y * w + x] = t / ((y1 - y0) * (x1 - x0))
            }
        }
        return o
    }

    /** Crop [x0,y0,cw,ch] of a picture and scale it. Averages when shrinking, bicubic when enlarging. */
    fun resize(s: Picture, w: Int, h: Int, x0: Int = 0, y0: Int = 0, cw: Int = s.w, ch: Int = s.h): Picture {
        if (w == cw && h == ch) {
            if (cw == s.w && ch == s.h) return s
            val o = Picture(w, h); for (y in 0 until h) System.arraycopy(s.px, (y0 + y) * s.w + x0, o.px, y * w, w); return o
        }
        val o = Picture(w, h); val kx = cw.toFloat() / w; val ky = ch.toFloat() / h
        if (kx < 1f && ky < 1f) {
            rows(h) { y ->
                val fy = (y + .5f) * ky - .5f; val iy = floor(fy).toInt(); val wy = cubic(fy - iy)
                for (x in 0 until w) {
                    val fx = (x + .5f) * kx - .5f; val ix = floor(fx).toInt(); val wx = cubic(fx - ix)
                    var a = 0f; var r = 0f; var g = 0f; var b = 0f
                    for (j in 0..3) {
                        val sy = y0 + (iy - 1 + j).coerceIn(0, ch - 1)
                        for (i in 0..3) {
                            val p = s.px[sy * s.w + x0 + (ix - 1 + i).coerceIn(0, cw - 1)]; val q = wy[j] * wx[i]
                            a += q * (p ushr 24); r += q * (p shr 16 and 255); g += q * (p shr 8 and 255); b += q * (p and 255)
                        }
                    }
                    o.px[y * w + x] = pack(a, r, g, b)
                }
            }
            return o
        }
        rows(h) { y ->
            val ya = y * ky; val yb = (y + 1) * ky
            for (x in 0 until w) {
                val xa = x * kx; val xb = (x + 1) * kx
                var a = 0f; var r = 0f; var g = 0f; var b = 0f; var t = 0f
                var j = ya.toInt()
                while (j < yb && j < ch) {
                    val wy = min(yb, j + 1f) - max(ya, j.toFloat())
                    var i = xa.toInt()
                    while (i < xb && i < cw) {
                        val q = wy * (min(xb, i + 1f) - max(xa, i.toFloat())); val p = s.px[(y0 + j) * s.w + x0 + i]
                        a += q * (p ushr 24); r += q * (p shr 16 and 255); g += q * (p shr 8 and 255); b += q * (p and 255); t += q; i++
                    }
                    j++
                }
                val n = if (t > 0) 1 / t else 0f
                o.px[y * w + x] = pack(a * n, r * n, g * n, b * n)
            }
        }
        return o
    }

    private fun cubic(t: Float): FloatArray { // Catmull-Rom
        val t2 = t * t; val t3 = t2 * t
        return floatArrayOf(-.5f * t + t2 - .5f * t3, 1 - 2.5f * t2 + 1.5f * t3, .5f * t + 2 * t2 - 1.5f * t3, -.5f * t2 + .5f * t3)
    }

    fun pack(a: Float, r: Float, g: Float, b: Float) =
        (clamp255((a + .5f).toInt()) shl 24) or (clamp255((r + .5f).toInt()) shl 16) or (clamp255((g + .5f).toInt()) shl 8) or clamp255((b + .5f).toInt())

    fun channel(p: Picture, shift: Int): Plane {
        val o = Plane(p.w, p.h); rows(p.h) { y -> for (i in y * p.w until (y + 1) * p.w) o.v[i] = (p.px[i] shr shift and 255) / 255f }; return o
    }

    private inline fun lines(n: Int, crossinline body: (Int) -> Unit) = rows(n) { body(it) }

    /** Mean over a (2r+1) square, window shrinking at the borders. */
    fun box(s: Plane, r: Int): Plane {
        if (r <= 0) return s
        val w = s.w; val h = s.h; val t = Plane(w, h); val o = Plane(w, h)
        lines(h) { y ->
            var sum = 0.0; val b = y * w
            for (x in 0..min(r, w - 1)) sum += s.v[b + x]
            for (x in 0 until w) {
                t.v[b + x] = (sum / (min(w - 1, x + r) - max(0, x - r) + 1)).toFloat()
                if (x + r + 1 < w) sum += s.v[b + x + r + 1]
                if (x - r >= 0) sum -= s.v[b + x - r]
            }
        }
        lines((w + 63) / 64) { c ->
            val xa = c * 64; val xb = min(w, xa + 64); val sum = DoubleArray(xb - xa)
            for (y in 0..min(r, h - 1)) for (x in xa until xb) sum[x - xa] += t.v[y * w + x].toDouble()
            for (y in 0 until h) {
                val n = min(h - 1, y + r) - max(0, y - r) + 1
                for (x in xa until xb) {
                    o.v[y * w + x] = (sum[x - xa] / n).toFloat()
                    if (y + r + 1 < h) sum[x - xa] += t.v[(y + r + 1) * w + x].toDouble()
                    if (y - r >= 0) sum[x - xa] -= t.v[(y - r) * w + x].toDouble()
                }
            }
        }
        return o
    }

    fun blur(s: Plane, r: Int) = box(box(box(s, r), r), r)

    fun maxFilter(s: Plane, r: Int) = extreme(s, r, true)
    fun minFilter(s: Plane, r: Int) = extreme(s, r, false)

    private fun extreme(s: Plane, r: Int, mx: Boolean): Plane {
        if (r <= 0) return s
        val w = s.w; val h = s.h; val t = Plane(w, h); val o = Plane(w, h)
        fun run(n: Int, get: (Int) -> Float, set: (Int, Float) -> Unit) {
            val q = IntArray(n); var a = 0; var b = 0; var nx = 0
            for (i in 0 until n) {
                while (nx <= min(n - 1, i + r)) {
                    val f = get(nx)
                    while (b > a && (if (mx) get(q[b - 1]) <= f else get(q[b - 1]) >= f)) b--
                    q[b++] = nx++
                }
                while (q[a] < i - r) a++
                set(i, get(q[a]))
            }
        }
        lines(h) { y -> val k = y * w; run(w, { s.v[k + it] }, { i, f -> t.v[k + i] = f }) }
        lines(w) { x -> run(h, { t.v[it * w + x] }, { i, f -> o.v[i * w + x] = f }) }
        return o
    }

    /** Chamfer distance (in pixels) to the nearest cell where [on] is true. */
    fun distance(w: Int, h: Int, on: (Int) -> Boolean): Plane {
        val o = Plane(w, h); val v = o.v; val d = 1.4142f
        for (i in v.indices) v[i] = if (on(i)) 0f else 1e6f
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x; var m = v[i]
            if (x > 0) m = min(m, v[i - 1] + 1)
            if (y > 0) { m = min(m, v[i - w] + 1); if (x > 0) m = min(m, v[i - w - 1] + d); if (x < w - 1) m = min(m, v[i - w + 1] + d) }
            v[i] = m
        }
        for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
            val i = y * w + x; var m = v[i]
            if (x < w - 1) m = min(m, v[i + 1] + 1)
            if (y < h - 1) { m = min(m, v[i + w] + 1); if (x > 0) m = min(m, v[i + w - 1] + d); if (x < w - 1) m = min(m, v[i + w + 1] + d) }
            v[i] = m
        }
        return o
    }

    /**
     * Smoothly spreads known values into unknown areas (a push-pull pyramid).
     * [weight] says how much each cell is trusted; cells with full weight keep their value.
     */
    fun pullPush(planes: List<Plane>, weight: Plane): List<Plane> {
        val w = weight.w; val h = weight.h
        if (w <= 2 && h <= 2 || max(w, h) <= 2) {
            var t = 0f; for (q in weight.v) t += q
            return planes.map { p ->
                var s = 0f; for (i in p.v.indices) s += p.v[i] * weight.v[i]
                val m = if (t > 1e-9f) s / t else 0f
                Plane(w, h, FloatArray(w * h) { weight.v[it] * p.v[it] + (1 - weight.v[it]) * m })
            }
        }
        val w2 = (w + 1) / 2; val h2 = (h + 1) / 2
        val cw = Plane(w2, h2); val cs = planes.map { Plane(w2, h2) }
        rows(h2) { y ->
            for (x in 0 until w2) {
                var t = 0f; val o = y * w2 + x
                for (j in -1..2) { val sy = 2 * y + j; if (sy < 0 || sy >= h) continue
                    for (i in -1..2) { val sx = 2 * x + i; if (sx < 0 || sx >= w) continue
                        val k = (if (j == 0 || j == 1) 3f else 1f) * (if (i == 0 || i == 1) 3f else 1f)
                        val q = k * weight.v[sy * w + sx]; if (q == 0f) continue
                        t += q; for (c in planes.indices) cs[c].v[o] += q * planes[c].v[sy * w + sx]
                    } }
                if (t > 0) for (c in planes.indices) cs[c].v[o] /= t
                cw.v[o] = min(1f, t / 16f)
            }
        }
        val up = pullPush(cs, cw)
        return planes.mapIndexed { c, p ->
            val o = Plane(w, h); val u = up[c]
            rows(h) { y -> for (x in 0 until w) {
                val i = y * w + x; val q = weight.v[i]
                o.v[i] = if (q >= 1f) p.v[i] else q * p.v[i] + (1 - q) * u.sample((x - .5f) / 2, (y - .5f) / 2)
            } }
            o
        }
    }

    fun pullPush(p: Plane, weight: Plane) = pullPush(listOf(p), weight)[0]

    fun percentile(v: FloatArray, q: Float): Float {
        if (v.isEmpty()) return 0f
        val step = max(1, v.size / 200_000); val s = FloatArray((v.size + step - 1) / step) { v[it * step] }
        s.sort(); return s[((s.size - 1) * q).toInt()]
    }
}

/**
 * Colour guided filter: learns, on a small grid, how a mask follows the photo's colours, so it can
 * be redrawn at full size with outlines that sit exactly on the photo's own edges.
 */
class GuidedMask(guide: Picture, mask: Plane, r: Int, eps: Float) {
    private val a: List<Plane>; private val b: Plane

    init {
        val c = listOf(16, 8, 0).map { Ops.channel(guide, it) }; val w = mask.w; val h = mask.h
        fun mul(p: Plane, q: Plane): Plane { val o = Plane(w, h); rows(h) { y -> for (i in y * w until (y + 1) * w) o.v[i] = p.v[i] * q.v[i] }; return Ops.box(o, r) }
        val m = c.map { Ops.box(it, r) }; val mp = Ops.box(mask, r)
        val cp = c.map { mul(it, mask) }
        val rr = mul(c[0], c[0]); val rg = mul(c[0], c[1]); val rb = mul(c[0], c[2])
        val gg = mul(c[1], c[1]); val gb = mul(c[1], c[2]); val bb = mul(c[2], c[2])
        val out = List(3) { Plane(w, h) }; val ob = Plane(w, h)
        rows(h) { y -> for (i in y * w until (y + 1) * w) {
            val r0 = m[0].v[i]; val g0 = m[1].v[i]; val b0 = m[2].v[i]; val p0 = mp.v[i]
            val s00 = rr.v[i] - r0 * r0 + eps; val s01 = rg.v[i] - r0 * g0; val s02 = rb.v[i] - r0 * b0
            val s11 = gg.v[i] - g0 * g0 + eps; val s12 = gb.v[i] - g0 * b0; val s22 = bb.v[i] - b0 * b0 + eps
            val i00 = s11 * s22 - s12 * s12; val i01 = s02 * s12 - s01 * s22; val i02 = s01 * s12 - s02 * s11
            val i11 = s00 * s22 - s02 * s02; val i12 = s02 * s01 - s00 * s12; val i22 = s00 * s11 - s01 * s01
            val det = 1f / (s00 * i00 + s01 * i01 + s02 * i02)
            val k0 = cp[0].v[i] - r0 * p0; val k1 = cp[1].v[i] - g0 * p0; val k2 = cp[2].v[i] - b0 * p0
            val a0 = (i00 * k0 + i01 * k1 + i02 * k2) * det; val a1 = (i01 * k0 + i11 * k1 + i12 * k2) * det; val a2 = (i02 * k0 + i12 * k1 + i22 * k2) * det
            out[0].v[i] = a0; out[1].v[i] = a1; out[2].v[i] = a2; ob.v[i] = p0 - a0 * r0 - a1 * g0 - a2 * b0
        } }
        a = out.map { Ops.box(it, r) }; b = Ops.box(ob, r)
    }

    /** [skip]: coarse cells where the answer is not needed. */
    fun apply(full: Picture, skip: (Int) -> Boolean = { false }): Plane {
        val o = Plane(full.w, full.h); val kx = b.w.toFloat() / full.w; val ky = b.h.toFloat() / full.h
        rows(full.h) { y -> for (x in 0 until full.w) {
            if (skip(min(b.h - 1, (y * ky).toInt()) * b.w + min(b.w - 1, (x * kx).toInt()))) continue
            val p = full.px[y * full.w + x]; val fx = (x + .5f) * kx - .5f; val fy = (y + .5f) * ky - .5f
            o.v[y * full.w + x] = (a[0].sample(fx, fy) * (p shr 16 and 255) + a[1].sample(fx, fy) * (p shr 8 and 255) + a[2].sample(fx, fy) * (p and 255)) / 255f + b.sample(fx, fy)
        } }
        return o
    }
}

/** What the numbers from a depth model mean. */
enum class DepthKind { /** near is high (Depth Anything V2) */ INVERSE, /** real distance, far is high (Depth Anything 3) */ DISTANCE }

class RawDepth(val plane: Plane, val kind: DepthKind)

object Depths {
    /** Converts any model's output to one format: 0 is far, 1 is near, linear in inverse depth. */
    fun normalise(raw: RawDepth): Plane {
        val inv = if (raw.kind == DepthKind.INVERSE) raw.plane else raw.plane.map { 1f / max(it, 1e-3f) }
        val lo = Ops.percentile(inv.v, .005f); val hi = Ops.percentile(inv.v, .995f)
        if (!(abs(hi - lo) > 1e-6f)) return inv.map { .5f }
        return inv.map { ((it - lo) / (hi - lo)).coerceIn(0f, 1f) }
    }
}
