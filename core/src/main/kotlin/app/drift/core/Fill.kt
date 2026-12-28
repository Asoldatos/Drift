package app.drift.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Paints what was hidden behind the front sheet. Only a band behind the outline is ever seen, so only that is painted. */
internal class Fill(private val inpainter: Inpainter) {
    var modelMs = 0L; private set


    fun paint(img: Picture, low: Picture, isFront: BooleanArray, hole: BooleanArray, near: Plane, outside: Plane, margin: Float, reach: Float): Picture {
        val lw = low.w; val lh = low.h; val n = lw * lh; val w = img.w; val h = img.h
        // A smooth guess everywhere in the hole. It also hides the subject from the painting model, which would otherwise continue it.
        val known = Plane(lw, lh, FloatArray(n) { if (hole[it] || isFront[it]) 0f else 1f })
        val smooth = Ops.pullPush(listOf(16, 8, 0).map { Ops.channel(low, it) }, known)
        val base = Picture(lw, lh, IntArray(n) { i -> if (known.v[i] > 0) low.px[i] else Ops.pack(255f, smooth[0].v[i] * 255, smooth[1].v[i] * 255, smooth[2].v[i] * 255) })
        // The model paints only the band; the core keeps the smooth guess.
        val band = BooleanArray(n) { hole[it] && near.v[it] > .02f }
        var x0 = lw; var x1 = -1; var y0 = lh; var y1 = -1
        for (y in 0 until lh) for (x in 0 until lw) if (band[y * lw + x]) { x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
        // How much the visible surroundings vary, which is how much the paint may vary too.
        val vary = let {
            val c = listOf(16, 8, 0).map { Ops.channel(base, it) }; val m = c.map { Ops.box(it, 14) }; val v = Plane(lw, lh)
            for (i in 0 until n) for (k in 0..2) v.v[i] = max(v.v[i], abs(c[k].v[i] - m[k].v[i]))
            Ops.pullPush(Ops.box(v, 10), known)
        }
        val painted = base.px.copyOf()
        if (x1 >= 0) {
            val m = (reach * 1.5f).roundToInt()
            x0 = max(0, x0 - m); y0 = max(0, y0 - m); x1 = min(lw - 1, x1 + m); y1 = min(lh - 1, y1 + m)
            val bw = x1 - x0 + 1; val bh = y1 - y0 + 1; val s = Inpainter.SIZE
            val small = Ops.resize(base, s, s, x0, y0, bw, bh); val keep = ByteArray(s * s)
            for (y in 0 until s) for (x in 0 until s) {
                val a = x0 + (x + .5f) * bw / s; val b = y0 + (y + .5f) * bh / s
                keep[y * s + x] = if (band[min(lh - 1, b.toInt()) * lw + min(lw - 1, a.toInt())]) 0 else 1
            }
            val t = System.nanoTime(); val made = inpainter.fill(small, keep); modelMs = (System.nanoTime() - t) / 1_000_000
            val res = Ops.resize(made, bw, bh)
            for (y in 0 until bh) for (x in 0 until bw) { val i = (y0 + y) * lw + x0 + x; if (band[i]) painted[i] = sane(res.px[y * bw + x], base.px[i], vary.v[i] * 255) }
        }
        val paint = Picture(lw, lh, painted); val up = Ops.resize(paint, w, h); val grain = grain(img, known)
        // Assemble at full size: photo where it was visible, paint where it was hidden, soft in between.
        val out = Picture(w, h); val kx = lw.toFloat() / w; val ky = lh.toFloat() / h
        rows(h) { y ->
            var seed = y * 0x9E3779B9.toInt() or 1
            for (x in 0 until w) {
                val i = y * w + x; val fx = (x + .5f) * kx - .5f; val fy = (y + .5f) * ky - .5f
                val j = min(lh - 1, (y * ky).toInt()) * lw + min(lw - 1, (x * kx).toInt())
                val c = img.px[i]; out.px[i] = c
                if (outside.v[j] > margin + 2) continue
                val q = (1 - smoothstep(margin * .55f, margin, outside.sample(fx, fy))) * near.sample(fx, fy)
                if (q <= 0f) continue
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                val g = ((seed and 255) + (seed ushr 8 and 255) + (seed ushr 16 and 255) - 382) / 128f * grain.sample(fx, fy) * 255
                val p = up.px[i]
                fun m(s: Int) = (c shr s and 255) * (1 - q) + ((p shr s and 255) + g) * q
                out.px[i] = Ops.pack(255f, m(16), m(8), m(0))
            }
        }
        return out
    }

    /** Pulls wild inventions back towards the smooth guess. */
    private fun sane(p: Int, b: Int, vary: Float): Int {
        var far = 0; for (s in intArrayOf(16, 8, 0)) far = max(far, abs((p shr s and 255) - (b shr s and 255)))
        val k = 1 - smoothstep(8 + 3 * vary, 20 + 6 * vary, far.toFloat()); if (k >= 1f) return p
        fun m(s: Int) = (b shr s and 255) + ((p shr s and 255) - (b shr s and 255)) * k
        return Ops.pack(255f, m(16), m(8), m(0))
    }

    /** How noisy the photo is around the hole, so the paint does not look too clean. */
    private fun grain(img: Picture, known: Plane): Plane {
        val lw = known.w; val lh = known.h; val o = Plane(lw, lh); val kx = img.w.toFloat() / lw; val ky = img.h.toFloat() / lh
        rows(lh) { y -> for (x in 0 until lw) {
            val a = (x * kx).toInt().coerceIn(1, img.w - 2); val b = (y * ky).toInt().coerceIn(1, img.h - 2)
            fun g(i: Int, j: Int) = img.px[(b + j) * img.w + a + i] shr 8 and 255
            // Noise estimate that ignores straight edges and gradients (Immerkaer).
            val l = g(-1, -1) - 2 * g(0, -1) + g(1, -1) - 2 * g(-1, 0) + 4 * g(0, 0) - 2 * g(1, 0) + g(-1, 1) - 2 * g(0, 1) + g(1, 1)
            o.v[y * lw + x] = min(abs(l) / 6f * 1.25f, 6f) / 255f
        } }
        return Ops.pullPush(Ops.box(o, 6), known)
    }
}
