package app.drift.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

fun interface DepthModel { fun predict(photo: Picture): RawDepth }

/** Paints the cells where keep is 0. Both sides are exactly [SIZE]. */
fun interface Inpainter {
    fun fill(image: Picture, keep: ByteArray): Picture
    companion object { const val SIZE = 512 }
}

enum class Stage { DEPTH, EDGES, FILL, LAYERS }

/**
 * Photo in, layered scene out.
 *
 * The photo is peeled from the front: each round finds the strongest depth steps, lifts off what is in front as a
 * soft-edged sheet and paints in what it was hiding. A sheet is stored so that sheet + filled background gives back
 * the photo exactly, which is why the picture is unchanged when the phone is still.
 */
class SceneBuilder(private val depthModel: DepthModel, private val inpainter: Inpainter, private val log: (String) -> Unit = {}) {

    companion object {
        const val PAD = .06f          // invented border, fraction of the short side
        const val REACH = .06f        // how far behind an outline is filled
        const val STEP = .085f        // smallest depth step that gets its own cut
        const val LOW = 900           // long side of the working grid for depth
        const val MAX_LAYERS = 3
        const val TOO_SMALL = 24      // shorter sides than this carry no usable depth
    }

    fun build(photo: Picture, onStage: (Stage, Float) -> Unit = { _, _ -> }): Scene {
        t0 = System.nanoTime()
        onStage(Stage.DEPTH, 0f)
        val raw = depthModel.predict(photo); val norm = Depths.normalise(raw)
        lap("depth")
        onStage(Stage.EDGES, .35f)
        val short = min(photo.w, photo.h); val pad = (short * PAD).roundToInt()
        val w = photo.w + 2 * pad; val h = photo.h + 2 * pad
        val ls = min(1f, LOW / max(w, h).toFloat()); val lw = max(8, (w * ls).roundToInt()); val lh = max(8, (h * ls).roundToInt())
        // Depth on the canvas grid; the invented border repeats the depth at the photo's edge.
        val depth = Plane(lw, lh)
        rows(lh) { y -> for (x in 0 until lw) {
            val px = ((x + .5f) / lw * w - pad) / photo.w; val py = ((y + .5f) / lh * h - pad) / photo.h
            depth.v[y * lw + x] = norm.sample(px * norm.w - .5f, py * norm.h - .5f)
        } }
        val flat = short < TOO_SMALL || isFlat(raw)
        val canvas = extend(photo, pad, norm)
        lap("border")
        onStage(Stage.FILL, .5f)

        val front = ArrayList<Layer>(); var image = canvas; var d = depth; var jump = 0f; var steep = 0f; var subject: BooleanArray? = null
        val reach = REACH * short * ls
        if (!flat) for (round in 0 until MAX_LAYERS - 1) {
            val peel = peel(image, d, reach, round, w, h) ?: break
            if (round == 0) subject = peel.isFront
            front += peel.layer; image = peel.image; d = peel.depth; jump = max(jump, peel.jump); steep = peel.steep * short * ls
            onStage(Stage.FILL, .5f + .2f * (round + 1)); lap("layer ${round + 1}")
        }
        onStage(Stage.LAYERS, .9f)
        val backDepth = grid(Ops.blur(d, 2), 0, 0, w, h, w, h)
        val layers = listOf(Layer(0, 0, w, h, opaque(image), backDepth)) + front.reversed()
        // What is left inside a sheet stretches instead of tearing. Keep that below what the eye notices.
        val stretch = max(if (front.isEmpty()) steepness(layers[0], short) else steep, front.maxOfOrNull { steepness(it, short) } ?: 0f)
        var shift = .075f
        if (jump > 0) shift = min(shift, REACH * .92f / jump)
        shift = min(shift, max(.032f, .45f / max(stretch, .001f)))
        if (flat) shift = .018f
        log("jump $jump stretch $stretch shift $shift layers ${layers.size} flat $flat")
        val focus = subject(depth, subject)
        lap("finish")
        val map = Ops.resize(norm, max(1, norm.w / 2), max(1, norm.h / 2))
        return Scene(w, h, pad, layers, focus, shift, flat, average(photo), map)
    }

