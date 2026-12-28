package app.drift.gl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import app.drift.App
import app.drift.core.*
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Draws one scene on one surface, with its own thread and graphics context. Used by the viewer and by the wallpaper.
 *
 * It draws only when the view changes. While hidden, the sensor is off and nothing runs.
 */
class SceneThread(context: Context, private val rotation: () -> Int, private val saveBattery: Boolean, private val onShown: (Scene) -> Unit = {}) {
    private val app = context.applicationContext as App
    private val thread = HandlerThread("drift-gl", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val h = Handler(thread.looper)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val sensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    // Everything below is only touched on the thread.
    private var egl: Egl? = null; private var renderer: Renderer? = null
    private var surface: Surface? = null; private var w = 0; private var ht = 0
    private var id: String? = null; private var loaded: String? = null; private var failed = false
    private var adjust = Adjust(); private val tracker = TiltTracker()
    private var visible = false; private var listening = false; private var posted = false; private var dirty = true
    private var lastFrame = 0L; private var lastDraw = 0L; private var turn = 0; private var turnAt = 0L
    private var dragX = 0f; private var dragY = 0f; private var dragging = false
    private var driftStart = 0L; private var revealAt = 0L; private var shownX = 9f; private var shownY = 9f; private var speed = 0f
    private var clock: Bitmap? = null; private var clockOn = false; private var clockAlpha = 0f; private var clockDirty = false
    private var saver = false; private var hiddenAt = 0L

    private val listener = object : SensorEventListener {
        private val q = FloatArray(4)
        override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        override fun onSensorChanged(e: SensorEvent) {
            if (!visible) return
            System.arraycopy(e.values, 0, q, 0, 4)
            if (e.timestamp - turnAt > 400_000_000L) { turnAt = e.timestamp; turn = rotation() }
            tracker.onRotation(q, e.timestamp, turn, adjust.sensitivity); if (!tracker.settled) schedule()
        }
    }
    private val frame = Choreographer.FrameCallback { now -> posted = false; onFrame(now) }

    // --- called from any thread ---
    fun surface(s: Surface, width: Int, height: Int) { h.post { attach(s, width, height) } }
    fun redrawNow() = blocking { dirty = true; draw() }
    fun surfaceGone() = blocking { egl?.detach(); surface = null; stop() }
    fun visible(v: Boolean) { h.post { if (v != visible) { visible = v; if (v) start() else stop() } } }
    fun scene(sceneId: String?, a: Adjust) { h.post { adjust = a; if (sceneId != id) { id = sceneId; val again = failed; failed = false; if (again && egl == null) lost() }; load(); dirty = true; clockDirty = true; sense(); schedule() } }
    fun adjust(a: Adjust) { h.post { val clockMoved = a.zoom != adjust.zoom || a.panX != adjust.panX || a.panY != adjust.panY; adjust = a; dirty = true; if (clockMoved) clockDirty = true; sense(); schedule() } }
    fun drag(dx: Float, dy: Float) { h.post { dragging = true; dragX = (dragX + dx).coerceIn(-1f, 1f); dragY = (dragY + dy).coerceIn(-1f, 1f); schedule() } }
    fun dragEnd() { h.post { dragging = false; schedule() } }
    fun reveal() { h.post { revealAt = -1; schedule() } }
    fun clock(b: Bitmap?, show: Boolean) { h.post { if (b != null) { clock = b; clockDirty = true }; clockOn = show; schedule() } }
    /** Gives graphics memory back while nobody is looking. The next visit loads the scene again. */
    fun trim() { h.post { if (!visible) { renderer?.clear(); loaded = null } } }
    fun release() { blocking { stop(); renderer?.release(); egl?.release(); egl = null; renderer = null; surface = null }; thread.quitSafely() }

    private fun blocking(f: () -> Unit) {
        val l = CountDownLatch(1); if (!h.post { try { f() } catch (e: Exception) { Log.w(TAG, "surface", e) } finally { l.countDown() } }) return
        l.await(1500, TimeUnit.MILLISECONDS)
    }

    // --- thread only ---
    private fun attach(s: Surface, width: Int, height: Int) {
        w = width; ht = height; turn = rotation(); clockDirty = true; dirty = true
        if (surface !== s || egl == null) {
            surface = s
            try { if (egl == null) open(); egl!!.attach(s) } catch (e: Exception) { Log.w(TAG, "attach", e); lost() }
            if (Build.VERSION.SDK_INT >= 30) runCatching { s.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
        }
        load(); draw(); if (visible) start()
    }

    private fun open() { egl = Egl(); renderer = Renderer(AndroidGl()).also { it.init() }; loaded = null }

    private fun lost() {
        runCatching { renderer?.forget(); egl?.release() }; egl = null; renderer = null; loaded = null
        val s = surface ?: return
        try { open(); egl!!.attach(s); load() } catch (e: Exception) { Log.w(TAG, "graphics unavailable", e); runCatching { egl?.release() }; egl = null; renderer = null; still() }
    }

    private fun load() {
        val want = id ?: return; val r = renderer ?: return; if (loaded == want || failed) return
        try {
            val s = SceneFile.load(app.store.sceneFile(want)); r.load(s); s.layers.forEach { it.release() }; loaded = want; tracker.reset(); clockDirty = true; driftStart = 0; onShown(s)
        } catch (e: Throwable) { // includes running out of memory
            Log.w(TAG, "scene $want", e); failed = true; runCatching { r.clear() }; loaded = null; still()
        }
    }

    /** Whatever goes wrong, show the flat photo instead of a black screen. */
    private fun still() {
        val s = surface ?: return; val want = id ?: return
        try {
            renderer?.forget(); egl?.release(); egl = null; renderer = null
            val b = app.store.still(want) ?: return; val c = s.lockHardwareCanvas()
            try { cover(c, b) } finally { s.unlockCanvasAndPost(c) }
        } catch (e: Exception) { Log.w(TAG, "still", e) }
    }

    private fun cover(c: Canvas, b: Bitmap) {
        val k = max(c.width / b.width.toFloat(), c.height / b.height.toFloat()); val bw = (c.width / k).toInt(); val bh = (c.height / k).toInt()
        val x = (b.width - bw) / 2; val y = (b.height - bh) / 2; c.drawBitmap(b, Rect(x, y, x + bw, y + bh), Rect(0, 0, c.width, c.height), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    private fun start() {
        // Picked up again after a while: however the phone is held now is the new resting position.
        if (hiddenAt != 0L && System.nanoTime() - hiddenAt > 4_000_000_000L) { tracker.reset(); shownX = 0f; shownY = 0f }
        hiddenAt = 0L; saver = saveBattery && power.isPowerSaveMode; lastFrame = 0; if (egl != null) load(); dirty = true; sense(); schedule()
    }
    private fun stop() { if (hiddenAt == 0L) hiddenAt = System.nanoTime(); listen(false); Choreographer.getInstance().removeFrameCallback(frame); posted = false }

    private fun auto() = (adjust.autoDrift || sensor == null) && !app.animationsOff
    private fun moving() = visible && surface != null && renderer != null && adjust.threeD && !saver
    private fun sense() = listen(moving() && !auto())
    private fun listen(on: Boolean) {
        if (on == listening || sensor == null) return
        listening = on; if (on) { sensors!!.registerListener(listener, sensor, 16_666, h) } else sensors!!.unregisterListener(listener)
    }

    private fun schedule() { if (!posted && visible && surface != null && renderer != null) { posted = true; Choreographer.getInstance().postFrameCallback(frame) } }

    private fun onFrame(now: Long) {
        if (!visible || surface == null || renderer == null) return
        // 60 at most, also on 90 and 120 Hz screens; 30 when the picture barely moves.
        val gap = if (speed < .3f && !dragging && revealAt == 0L && !dirty) 30_000_000L else 14_500_000L
        if (now - lastDraw < gap) { schedule(); return }
        val dt = if (lastFrame == 0L) .016f else ((now - lastFrame) / 1e9f).coerceIn(.001f, .1f); lastFrame = now
        var more = false; var x = 0f; var y = 0f
        if (moving()) {
            if (auto()) {
                if (driftStart == 0L) driftStart = now
                val t = (now - driftStart) / 1e9f; val p = AutoDrift.at(t); val k = smoothstep(0f, 2.5f, t); x = p[0] * k; y = p[1] * k; more = true
            } else { tracker.step(dt); x = tracker.x; y = tracker.y; more = !tracker.settled }
        }
        if (!dragging && (dragX != 0f || dragY != 0f)) { val k = exp(-dt / .28f); dragX *= k; dragY *= k; if (abs(dragX) + abs(dragY) < .002f) { dragX = 0f; dragY = 0f } else more = true }
        x = (x + dragX).coerceIn(-1f, 1f); y = (y + dragY).coerceIn(-1f, 1f)
        if (revealAt == -1L) { revealAt = now; if (app.animationsOff) revealAt = 0 }
        if (revealAt > 0) {
            val t = (now - revealAt) / 2.6e9f
            if (t >= 1f) revealAt = 0 else { val k = smoothstep(0f, .35f, t); amount = k; x = (x + .85f * sin(2 * PI.toFloat() * t) * (1 - t)).coerceIn(-1f, 1f); more = true }
        }
        if (revealAt == 0L) amount = 1f
        val fade = if (clockOn) 1f else 0f
        if (clockAlpha != fade) { clockAlpha += (fade - clockAlpha).coerceIn(-dt * 4, dt * 4); dirty = true; more = true }
        speed = (abs(x - shownX) + abs(y - shownY)) / dt
        if (dirty || abs(x - shownX) + abs(y - shownY) > .0008f) { shownX = x; shownY = y; lastDraw = now; draw() }
        if (more) schedule() else { lastFrame = 0; speed = 1f }
    }

    private var amount = 1f

    private fun draw() {
        val r = renderer ?: return; val e = egl ?: return; if (surface == null || w == 0) return
        if (loaded == null) { if (failed) still(); return }
        if (clockDirty) placeClock(r)
        r.overlayAlpha = clockAlpha
        val x = if (shownX > 1f) 0f else shownX; val y = if (shownY > 1f) 0f else shownY
        r.draw(adjust, x, y, w, ht, 1f, amount); dirty = false
        when (e.swap()) { Egl.Swap.OK -> Unit; Egl.Swap.CONTEXT_LOST -> { lost(); dirty = true; schedule() }; Egl.Swap.SURFACE_GONE -> Log.w(TAG, "surface gone") }
    }

    private fun placeClock(r: Renderer) {
        clockDirty = false; val b = clock ?: return; val s = r.scene ?: return
        val v = Framing.view(s, adjust, w, ht); val buf = ByteBuffer.allocateDirect(b.byteCount); b.copyPixelsToBuffer(buf); buf.rewind()
        val portrait = ht > w; val f = Framing.focus(s, adjust); val back = s.layers[0]
        r.setOverlay(b.width, b.height, buf, v.cx, v.cy + v.hh * (if (portrait) .54f else .3f), 2 * v.hw * (if (portrait) .78f else .36f), (f - .3f).coerceIn(back.minDepth, back.maxDepth))
    }

    companion object { private const val TAG = "Drift"; val hasGyro = { c: Context -> c.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) != null } }
}
