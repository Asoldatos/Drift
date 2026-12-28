package app.drift.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.Properties
import kotlin.math.*
import kotlin.random.Random

class CoreTest {
    private val W = 480; private val H = 640

    /** A striped wall with a disc floating in front of it. The true depth is known. */
    private fun inside(x: Int, y: Int) = hypot(x - W / 2f, y - H / 2f) < 130
    private val photo = Picture(W, H, IntArray(W * H) { i -> val x = i % W; val y = i / W
        if (inside(x, y)) 0xFFC03020.toInt() else (0xFF000000.toInt() or (if ((x / 16) % 2 == 0) 0x3060A0 else 0x5080C0)) })
    private val nearHigh = Plane(W, H, FloatArray(W * H) { if (inside(it % W, it / W)) 5f else .5f })
    private val farHigh = nearHigh.map { 1 / it }

    private val smoothFill = Inpainter { p, keep ->
        val w = Plane(p.w, p.h, FloatArray(keep.size) { keep[it].toFloat() }); val c = Ops.pullPush(listOf(16, 8, 0).map { Ops.channel(p, it) }, w)
        Picture(p.w, p.h, IntArray(p.px.size) { Ops.pack(255f, c[0].v[it] * 255, c[1].v[it] * 255, c[2].v[it] * 255) }) }
    private fun build(d: Plane = nearHigh, k: DepthKind = DepthKind.INVERSE) = SceneBuilder({ RawDepth(d, k) }, smoothFill).build(photo)
    private val scene by lazy { build() }

    // --- depth direction ---
    @Test fun `near is 1 and far is 0 for both kinds of model`() {
        for (raw in listOf(RawDepth(nearHigh, DepthKind.INVERSE), RawDepth(farHigh, DepthKind.DISTANCE))) {
            val n = Depths.normalise(raw); assertEquals(1f, n[W / 2, H / 2], .01f); assertEquals(0f, n[4, 4], .01f)
        }
    }
    @Test fun `distance is converted to be linear in inverse depth`() {
        val z = Plane(101, 1, FloatArray(101) { 1 / (.1f + it * .01f) }); val n = Depths.normalise(RawDepth(z, DepthKind.DISTANCE))
        for (i in 10..90) assertEquals(i / 100f, n.v[i], .012f)
    }
    @Test fun `outliers do not squeeze the range`() {
        val r = Random(1); val v = FloatArray(10000) { r.nextFloat() }; v[5] = 900f; v[9] = -900f
        assertEquals(.5f, Ops.percentile(Depths.normalise(RawDepth(Plane(100, 100, v), DepthKind.INVERSE)).v, .5f), .05f)
    }
    @Test fun `same scene whichever model kind made the depth`() {
        val other = build(farHigh, DepthKind.DISTANCE); assertEquals(scene.layers.size, other.layers.size)
        for (s in listOf(scene, other)) { val b = s.layers[0].depth; val edge = b.sample((W / 2f + 125) / W * b.w, b.h / 2f); assertTrue("$edge", s.layers.last().minDepth > .9f && edge < .1f) }
    }
    @Test fun `flat pictures get only a gentle effect`() {
        val s = build(Plane(W, H, FloatArray(W * H) { 2.5f + (it % W) / W.toFloat() * .8f })); assertTrue(s.flat); assertEquals(1, s.layers.size); assertTrue(s.maxShift <= .02f)
        assertFalse(scene.flat)
    }

    // --- mask expansion and layers ---
    private fun px(l: Layer, x: Int, y: Int, c: Int): Int {
        val a = x + scene.pad - l.x; val b = y + scene.pad - l.y; return if (a !in 0 until l.w || b !in 0 until l.h) 0 else l.rgba.get((b * l.w + a) * 4 + c).toInt() and 255 }
    @Test fun `no subject colour is left in the background around the outline`() {
        val back = scene.layers[0]
        for (deg in 0 until 360 step 5) for (r in listOf(110, 122, 129, 131, 134)) {
            val x = (W / 2 + r * cos(deg * PI / 180)).roundToInt(); val y = (H / 2 + r * sin(deg * PI / 180)).roundToInt()
            assertTrue("red at $deg/$r: ${px(back, x, y, 0)}", px(back, x, y, 0) < 110)
        }
    }
    @Test fun `front sheet is solid inside and empty far outside`() {
        val f = scene.layers.last(); assertEquals(255, px(f, W / 2, H / 2, 3)); assertEquals(255, px(f, W / 2 + 118, H / 2, 3)); assertEquals(0, px(f, 20, 20, 3))
    }
    @Test fun `stacking the sheets gives back the photo`() {
        var worst = 0
        for (y in 0 until H step 3) for (x in 0 until W step 3) for (c in 0..2) {
            var v = 0f; for (l in scene.layers) v = px(l, x, y, c) + v * (1 - px(l, x, y, 3) / 255f)
            worst = max(worst, abs(v.roundToInt() - (photo.px[y * W + x] shr (16 - 8 * c) and 255)))
        }
        assertTrue("worst $worst", worst <= 4)
    }

