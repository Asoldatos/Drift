package app.drift.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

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
        // The paint may only use colours typical of the visible background nearby. A few odd pixels must not widen the
        // range, so it is built from the average and the spread, not from the extremes.
        val span = (reach * 1.4f).roundToInt(); val share = Ops.box(known, span)
        val range = listOf(16, 8, 0).mapIndexed { k, sh ->
            val c = Ops.channel(low, sh); val lo = Plane(lw, lh); val hi = Plane(lw, lh)
            val m = Ops.box(Plane(lw, lh, FloatArray(n) { c.v[it] * known.v[it] }), span); val q = Ops.box(Plane(lw, lh, FloatArray(n) { c.v[it] * c.v[it] * known.v[it] }), span)
            for (i in 0 until n) if (share.v[i] < .02f) { lo.v[i] = smooth[k].v[i]; hi.v[i] = lo.v[i] } else {
                val a = m.v[i] / share.v[i]; val d = 1.9f * sqrt(max(0f, q.v[i] / share.v[i] - a * a)); lo.v[i] = min(a - d, smooth[k].v[i]); hi.v[i] = max(a + d, smooth[k].v[i]) }
            lo to hi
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
            for (y in 0 until bh) for (x in 0 until bw) { val i = (y0 + y) * lw + x0 + x; if (band[i]) painted[i] = sane(res.px[y * bw + x], i, range) }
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

    /** Pulls inventions back to the colours found nearby. */
    private fun sane(p: Int, i: Int, range: List<Pair<Plane, Plane>>): Int {
        fun m(s: Int, k: Int) = (p shr s and 255).toFloat().coerceIn(range[k].first.v[i] * 255 - 3, max(range[k].first.v[i] * 255 - 3, range[k].second.v[i] * 255 + 3))
        return Ops.pack(255f, m(16, 0), m(8, 1), m(0, 2))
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