    /**
     * Screenshots, documents and walls. In a real scene the furthest part has almost no inverse depth compared with the
     * nearest (measured: 87-100% apart over 16 photos); on flat pictures the two stay closer (28-66% over 4).
     */
    internal fun isFlat(raw: RawDepth): Boolean {
        val inv = if (raw.kind == DepthKind.INVERSE) raw.plane else raw.plane.map { 1f / max(it, 1e-3f) }
        val lo = Ops.percentile(inv.v, .005f); val hi = Ops.percentile(inv.v, .995f)
        log("range ${(hi - lo) / hi}"); return hi <= 1e-6f || (hi - lo) / hi < .76f
    }

    private class Peel(val layer: Layer, val image: Picture, val depth: Plane, val jump: Float, val steep: Float, val isFront: BooleanArray)

    private var t0 = 0L
    private fun lap(s: String) { val t = System.nanoTime(); log("$s ${(t - t0) / 1_000_000} ms"); t0 = t }

    private fun peel(img: Picture, d: Plane, reach: Float, round: Int, w: Int, h: Int): Peel? {
        val lw = d.w; val lh = d.h; val n = lw * lh
        // 1. Real steps, as opposed to slopes: the change happens within a few cells and does not grow with a wider look.
        val r = 4
        val lo = Ops.minFilter(d, r); val hi = Ops.maxFilter(d, r)
        val wide = Ops.maxFilter(hi, 2 * r); val deep = Ops.minFilter(lo, 2 * r)
        val edge = Plane(lw, lh); var count = 0
        for (i in 0 until n) {
            val s = hi.v[i] - lo.v[i]; if (s < STEP) continue
            val e = s * smoothstep(.42f, .62f, s / (wide.v[i] - deep.v[i])); if (e >= STEP) { edge.v[i] = e; count++ }
        }
        if (count < n * .0012f) return null
        // 2. A cutting surface that passes through the middle of every step and is smooth in between.
        val mid = Plane(lw, lh) ; val mw = Plane(lw, lh)
        for (i in 0 until n) if (edge.v[i] > 0) { mid.v[i] = (lo.v[i] + hi.v[i]) / 2; mw.v[i] = min(1f, edge.v[i] * edge.v[i] * 4) }
        val cut = Ops.pullPush(mid, mw)
        val isFront = BooleanArray(n) { d.v[it] > cut.v[it] }
        closeGaps(isFront, lw, lh, (n * .0025f).toInt())
        // Only steps that the cut actually separates count from here on.
        val fp = Plane(lw, lh, FloatArray(n) { if (isFront[it]) 1f else 0f })
        val fmax = Ops.maxFilter(fp, 2); val fmin = Ops.minFilter(fp, 2)
        val used = BooleanArray(n) { edge.v[it] > 0 && fmax.v[it] > fmin.v[it] }
        val strengths = FloatArray(used.count { it }); var k = 0; for (i in 0 until n) if (used[i]) strengths[k++] = hi.v[i] - lo.v[i]
        if (k < 40) return null
        val jump = Ops.percentile(strengths, .95f)
        val dist = Ops.distance(lw, lh) { used[it] }
        // 1 where the hidden side can come into view, easing to 0 further in.
        val near = dist.map { 1 - smoothstep(reach * 1.15f, reach * 1.7f, it) }

        // 3. The outline, redrawn along the photo's own edges. Favour the front slightly.
        val lowImg = Ops.resize(img, lw, lh)
        val fd = Ops.distance(lw, lh) { isFront[it] }; val bd = Ops.distance(lw, lh) { !isFront[it] }
        val soft = GuidedMask(lowImg, fp, 5, 4e-4f).apply(img) { bd.v[it] > 6f || fd.v[it] > 12f }

        // 4. The hole: the front plus a margin, so no subject colour leaks into the background.
        val margin = max(4f, 5f * lw * lh / (LOW * LOW * .7f))
        val hole = BooleanArray(n) { fd.v[it] <= margin && near.v[it] > 0 }
        val stray = strays(lowImg, fd, near, margin)
        for (i in 0 until n) if (stray[i]) hole[i] = true
        val hd = Ops.distance(lw, lh) { isFront[it] || stray[it] } // distance outside the front, strays included
        val taper = Plane(lw, lh, FloatArray(n) { if (stray[it] || hd.v[it] < fd.v[it]) min(fd.v[it], hd.v[it] + margin * .3f) else fd.v[it] })
        val known = Plane(lw, lh, FloatArray(n) { if (isFront[it] || hole[it]) 0f else 1f })
        val backDepth = let {
            val f = Ops.pullPush(d, known)
            val b = Ops.blur(f, 3)
            Plane(lw, lh, FloatArray(n) { i -> if (known.v[i] > 0) d.v[i] else { val q = near.v[i]; min(d.v[i], b.v[i]) * q + d.v[i] * (1 - q) } })
        }
        lap("  cut")
        val fill = Fill(inpainter); val filled = fill.paint(img, lowImg, isFront, hole, near, taper, margin, reach)
        lap("  fill (model ${fill.modelMs} ms)")

        // 5. The front sheet's own smooth depth, carried a little past its outline so soft edges ride with it.
        val inner = Plane(lw, lh, FloatArray(n) { i ->
            if (!isFront[i]) 0f else if (dist.v[i] > r + 1.5f || bd.v[i] > r + 1.5f) 1f else .003f
        })
        val source = Plane(lw, lh, FloatArray(n) { i -> if (inner.v[i] < 1f) hi.v[i] else d.v[i] })
        val fz = Ops.blur(Ops.pullPush(source, inner), 2)

        // 6. Opacity: solid inside, and near the outline the least that explains the photo over the new background.
        val out = IntArray(w * h); val kx = lw.toFloat() / w; val ky = lh.toFloat() / h
        rows(h) { y ->
            val fy = (y + .5f) * ky - .5f; val iy = min(lh - 1, (y * ky).toInt())
            for (x in 0 until w) {
                val i = y * w + x; val j = iy * lw + min(lw - 1, (x * kx).toInt())
                val fx = (x + .5f) * kx - .5f
                if (taper.v[j] > margin + 2) continue
                val c = img.px[i]; val b = filled.px[i]
                val solid = if (bd.v[j] > 6f) 1f else max(smoothstep(.22f, .62f, soft.v[i]), smoothstep(3.2f, 5.8f, bd.sample(fx, fy)))
                val a = max(solid, least(c, b)); if (a <= 0f) continue
                val t = 1 - a; val ai = (a * 255 + .5f).toInt()
                fun p(s: Int) = ((c shr s and 255) - t * (b shr s and 255) + .5f).toInt().coerceIn(0, ai)
                out[i] = (ai shl 24) or (p(16) shl 16) or (p(8) shl 8) or p(0)
            }
        }
        // Hidden areas may stretch as they like; only what can be seen counts.
        val seen = FloatArray(n) { val x = it % lw; val y = it / lw
            if (known.v[it] == 0f || x == 0 || y == 0 || known.v[it - 1] == 0f || known.v[it - lw] == 0f) 0f
            else max(abs(backDepth.v[it] - backDepth.v[it - 1]), abs(backDepth.v[it] - backDepth.v[it - lw])) }
        return Peel(crop(out, w, h, fz), filled, backDepth, jump, Ops.percentile(seen, .985f), isFront)
    }

