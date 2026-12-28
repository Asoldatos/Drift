package app.drift

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.GLES30
import android.os.Environment
import android.provider.MediaStore
import app.drift.core.*
import app.drift.gl.AndroidGl
import app.drift.gl.Egl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.roundToInt

/** Writes a scene to the gallery: a loop as MP4, or a left and right picture side by side. */
class Exporter(private val app: App) {
    private fun even(f: Float) = (f / 16).roundToInt().coerceAtLeast(8) * 16

    suspend fun video(id: String, screenAspect: Float?, progress: (Float) -> Unit): Uri = withContext(Dispatchers.Default) {
        val scene = SceneFile.load(app.store.sceneFile(id)); val adjust = app.store.info(id)!!.adjust.copy(threeD = true); val asp = screenAspect ?: (scene.photoW / scene.photoH.toFloat())
        val long = 1920f; var w = even(if (asp < 1) long * asp else long); var h = even(if (asp < 1) long else long / asp); val fps = 30; val seconds = 8; val frames = fps * seconds
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        fun format() = MediaFormat.createVideoFormat(mime, w, h).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_FRAME_RATE, fps); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1); setInteger(MediaFormat.KEY_BIT_RATE, w * h * 7) }
        val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format()) ?: run { w = even(w / 1.5f); h = even(h / 1.5f); null }
        val codec = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createEncoderByType(mime)
        save("video/mp4", "mp4", MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_MOVIES) { uri ->
            app.contentResolver.openFileDescriptor(uri, "rw")!!.use { fd ->
                val mux = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); var egl: Egl? = null; var started = false
                try {
                    codec.configure(format(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); val input = codec.createInputSurface(); codec.start()
                    egl = Egl(recordable = true); egl.attach(input); val r = Renderer(AndroidGl()); r.init(); r.load(scene); scene.layers.forEach { it.release() }
                    var track = -1; val info = MediaCodec.BufferInfo()
                    fun drain(end: Boolean) {
                        while (true) {
                            val i = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) { if (end) continue else return }
                            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(codec.outputFormat); mux.start(); started = true } else if (i >= 0) {
                                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) mux.writeSampleData(track, codec.getOutputBuffer(i)!!, info)
                                codec.releaseOutputBuffer(i, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                            }
                        }
                    }
                    for (f in 0 until frames) {
                        if (!isActive) break
                        val p = AutoDrift.at(f / fps.toFloat(), seconds.toFloat()); r.draw(adjust, p[0], p[1], w, h); egl.time(f * 1_000_000_000L / fps); egl.swap(); drain(false); progress((f + 1f) / frames)
                    }
                    coroutineContext.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
                    codec.signalEndOfInputStream(); drain(true); r.release()
                } finally { egl?.release(); runCatching { codec.stop() }; codec.release(); if (started) runCatching { mux.stop() }; mux.release() }
            }
        }
    }

    /** For parallel viewing: the left eye's picture is on the left. */
    suspend fun sideBySide(id: String): Uri = withContext(Dispatchers.Default) {
        val scene = SceneFile.load(app.store.sceneFile(id)); val adjust = app.store.info(id)!!.adjust.copy(threeD = true, zoom = 1f, panX = 0f, panY = 0f); val k = min(1f, 1600f / maxOf(scene.photoW, scene.photoH)); val w = (scene.photoW * k).toInt(); val h = (scene.photoH * k).toInt()
        val egl = Egl(); val out = Bitmap.createBitmap(w * 2, h, Bitmap.Config.ARGB_8888)
        try {
            egl.pbuffer(w, h); val r = Renderer(AndroidGl()); r.init(); r.load(scene); val c = android.graphics.Canvas(out); val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder()); val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            for ((i, e) in listOf(-.6f, .6f).withIndex()) {
                r.draw(adjust, e, 0f, w, h); buf.rewind(); GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1); GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf); buf.rewind(); b.copyPixelsFromBuffer(buf)
                c.save(); c.translate((i * w).toFloat(), h.toFloat()); c.scale(1f, -1f); c.drawBitmap(b, 0f, 0f, null); c.restore() // OpenGL rows run bottom to top
            }
            r.release()
        } finally { egl.release() }
        save("image/jpeg", "jpg", MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_PICTURES) { u -> app.contentResolver.openOutputStream(u)!!.use { out.compress(Bitmap.CompressFormat.JPEG, 94, it) } }
    }

    private inline fun save(mime: String, ext: String, where: Uri, dir: String, write: (Uri) -> Unit): Uri {
        val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "Drift ${System.currentTimeMillis()}.$ext"); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/Drift"); put(MediaStore.MediaColumns.IS_PENDING, 1) }
        val uri = checkNotNull(app.contentResolver.insert(where, v))
        try { write(uri); app.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); return uri } catch (e: Throwable) { app.contentResolver.delete(uri, null, null); throw e }
    }
}
