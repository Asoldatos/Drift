package app.drift.core

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Depth Anything V2 Small, 8-bit. Output is inverse depth: near is high. */
class DepthAnythingV2(private val model: ByteBuffer, private val threads: Int, private val area: Int = 700 * 700) : DepthModel {
    override fun predict(photo: Picture): RawDepth {
        val (w, h) = inputSize(photo.w, photo.h, area); val s = Ops.resize(photo, w, h)
        val buf = ByteBuffer.allocateDirect(w * h * 12).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val mean = floatArrayOf(.485f, .456f, .406f); val std = floatArrayOf(.229f, .224f, .225f)
        for (c in 0..2) { val sh = 16 - 8 * c; for (p in s.px) buf.put(((p shr sh and 255) / 255f - mean[c]) / std[c]) }
        buf.rewind()
        val env = runtime
        options(threads).use { o -> env.createSession(model.also { it.rewind() }, o).use { session ->
            OnnxTensor.createTensor(env, buf, longArrayOf(1, 3, h.toLong(), w.toLong())).use { x ->
                session.run(mapOf(session.inputNames.first() to x)).use { r ->
                    val t = r[0] as OnnxTensor; val f = FloatArray(w * h); t.floatBuffer.get(f); return RawDepth(Plane(w, h, f), DepthKind.INVERSE)
                }
            }
        } }
    }

    companion object {
        /** Both sides must be multiples of 14. Very long panoramas are squeezed a little rather than losing height. */
        fun inputSize(w: Int, h: Int, area: Int): Pair<Int, Int> {
            val asp = (w.toFloat() / h).coerceIn(.4f, 2.5f); val hh = sqrt(area / asp)
            return max(14, (hh * asp / 14).roundToInt() * 14) to max(14, (hh / 14).roundToInt() * 14)
        }
    }
}

/** MI-GAN, 512 x 512. Mask: 255 keeps, 0 paints. */
class MiGan(private val model: ByteBuffer, private val threads: Int) : Inpainter, AutoCloseable {
    private val env = runtime
    private val session: OrtSession by lazy { options(threads).use { env.createSession(model.also { m -> m.rewind() }, it) } }
    private var opened = false

    override fun fill(image: Picture, keep: ByteArray): Picture {
        val s = Inpainter.SIZE; require(image.w == s && image.h == s); opened = true
        val x = ByteBuffer.allocateDirect(3 * s * s); for (sh in intArrayOf(16, 8, 0)) for (p in image.px) x.put((p shr sh).toByte()); x.rewind()
        val m = ByteBuffer.allocateDirect(s * s); for (k in keep) m.put(if (k > 0) -1 else 0); m.rewind()
        val n = s.toLong()
        OnnxTensor.createTensor(env, x, longArrayOf(1, 3, n, n), OnnxJavaType.UINT8).use { a ->
            OnnxTensor.createTensor(env, m, longArrayOf(1, 1, n, n), OnnxJavaType.UINT8).use { b ->
                session.run(mapOf("image" to a, "mask" to b)).use { r ->
                    val o = (r[0] as OnnxTensor).byteBuffer; val z = s * s
                    return Picture(s, s, IntArray(z) { i -> (255 shl 24) or ((o.get(i).toInt() and 255) shl 16) or ((o.get(z + i).toInt() and 255) shl 8) or (o.get(2 * z + i).toInt() and 255) })
                }
            }
        }
    }

    override fun close() { if (opened) session.close() }
}

/** The one shared runtime, with its usage reporting off. */
private val runtime: OrtEnvironment by lazy { OrtEnvironment.getEnvironment().also { it.setTelemetry(false) } }

private fun options(threads: Int) = OrtSession.SessionOptions().apply {
    setIntraOpNumThreads(max(1, min(threads, 8))); setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
}
