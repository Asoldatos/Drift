package app.drift.core

import kotlin.math.*

/**
 * Turns the phone's orientation into a calm view offset, x and y each in -1..1.
 *
 * Tilt is measured from a resting pose that slowly follows the phone, so it works the same at a desk or lying in bed.
 */
class TiltTracker(private val rangeDegrees: Float = 16f, private val recentreSeconds: Float = 9f, private val smoothSeconds: Float = .055f) {
    var x = 0f; private set
    var y = 0f; private set
    private var vx = 0f; private var vy = 0f
    private var rest: FloatArray? = null
    private var target = floatArrayOf(0f, 0f)
    private var last = 0L

    /** True once the smoothed value has caught up, so nothing needs redrawing. */
    val settled get() = abs(target[0] - x) < .0012f && abs(target[1] - y) < .0012f && abs(vx) + abs(vy) < .004f

    fun reset() { rest = null; last = 0; vx = 0f; vy = 0f; target = floatArrayOf(0f, 0f) }

    /**
     * @param q rotation quaternion x,y,z,w from the game rotation vector sensor
     * @param displayRotation quarter turns of the screen: 0, 1, 2 or 3 (Surface.ROTATION_*)
     */
    fun onRotation(q: FloatArray, timeNanos: Long, displayRotation: Int, sensitivity: Float = 1f) {
        val n = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]); if (!(n > .5f)) return
        val c = floatArrayOf(q[0] / n, q[1] / n, q[2] / n, q[3] / n)
        var r = rest
        val dt = if (last == 0L) .016f else ((timeNanos - last) / 1e9f).coerceIn(0f, .25f)
        if (r == null || timeNanos - last > 3_000_000_000L) { r = c; rest = c }
        last = timeNanos
        val range = rangeDegrees / sensitivity * (PI.toFloat() / 180)
        var a = delta(r, c); val mag = hypot(a[0], a[1])
        // Slow re-centring, quicker once the tilt is past its useful range so the way back responds at once.
        var k = 1 - exp(-dt / recentreSeconds)
        if (mag > range * 1.6f) k = max(k, 1 - exp(-dt / .7f))
        rest = slerp(r, c, k); a = delta(rest!!, c)
        val v = toScreen(a, displayRotation)
        target[0] = soft(v[0] / range); target[1] = soft(v[1] / range)
    }

    /** Advances the smoothing; call once per frame. A critically damped spring: no overshoot, no visible lag. */
    fun step(dt: Float) {
        val d = dt.coerceIn(0f, .1f); val w = 1 / smoothSeconds; val e = exp(-w * d)
        val dx = x - target[0]; val tx = (vx + w * dx) * d; x = target[0] + (dx + tx) * e; vx = (vx - w * tx) * e
        val dy = y - target[1]; val ty = (vy + w * dy) * d; y = target[1] + (dy + ty) * e; vy = (vy - w * ty) * e
    }

    companion object {
        /** Eases softly into the limit instead of stopping dead. Never exceeds 1. */
        fun soft(v: Float) = tanh(v)

        /** Rotation from rest to now, in the phone's own axes, as an angle about x and about y (radians). */
        private fun delta(r: FloatArray, c: FloatArray): FloatArray {
            val x = -r[0]; val y = -r[1]; val z = -r[2]; val w = r[3]
            var ox = w * c[0] + x * c[3] + y * c[2] - z * c[1]; var oy = w * c[1] - x * c[2] + y * c[3] + z * c[0]
            val oz = w * c[2] + x * c[1] - y * c[0] + z * c[3]; var ow = w * c[3] - x * c[0] - y * c[1] - z * c[2]
            if (ow < 0) { ox = -ox; oy = -oy; ow = -ow }
            val s = sqrt(ox * ox + oy * oy + oz * oz); if (s < 1e-7f) return floatArrayOf(0f, 0f)
            val a = 2 * atan2(s, ow) / s; return floatArrayOf(ox * a, oy * a)
        }

        /** The viewer's eye as the phone sees it: turning the right edge away moves the eye towards the left side of the window. */
        private fun toScreen(a: FloatArray, rot: Int): FloatArray {
            val ex = -a[1]; val ey = a[0]
            return when (rot and 3) { 1 -> floatArrayOf(-ey, ex); 2 -> floatArrayOf(-ex, -ey); 3 -> floatArrayOf(ey, -ex); else -> floatArrayOf(ex, ey) }
        }

        private fun slerp(a: FloatArray, b: FloatArray, t: Float): FloatArray {
            val d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]; val s = if (d < 0) -1 else 1
            val o = FloatArray(4) { a[it] * (1 - t) + s * b[it] * t }; val n = sqrt(o[0] * o[0] + o[1] * o[1] + o[2] * o[2] + o[3] * o[3])
            for (i in 0..3) o[i] /= n; return o
        }
    }
}