    /** Tiny enclosed gaps are usually dark creases, not background. They stay with the subject. */
    private fun closeGaps(front: BooleanArray, w: Int, h: Int, limit: Int) {
        val seen = BooleanArray(front.size); val q = IntArray(front.size)
        for (s in front.indices) if (!front[s] && !seen[s]) {
            var a = 0; var b = 0; q[b++] = s; seen[s] = true
            while (a < b) { val i = q[a++]; val x = i % w
                if (x > 0 && !front[i - 1] && !seen[i - 1]) { seen[i - 1] = true; q[b++] = i - 1 }
                if (x < w - 1 && !front[i + 1] && !seen[i + 1]) { seen[i + 1] = true; q[b++] = i + 1 }
                if (i >= w && !front[i - w] && !seen[i - w]) { seen[i - w] = true; q[b++] = i - w }
                if (i < w * (h - 1) && !front[i + w] && !seen[i + w]) { seen[i + w] = true; q[b++] = i + w } }
            if (b <= limit) for (k in 0 until b) front[q[k]] = true
        }
    }

    /**
     * Loose hairs and whiskers beyond the outline: thin things that clearly differ from a background that is otherwise
     * calm there. Busy backgrounds are left alone, since nothing can be told apart in them.
     */
    private fun strays(low: Picture, fd: Plane, near: Plane, margin: Float): BooleanArray {
        val n = fd.v.size; val far = margin * 4.5f
        val clean = Plane(fd.w, fd.h, FloatArray(n) { if (fd.v[it] > far) 1f else 0f })
        val c = listOf(16, 8, 0).map { Ops.channel(low, it) }; val guess = Ops.pullPush(c, clean)
        // How calm: difference from the local average, spread inwards from the clean area.
        val rough = Plane(fd.w, fd.h); val soft = c.map { Ops.box(it, 5) }
        for (i in 0 until n) for (k in 0..2) rough.v[i] = max(rough.v[i], abs(c[k].v[i] - soft[k].v[i]))
        val calm = Ops.pullPush(Ops.box(rough, 4), clean)
        val o = BooleanArray(n)
        for (i in 0 until n) if (fd.v[i] > margin * .5f && fd.v[i] <= far && near.v[i] > .5f && calm.v[i] < .03f) {
            var thin = 0f; var off = 0f
            for (k in 0..2) { thin = max(thin, abs(c[k].v[i] - soft[k].v[i])); off = max(off, abs(c[k].v[i] - guess[k].v[i])) }
            o[i] = thin > .02f + 3 * calm.v[i] && off > .03f + 2 * calm.v[i]
        }
        return o
    }

