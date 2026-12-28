package app.drift.ui

import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.drift.SceneInfo
import app.drift.core.AutoDrift
import app.drift.core.Framing
import app.drift.core.TiltTracker
import app.drift.core.smoothstep
import app.drift.drift
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlin.math.max

/** One shared tilt for everything that moves gently on a screen. Runs only while the screen is in front. */
@Composable
fun rememberTilt(): State<Offset> {
    val out = remember { mutableStateOf(Offset.Zero) }; val c = LocalContext.current; val view = LocalView.current; val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val m = c.getSystemService(SensorManager::class.java); val s = m?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR); val t = TiltTracker(rangeDegrees = 20f)
            val l = object : SensorEventListener { val q = FloatArray(4); override fun onAccuracyChanged(a: Sensor?, b: Int) = Unit
                override fun onSensorChanged(e: SensorEvent) { System.arraycopy(e.values, 0, q, 0, 4); @Suppress("DEPRECATION") t.onRotation(q, e.timestamp, view.display?.rotation ?: 0) } }
            if (s != null) m.registerListener(l, s, SensorManager.SENSOR_DELAY_GAME) else if (c.drift.animationsOff) awaitCancellation()
            try {
                var last = 0L; var start = 0L
                while (true) withFrameNanos { n ->
                    if (start == 0L) start = n
                    if (last == 0L || n - last > 14_000_000) {
                        if (s != null) { t.step(if (last == 0L) .016f else (n - last) / 1e9f); if ((out.value - Offset(t.x, t.y)).getDistance() > .003f) out.value = Offset(t.x, t.y) }
                        else { val sec = (n - start) / 1e9f; val p = AutoDrift.at(sec); val k = smoothstep(0f, 2f, sec); out.value = Offset(p[0] * k, p[1] * k) }
                        last = n
                    }
                }
            } finally { m?.unregisterListener(l) }
        }
    }
    return out
}

/** A scene drawn from its small previews: sheets sliding over each other. Cheap enough for a whole grid. */
@Composable
fun ScenePreview(s: SceneInfo, tilt: State<Offset>, modifier: Modifier = Modifier) {
    val store = LocalContext.current.drift.store
    val sheets by produceState(emptyList<ImageBitmap>(), s.id) { value = withContext(Dispatchers.IO) { s.depths.indices.mapNotNull { BitmapFactory.decodeFile(store.preview(s.id, it).path)?.asImageBitmap() } } }
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (sheets.isEmpty()) 0f else 1f, androidx.compose.animation.core.tween(350), label = "in")
    Canvas(modifier) {
        if (sheets.size != s.depths.size) return@Canvas
        val b = sheets[0]; val a = s.adjust; val pad = .055f // hides the invented border
        val k = max(size.width / (b.width * (1 - 2 * pad)), size.height / (b.height * (1 - 2 * pad))) * a.zoom
        val roomX = (b.width * k * (1 - 2 * pad) - size.width) / 2; val roomY = (b.height * k * (1 - 2 * pad) - size.height) / 2
        val f = Framing.focus2(a, s.focus); val reach = if (a.threeD) s.shift * a.strength * minOf(b.width, b.height) * k else 0f; val t = tilt.value
        clipRect { sheets.forEachIndexed { i, img ->
            val d = (f - s.depths[i]) * reach; val x = size.width / 2 - b.width * k / 2 - a.panX * roomX + t.x * d; val y = size.height / 2 - b.height * k / 2 + a.panY * roomY - t.y * d
            drawImage(img, androidx.compose.ui.unit.IntOffset.Zero, androidx.compose.ui.unit.IntSize(img.width, img.height), androidx.compose.ui.unit.IntOffset(x.toInt(), y.toInt()), androidx.compose.ui.unit.IntSize((b.width * k).toInt() + 1, (b.height * k).toInt() + 1), alpha, filterQuality = FilterQuality.Medium)
        } }
    }
}

/** What the library shows before the first photo: a small landscape in four sheets that moves the way scenes do. */
@Composable
fun Landscape(tilt: State<Offset>, modifier: Modifier = Modifier) = Canvas(modifier) {
    val w = size.width; val h = size.height; val t = tilt.value
    drawRect(Brush.verticalGradient(listOf(Color(0xFF131722), Color(0xFF3A3F55), Color(0xFFB98A74), Color(0xFFF0C9A0)), endY = h * .72f))
    fun hill(base: Float, amp: Float, freq: Float, ph: Float, d: Float, c: Color, c2: Color) {
        val dx = t.x * d * w; val dy = -t.y * d * w; val p = Path(); p.moveTo(-w * .2f, h * 1.2f); var x = -w * .2f
        while (x <= w * 1.2f) { val u = x / w; p.lineTo(x + dx, h * (base - amp * (kotlin.math.sin(u * freq + ph) * .6f + kotlin.math.sin(u * freq * 2.3f + ph * 2) * .4f)) + dy); x += w / 60 }
        p.lineTo(w * 1.2f, h * 1.2f); p.close(); drawPath(p, Brush.verticalGradient(listOf(c, c2), startY = h * (base - amp), endY = h))
    }
    drawCircle(Color(0xFFFFE6C4), w * .085f, Offset(w * .66f + t.x * .05f * w, h * .43f - t.y * .05f * w))
    hill(.60f, .05f, 5f, .4f, .036f, Color(0xFF8A7F92), Color(0xFF5B5A73)); hill(.69f, .055f, 4.2f, 2.1f, .02f, Color(0xFF56566F), Color(0xFF34384D))
    hill(.79f, .05f, 3.6f, 4f, 0f, Color(0xFF2C3143), Color(0xFF191C28)); hill(.93f, .05f, 3f, .9f, -.03f, Color(0xFF14161F), Color(0xFF0B0B0D))
}