/** The slow, gentle camera movement used without a gyroscope. Loops exactly every [period] seconds. */
object AutoDrift {
    const val period = 14f
    fun at(seconds: Float, period: Float = this.period): FloatArray {
        val t = 2 * PI.toFloat() * (seconds % period) / period
        return floatArrayOf(.72f * sin(t), .38f * sin(2 * t + .6f) * .7f + .2f * cos(t))
    }
}

/** What part of the photo is on screen, in units of the photo's short side with 0,0 at its centre and y up. */
class View(val cx: Float, val cy: Float, val hw: Float, val hh: Float)

/** Works out framing and how far the eye may move without showing an empty edge or an unfilled area. */
object Framing {
    /** Perspective strength: inverse depth spans 1-K*focus .. 1+K*(1-focus) with the focus plane at distance 1. */
    const val K = .9f

    fun view(s: Scene, a: Adjust, screenW: Int, screenH: Int): View {
        val pw = s.photoW / s.short / 2; val ph = s.photoH / s.short / 2; val asp = screenW.toFloat() / max(1, screenH)
        var hw = pw; var hh = pw / asp; if (hh > ph) { hh = ph; hw = ph * asp }
        hw /= a.zoom; hh /= a.zoom
        return View(a.panX * (pw - hw), a.panY * (ph - hh), hw, hh)
    }

    /** Where a new scene starts on a screen of this shape: with the subject in the middle, if there is one. */
    fun suggest(s: Scene, aspect: Float): Adjust {
        if (s.flat || s.layers.size < 2) return Adjust()
        val d = s.depthMap; val back = Ops.percentile(d.v, .1f); val top = Ops.percentile(d.v, .98f); val cut = back + (top - back) * .6f
        val col = FloatArray(d.w); val row = FloatArray(d.h); var sum = 0f
        for (y in 0 until d.h) for (x in 0 until d.w) if (d[x, y] > cut) { col[x] += 1f; row[y] += 1f; sum += 1f }
        if (sum < d.v.size * .02f || sum > d.v.size * .6f) return Adjust()
        // Half of the subject lies on either side of this point.
        fun middle(a: FloatArray): Float { var t = 0f; for (i in a.indices) { t += a[i]; if (t >= sum / 2) return (i + .5f) / a.size }; return .5f }
        val v = view(s, Adjust(), (aspect * 1000).toInt(), 1000); val pw = s.photoW / s.short / 2; val ph = s.photoH / s.short / 2
        fun pan(at: Float, half: Float, room: Float) = if (room < half * .02f) 0f else (at * half / room).coerceIn(-1f, 1f)
        return Adjust(panX = pan(middle(col) * 2 - 1, pw, pw - v.hw), panY = pan(1 - middle(row) * 2, ph, ph - v.hh))
    }

    fun focus(s: Scene, a: Adjust) = focus2(a, s.focus)
    fun focus2(a: Adjust, own: Float) = if (a.focus >= 0) a.focus else own

    /** Largest eye offset on each axis for this framing. */
    fun limits(s: Scene, a: Adjust, v: View): FloatArray {
        if (!a.threeD) return floatArrayOf(0f, 0f)
        val f = focus(s, a); val free = s.maxShift / K
        // Every sheet that reaches the canvas edge must still cover the screen edge after sliding.
        val dev = s.layers.maxOf { max(abs(it.minDepth - f), abs(it.maxDepth - f)) }.coerceAtLeast(.05f)
        // On its arc the eye also comes slightly closer, which shrinks far things by up to 0.6%.
        val w = s.w / s.short / 2; val h = s.h / s.short / 2; val mx = w * .994f - (abs(v.cx) + v.hw); val my = h * .994f - (abs(v.cy) + v.hh)
        val e = min(free * min(a.strength, 1.5f), s.maxShift * 1.15f / K)
        return floatArrayOf(min(e, max(0f, mx) * .97f / (K * dev)), min(e, max(0f, my) * .97f / (K * dev)))
    }

    /** Converts a point on screen (0..1 from the top left) to photo coordinates (0..1 from the top left). */
    fun toPhoto(s: Scene, v: View, sx: Float, sy: Float): FloatArray {
        val x = v.cx + (sx * 2 - 1) * v.hw; val y = v.cy + (1 - sy * 2) * v.hh
        return floatArrayOf((x * s.short / s.photoW + .5f).coerceIn(0f, 1f), (.5f - y * s.short / s.photoH).coerceIn(0f, 1f))
    }
}