    /** The smallest opacity with which some colour over [b] can look like [c]. Differences of 2/255 are ignored. */
    private fun least(c: Int, b: Int): Float {
        var a = 0f
        for (s in intArrayOf(16, 8, 0)) {
            val i = c shr s and 255; val k = b shr s and 255
            val q = if (i > k + 2) (i - k - 2f) / (255 - k) else if (i < k - 2) (k - i - 2f) / k else 0f
            if (q > a) a = q
        }
        return min(1f, a)
    }

    /** Continues the photo a little past its borders. */
    private fun extend(p: Picture, pad: Int, norm: Plane): Picture {
        val w = p.w + 2 * pad; val h = p.h + 2 * pad; val wide = Picture(w, p.h); val o = Picture(w, h)
        fun near(x: Int, y: Int) = norm.sample((x + .5f) / p.w * norm.w - .5f, (y + .5f) / p.h * norm.h - .5f)
        val left = room(p.h, pad, p.w) { l, t -> near(t, l) }; val right = room(p.h, pad, p.w) { l, t -> near(p.w - 1 - t, l) }
        rows(p.h) { y -> for (x in 0 until w) { val i = x - pad
            val sx = if (i < 0) fold(-i - 1, left[y]) else if (i >= p.w) p.w - 1 - fold(i - p.w, right[y]) else i
            wide.px[y * w + x] = p.px[y * p.w + sx] or (255 shl 24) } }
        fun col(x: Int) = (x - pad).coerceIn(0, p.w - 1)
        val top = room(w, pad, p.h) { l, t -> near(col(l), t) }; val bottom = room(w, pad, p.h) { l, t -> near(col(l), p.h - 1 - t) }
        rows(h) { y -> val i = y - pad; for (x in 0 until w) {
            val sy = if (i < 0) fold(-i - 1, top[x]) else if (i >= p.h) p.h - 1 - fold(i - p.h, bottom[x]) else i
            o.px[y * w + x] = wide.px[sy * w + x] } }
        return o
    }

    /** Goes back and forth between 0 and [n] - 1. */
    private fun fold(t: Int, n: Int): Int { val k = t % (2 * n); return if (k < n) k else 2 * n - 1 - k }

    /**
     * How far each line may be mirrored at the photo's edge: only until something nearer or farther begins. Otherwise a
     * head just below the top edge would show up a second time above it.
     */
    private fun room(lines: Int, pad: Int, size: Int, depth: (Int, Int) -> Float): IntArray {
        val most = min(max(pad, 1), size); val r = Plane(lines, 1)
        rows(lines) { l -> val d = depth(l, 0); var t = 1; while (t < most && abs(depth(l, t) - d) < .1f) t++
            r.v[l] = if (t >= most) most.toFloat() else (t * .8f) }
        val s = max(1, pad / 6); val m = Ops.box(Ops.minFilter(r, 2 * s), s)
        return IntArray(lines) { m.v[it].toInt().coerceIn(1, size) }
    }

