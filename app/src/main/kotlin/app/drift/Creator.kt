package app.drift

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import app.drift.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.io.FileInputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

sealed interface Making {
    data object Idle : Making
    data class Working(val photo: Bitmap?, val stage: Stage, val progress: Float) : Making
    data class Done(val id: String, val flat: Boolean, val millis: Long) : Making
    data class Failed(val reason: Reason) : Making
    enum class Reason { UNREADABLE, MEMORY, OTHER }
}

/** Turns a chosen photo into a saved scene, away from the screen so rotating the phone does not interrupt it. */
class Creator(private val app: App) {
    private val state = MutableStateFlow<Making>(Making.Idle); val making: StateFlow<Making> = state
    @Volatile private var run = 0

    fun reset() { run++; state.value = Making.Idle }

    fun start(uri: Uri) {
        val me = ++run; state.value = Making.Working(null, Stage.DEPTH, 0f)
        fun say(m: Making) { if (me == run) state.value = m }
        app.scope.launch {
            val t = System.nanoTime()
            val photo = try { read(uri) } catch (e: OutOfMemoryError) { say(Making.Failed(Making.Reason.MEMORY)); return@launch } catch (e: Exception) { Log.w("Drift", "read", e); say(Making.Failed(Making.Reason.UNREADABLE)); return@launch }
            say(Making.Working(photo, Stage.DEPTH, .04f))
            try {
                val quick = BuildConfig.DEPTH_AREA < 100_000 // test builds for slow emulators
                val pic = Picture(photo.width, photo.height); photo.getPixels(pic.px, 0, photo.width, 0, 0, photo.width, photo.height)
                val threads = Runtime.getRuntime().availableProcessors().let { if (it >= 8) 4 else max(1, it - 1) }
                MiGan(model("migan.onnx"), threads).use { fill ->
                    val scene = SceneBuilder(DepthAnythingV2(model("dav2s_int8.onnx"), threads, BuildConfig.DEPTH_AREA), if (quick) SMOOTH else fill) { Log.i("Drift", it) }.build(pic) { s, p -> say(Making.Working(photo, s, max(.04f, p))) }
                    if (me != run) return@launch
                    val id = app.store.add(scene, photo, ""); val ms = (System.nanoTime() - t) / 1_000_000; Log.i("Drift", "created in $ms ms")
                    say(Making.Done(id, scene.flat, ms))
                }
            } catch (e: OutOfMemoryError) { say(Making.Failed(Making.Reason.MEMORY)) } catch (e: Exception) { Log.e("Drift", "create", e); say(Making.Failed(Making.Reason.OTHER)) }
        }
    }

    private fun model(name: String): ByteBuffer = app.assets.openFd("models/$name").use { f ->
        FileInputStream(f.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, f.startOffset, f.declaredLength) }

    /** Decodes at the size needed, so a 200-megapixel photo never enters memory whole. Rotation is applied by the decoder. */
    private fun read(uri: Uri): Bitmap {
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { d, info, _ ->
            val w = info.size.width; val h = info.size.height; val k = min(1.0, min(sqrt(AREA / (w.toDouble() * h)), LONG / max(w, h).toDouble()))
            if (k < 1) d.setTargetSize(max(1, (w * k).roundToInt()), max(1, (h * k).roundToInt()))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
        val long = max(b.width, b.height); val up = if (long < SMALL) SMALL / long.toFloat() else 1f
        if (up == 1f && !b.hasAlpha() && b.config == Bitmap.Config.ARGB_8888) return b
        val o = Bitmap.createBitmap(max(64, (b.width * up).roundToInt()), max(64, (b.height * up).roundToInt()), Bitmap.Config.ARGB_8888); val c = Canvas(o); c.drawColor(Color.WHITE)
        c.drawBitmap(b, null, android.graphics.Rect(0, 0, o.width, o.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)); return o
    }

    private companion object {
        val SMOOTH = Inpainter { p, keep -> val k = Plane(p.w, p.h, FloatArray(keep.size) { keep[it].toFloat() }); val c = Ops.pullPush(listOf(16, 8, 0).map { Ops.channel(p, it) }, k)
            Picture(p.w, p.h, IntArray(p.px.size) { Ops.pack(255f, c[0].v[it] * 255, c[1].v[it] * 255, c[2].v[it] * 255) }) }
        const val AREA = 3_200_000.0; const val LONG = 3600.0; const val SMALL = 800f }
}