    // --- camera ---
    private fun project(m: FloatArray, x: Float, y: Float, d: Float): Pair<Float, Float> {
        fun r(i: Int) = m[i] * x + m[4 + i] * y + m[8 + i] * d + m[12 + i]
        return r(0) / r(3) to r(1) / r(3) }
    @Test fun `centre view is the photo itself at every depth`() {
        val m = Renderer.matrix(View(0f, 0f, .5f, .8f), .6f, 0f, 0f)
        for (d in listOf(0f, .3f, 1f)) { val p = project(m, .2f, -.4f, d); assertEquals(.4f, p.first, 1e-5f); assertEquals(-.5f, p.second, 1e-5f) }
    }
    @Test fun `focus stays still, the background follows the eye and the foreground goes the other way`() {
        val m = Renderer.matrix(View(0f, 0f, .5f, .5f), .6f, .06f, 0f)
        assertEquals(0f, project(m, 0f, 0f, .6f).first, 1e-3f); assertTrue(project(m, 0f, 0f, 0f).first > .02f); assertTrue(project(m, 0f, 0f, 1f).first < -.02f)
    }
    @Test fun `the picture always covers the screen, at every zoom, pan, strength and screen shape`() {
        val r = Random(3)
        repeat(4000) {
            val a = Adjust(r.nextFloat() * 1.5f, r.nextFloat(), 1f, 1 + r.nextFloat() * 4, r.nextFloat() * 2 - 1, r.nextFloat() * 2 - 1)
            val v = if (it % 2 == 0) Framing.view(scene, a, 1080, 2392) else Framing.view(scene, a, 2392, 1080); val lim = Framing.limits(scene, a, v)
            val m = Renderer.matrix(v, Framing.focus(scene, a), lim[0] * (if (it % 3 == 0) -1 else 1), lim[1] * (if (it % 5 == 0) -1 else 1))
            val ex = scene.w / scene.short / 2; val ey = scene.h / scene.short / 2
            for (d in listOf(scene.layers[0].minDepth, scene.layers[0].maxDepth)) {
                assertTrue(project(m, ex, ey, d).first >= .999f); assertTrue(project(m, -ex, ey, d).first <= -.999f)
                assertTrue(project(m, ex, ey, d).second >= .999f); assertTrue(project(m, ex, -ey, d).second <= -.999f)
            }
        }
    }
    @Test fun `near and far never slide further apart than what was filled in`() {
        val lim = Framing.limits(scene, Adjust(strength = 1.5f, zoom = 3f), Framing.view(scene, Adjust(zoom = 3f), 1080, 2392))
        assertTrue(lim[0] * Framing.K <= SceneBuilder.REACH * 1.2f / .9f); assertTrue(lim[0] > .02f)
    }
    @Test fun `3D off means no movement`() = assertEquals(0f, Framing.limits(scene, Adjust(threeD = false), Framing.view(scene, Adjust(), 9, 20)).max(), 0f)