    private fun crop(px: IntArray, w: Int, h: Int, depth: Plane): Layer {
        var x0 = w; var x1 = -1; var y0 = h; var y1 = -1
        for (y in 0 until h) { var a = 0; val b = y * w
            while (a < w && px[b + a] == 0) a++
            if (a == w) continue
            var z = w - 1; while (px[b + z] == 0) z--
            x0 = min(x0, a); x1 = max(x1, z); y0 = min(y0, y); y1 = y }
        if (x1 < 0) { x0 = 0; x1 = 0; y0 = 0; y1 = 0 }
        x0 = max(0, x0 - 1); y0 = max(0, y0 - 1); x1 = min(w - 1, x1 + 1); y1 = min(h - 1, y1 + 1)
        val cw = x1 - x0 + 1; val ch = y1 - y0 + 1
        return Layer(x0, y0, cw, ch, bytes(px, w, x0, y0, cw, ch), grid(depth, x0, y0, cw, ch, w, h))
    }

    private fun opaque(p: Picture) = bytes(p.px, p.w, 0, 0, p.w, p.h)

    private fun bytes(px: IntArray, w: Int, x0: Int, y0: Int, cw: Int, ch: Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(cw * ch * 4).order(ByteOrder.nativeOrder())
        rows(ch) { y -> val row = ByteArray(cw * 4)
            for (x in 0 until cw) { val c = px[(y0 + y) * w + x0 + x]; val i = x * 4
                row[i] = (c shr 16).toByte(); row[i + 1] = (c shr 8).toByte(); row[i + 2] = c.toByte(); row[i + 3] = (c ushr 24).toByte() }
            val o = b.duplicate(); o.position(y * cw * 4); o.put(row) }
        return b
    }

    /** Depth at the corners of the drawing mesh. */
    private fun grid(d: Plane, x0: Int, y0: Int, cw: Int, ch: Int, w: Int, h: Int): Plane {
        val cell = max(w, h) / 176f; val gw = max(2, (cw / cell).roundToInt() + 1); val gh = max(2, (ch / cell).roundToInt() + 1)
        val s = Ops.blur(d, 1); val g = Plane(gw, gh)
        for (y in 0 until gh) for (x in 0 until gw) {
            val px = x0 + cw * x / (gw - 1f); val py = y0 + ch * y / (gh - 1f)
            g[x, y] = s.sample(px / w * d.w - .5f, py / h * d.h - .5f)
        }
        return g
    }

    /** Steepest depth change inside a sheet: depth units per short side of the photo. */
    private fun steepness(l: Layer, short: Int): Float {
        val g = l.depth; val cx = l.w / (g.w - 1f) / short; val cy = l.h / (g.h - 1f) / short
        val v = FloatArray((g.w - 1) * (g.h - 1)); var k = 0
        for (y in 0 until g.h - 1) for (x in 0 until g.w - 1) {
            val a = abs(g[x + 1, y] - g[x, y]) / cx; val b = abs(g[x, y + 1] - g[x, y]) / cy; v[k++] = sqrt(a * a + b * b)
        }
        return Ops.percentile(v, .985f)
    }

    /** The depth that should stay still: the main thing near the middle, preferring what stands in front. */
    private fun subject(d: Plane, front: BooleanArray?): Float {
        fun median(only: BooleanArray?): Pair<Float, Double> {
            val ws = ArrayList<Pair<Float, Float>>()
            for (y in 0 until d.h step 6) for (x in 0 until d.w step 6) {
                if (only != null && !only[y * d.w + x]) continue
                val a = (x + .5f) / d.w * 2 - 1; val b = (y + .5f) / d.h * 2 - 1; val q = max(0f, 1 - (a * a + b * b)); if (q > 0) ws += d[x, y] to q
            }
            ws.sortBy { it.first }; val sum = ws.sumOf { it.second.toDouble() }; var t = 0.0
            for ((f, q) in ws) { t += q; if (t >= sum / 2) return f to sum }
            return .5f to 0.0
        }
        val all = median(null); val f = front?.let { median(it) } ?: return all.first
        return if (f.second > all.second * .12) f.first else all.first
    }

    private fun average(p: Picture): Int {
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (i in p.px.indices step 37) { val c = p.px[i]; r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255; n++ }
        return (255 shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }
}