    // --- tilt ---
    private fun turn(ax: Float, ay: Float, deg: Float): FloatArray { val s = sin(deg * PI.toFloat() / 360); return floatArrayOf(ax * s, ay * s, 0f, cos(deg * PI.toFloat() / 360)) }
    private fun mul(a: FloatArray, b: FloatArray) = floatArrayOf(a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1], a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3], a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2])
    private fun tilt(pose: FloatArray, by: FloatArray, rot: Int = 0): TiltTracker { val t = TiltTracker(); t.onRotation(pose, 1, rot)
        for (i in 1..12) { t.onRotation(mul(pose, by), 1 + i * 16_000_000L, rot); t.step(.016f) }; repeat(20) { t.step(.016f) }; return t }

    @Test fun `tilt works the same in any resting position`() {
        for (pose in listOf(floatArrayOf(0f, 0f, 0f, 1f), turn(1f, 0f, 90f), turn(1f, 0f, 170f), turn(0f, 1f, -80f), mul(turn(1f, 0f, 60f), turn(0f, 1f, 70f)))) {
            val t = tilt(pose, turn(0f, 1f, 8f)); assertTrue("x ${t.x}", t.x < -.35f && t.x > -.6f); assertEquals(0f, t.y, .03f)
        }
    }
    @Test fun `tilt direction is right for each screen rotation`() {
        val still = floatArrayOf(0f, 0f, 0f, 1f); val away = turn(0f, 1f, 8f) // the phone's own right edge moves away
        assertTrue(tilt(still, away, 0).x < -.3f); assertTrue(tilt(still, away, 1).y < -.3f); assertTrue(tilt(still, away, 2).x > .3f); assertTrue(tilt(still, away, 3).y > .3f)
    }
    @Test fun `tilt never passes its limit and eases into it`() {
        var last = 0f; for (d in 0..170 step 5) { val t = tilt(floatArrayOf(0f, 0f, 0f, 1f), turn(1f, 0f, d.toFloat())); assertTrue(abs(t.y) <= 1f); if (d <= 40) { assertTrue(t.y >= last); last = t.y } }
        assertTrue(TiltTracker.soft(3f) - TiltTracker.soft(2f) < .05f)
    }
    @Test fun `the resting position slowly follows the phone`() {
        val t = TiltTracker(); val p = turn(0f, 1f, 10f); t.onRotation(floatArrayOf(0f, 0f, 0f, 1f), 1, 0); var at = 0f
        for (i in 1..2400) { t.onRotation(p, 1 + i * 16_000_000L, 0); t.step(.016f); if (i == 60) at = abs(t.x) }
        assertTrue(at > .4f); assertTrue("${t.x}", abs(t.x) < .05f); assertTrue(t.settled)
    }
    @Test fun `smoothing has no overshoot and settles quickly`() {
        val t = TiltTracker(); t.onRotation(floatArrayOf(0f, 0f, 0f, 1f), 1, 0); t.onRotation(turn(1f, 0f, 10f), 2, 0); var m = 0f
        repeat(16) { t.step(.0166f); assertTrue(t.y >= m - 1e-4f); m = t.y }; assertTrue(m > .5f)
    }
    @Test fun `automatic drift loops exactly and stays inside the limits`() {
        for (i in 0..400) { val p = AutoDrift.at(i * AutoDrift.period / 400); assertTrue(abs(p[0]) <= 1 && abs(p[1]) <= 1) }
        assertArrayEquals(AutoDrift.at(0f), AutoDrift.at(AutoDrift.period), 1e-3f)
    }

    // --- saving and loading ---
    @Test fun `scenes survive saving and loading unchanged`() {
        val f = File.createTempFile("scene", ".bin"); SceneFile.save(scene, f); val s = SceneFile.load(f)
        assertEquals(scene.w, s.w); assertEquals(scene.pad, s.pad); assertEquals(scene.focus, s.focus, 0f); assertEquals(scene.maxShift, s.maxShift, 0f); assertEquals(scene.layers.size, s.layers.size)
        for ((a, b) in scene.layers.zip(s.layers)) { a.rgba.rewind(); b.rgba.rewind(); assertEquals(a.rgba, b.rgba); assertArrayEquals(a.depth.v, b.depth.v, 2e-5f) }
    }
    @Test fun `a damaged or cut-off file is refused, never half shown`() {
        val f = File.createTempFile("scene", ".bin"); SceneFile.save(scene, f); val b = f.readBytes()
        for (n in listOf(3, 40, b.size / 2, b.size - 1)) { f.writeBytes(b.copyOf(n)); assertThrows(IOException::class.java) { SceneFile.load(f) } }
        val c = b.copyOf(); c[b.size * 2 / 3] = (c[b.size * 2 / 3] + 1).toByte(); f.writeBytes(c); assertThrows(IOException::class.java) { SceneFile.load(f) }
    }
    @Test fun `adjustments survive saving, and nonsense is corrected`() {
        val a = Adjust(1.2f, .4f, 2f, 1.7f, -.3f, .8f, false, true, true); assertEquals(a, Adjust.from(a.toProperties()))
        val p = Properties(); p["zoom"] = "-9"; p["strength"] = "NaN"; p["focus"] = "x"; val b = Adjust.from(p); assertEquals(1f, b.zoom); assertEquals(1f, b.strength); assertEquals(-1f, b.focus)
    }
    @Test fun `model input sides are multiples of 14`() { for ((w, h) in listOf(4000 to 3000, 1080 to 2400, 9000 to 1000, 50 to 50)) { val (a, b) = DepthAnythingV2.inputSize(w, h, 490000); assertEquals(0, a % 14); assertEquals(0, b % 14); assertTrue(a * b < 560000) } }
    @Test fun `tiny and very thin pictures still give a scene`() {
        for ((w, h) in listOf(1 to 1, 3 to 40, 40 to 3, 24 to 24, 25 to 700)) {
            val s = SceneBuilder({ RawDepth(nearHigh, DepthKind.INVERSE) }, smoothFill).build(Picture(w, h, IntArray(w * h) { Ops.pack(255f, 90f, 90f, 90f) }))
            assertTrue(s.layers.isNotEmpty()); if (minOf(w, h) < 24) assertTrue(s.flat)
        }
    }
    @Test fun `new scenes are framed on the subject`() {
        val w = 90; val h = 60; val near = Plane(w, h, FloatArray(w * h) { val x = it % w; val y = it / w; if (x in 60..80 && y in 15..55) 1f else .1f })
        val s = SceneBuilder({ RawDepth(near, DepthKind.INVERSE) }, smoothFill).build(Picture(900, 600, IntArray(900 * 600) { Ops.pack(255f, 90f, (it % 900) / 4f, 90f) }))
        val a = Framing.suggest(s, .46f); val v = Framing.view(s, a, 460, 1000)
        assertEquals(.78f, Framing.toPhoto(s, v, .5f, .5f)[0], .05f); assertEquals(0f, a.panY)
        assertEquals(Adjust(), Framing.suggest(s, 1.5f)) // nothing is cropped, so nothing to choose
    }
}
