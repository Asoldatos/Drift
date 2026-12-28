package app.drift.core

import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Properties
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * One sheet of the scene. [rgba] is premultiplied RGBA bytes covering the rectangle x,y,w,h of the canvas.
 * [depth] is a coarse grid (0 far .. 1 near) over the same rectangle, sampled at the grid's corners.
 */
class Layer(val x: Int, val y: Int, val w: Int, val h: Int, rgba: ByteBuffer, val depth: Plane) {
    var rgba: ByteBuffer = rgba; private set
    /** Drops the pixels once they are on the graphics chip. */
    fun release() { rgba = ByteBuffer.allocateDirect(0) }

    init { require(rgba.capacity() == w * h * 4) }
    val minDepth = depth.v.min(); val maxDepth = depth.v.max()
}

/**
 * A photo turned into layers, back to front. The canvas is the photo plus [pad] invented pixels on every side.
 * [maxShift]: how far (as a fraction of the photo's short side) near and far may slide apart, set by how much was filled in.
 * [flat]: the photo had no usable depth, so only a very gentle effect is used.
 */
class Scene(
    val w: Int, val h: Int, val pad: Int, val layers: List<Layer>,
    val focus: Float, val maxShift: Float, val flat: Boolean, val average: Int, val depthMap: Plane,
) {
    val photoW get() = w - 2 * pad
    val photoH get() = h - 2 * pad
    val short get() = minOf(photoW, photoH).toFloat()
}

/** Everything the person can change without rebuilding the scene. */
data class Adjust(
    val strength: Float = 1f, val focus: Float = -1f, val sensitivity: Float = 1f,
    val zoom: Float = 1f, val panX: Float = 0f, val panY: Float = 0f,
    val threeD: Boolean = true, val autoDrift: Boolean = false, val clock: Boolean = false,
) {
    fun toProperties() = Properties().also { p ->
        p["strength"] = "$strength"; p["focus"] = "$focus"; p["sensitivity"] = "$sensitivity"; p["zoom"] = "$zoom"
        p["panX"] = "$panX"; p["panY"] = "$panY"; p["threeD"] = "$threeD"; p["autoDrift"] = "$autoDrift"; p["clock"] = "$clock"
    }
    companion object {
        fun from(p: Properties): Adjust {
            fun f(k: String, d: Float, lo: Float, hi: Float) = (p.getProperty(k)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: d).coerceIn(lo, hi)
            fun b(k: String, d: Boolean) = p.getProperty(k)?.toBooleanStrictOrNull() ?: d
            return Adjust(f("strength", 1f, 0f, 1.5f), f("focus", -1f, -1f, 1f), f("sensitivity", 1f, .2f, 3f), f("zoom", 1f, 1f, 6f),
                f("panX", 0f, -1f, 1f), f("panY", 0f, -1f, 1f), b("threeD", true), b("autoDrift", false), b("clock", false))
        }
    }
}

/** Reads and writes scenes. Lossless, checksummed, written to a temporary file first so a crash never leaves half a scene. */
object SceneFile {
    private const val MAGIC = 0x44524654; private const val VERSION = 1; private const val STRIP = 128

    fun save(s: Scene, f: File) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        FileOutputStream(tmp).use { fo ->
            val o = DataOutputStream(BufferedOutputStream(fo, 1 shl 16))
            o.writeInt(MAGIC); o.writeInt(VERSION)
            o.writeInt(s.w); o.writeInt(s.h); o.writeInt(s.pad); o.writeFloat(s.focus); o.writeFloat(s.maxShift); o.writeBoolean(s.flat); o.writeInt(s.average)
            depth(o, s.depthMap); o.writeInt(s.layers.size)
            for (l in s.layers) {
                o.writeInt(l.x); o.writeInt(l.y); o.writeInt(l.w); o.writeInt(l.h); depth(o, l.depth)
                val n = (l.h + STRIP - 1) / STRIP; val strips = arrayOfNulls<ByteArray>(n)
                parallel(n) { strips[it] = pack(l, it * STRIP, minOf(l.h, (it + 1) * STRIP)) }
                for (b in strips) { o.writeInt(b!!.size); o.writeInt(crc(b)); o.write(b) }
            }
            o.flush(); fo.fd.sync()
        }
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw IOException("Could not store scene") }
    }

    fun load(f: File): Scene = DataInputStream(BufferedInputStream(FileInputStream(f), 1 shl 16)).use { i ->
        if (i.readInt() != MAGIC || i.readInt() != VERSION) throw IOException("Not a Drift scene")
        val w = size(i); val h = size(i); val pad = i.readInt(); val focus = i.readFloat(); val shift = i.readFloat(); val flat = i.readBoolean(); val avg = i.readInt()
        if (pad < 0 || pad * 2 >= minOf(w, h)) throw IOException("Damaged scene")
        val map = depth(i); val count = i.readInt(); if (count !in 1..8) throw IOException("Damaged scene")
        val layers = List(count) {
            val x = i.readInt(); val y = i.readInt(); val lw = size(i); val lh = size(i)
            if (x < 0 || y < 0 || x + lw > w || y + lh > h) throw IOException("Damaged scene")
            val d = depth(i); val n = (lh + STRIP - 1) / STRIP
            val strips = Array(n) {
                val len = i.readInt(); val c = i.readInt(); if (len !in 0..lw * STRIP * 5 + 1024) throw IOException("Damaged scene")
                ByteArray(len).also { b -> i.readFully(b); if (crc(b) != c) throw IOException("Damaged scene") }
            }
            val out = ByteBuffer.allocateDirect(lw * lh * 4).order(ByteOrder.nativeOrder())
            parallel(n) { unpack(strips[it], out, lw, it * STRIP, minOf(lh, (it + 1) * STRIP)) }
            Layer(x, y, lw, lh, out, d)
        }
        Scene(w, h, pad, layers, focus, shift, flat, avg, map)
    }

    private fun size(i: DataInputStream): Int { val n = i.readInt(); if (n !in 1..16384) throw IOException("Damaged scene"); return n }
    private fun crc(b: ByteArray) = CRC32().run { update(b); value.toInt() }
    private fun parallel(n: Int, f: (Int) -> Unit) = java.util.stream.IntStream.range(0, n).parallel().forEach(f)

    private fun depth(o: DataOutputStream, p: Plane) { o.writeInt(p.w); o.writeInt(p.h); for (f in p.v) o.writeShort((f.coerceIn(0f, 1f) * 65535f + .5f).toInt()) }
    private fun depth(i: DataInputStream): Plane { val w = size(i); val h = size(i); return Plane(w, h, FloatArray(w * h) { i.readUnsignedShort() / 65535f }) }

    private fun pack(l: Layer, y0: Int, y1: Int): ByteArray {
        val row = l.w * 4; val cur = ByteArray(row); val up = ByteArray(row); val out = ByteArray(row); val src = l.rgba.duplicate()
        val d = Deflater(2, true); val bytes = ByteArrayOutputStream(row * (y1 - y0) / 3 + 64); val buf = ByteArray(1 shl 15)
        for (y in y0 until y1) {
            src.position(y * row); src.get(cur)
            for (i in 0 until row) {
                val a = if (i >= 4) cur[i - 4].toInt() and 255 else 0; val b = up[i].toInt() and 255
                out[i] = (cur[i] - (if (y == y0) a else (a + b) shr 1)).toByte()
            }
            System.arraycopy(cur, 0, up, 0, row)
            d.setInput(out); while (!d.needsInput()) bytes.write(buf, 0, d.deflate(buf))
        }
        d.finish(); while (!d.finished()) bytes.write(buf, 0, d.deflate(buf)); d.end()
        return bytes.toByteArray()
    }

    private fun unpack(z: ByteArray, dst: ByteBuffer, w: Int, y0: Int, y1: Int) {
        val row = w * 4; var cur = ByteArray(row); var up = ByteArray(row); val inf = Inflater(true); inf.setInput(z); val o = dst.duplicate()
        try {
            for (y in y0 until y1) {
                var n = 0
                while (n < row) { val k = inf.inflate(cur, n, row - n); if (k == 0 && (inf.finished() || inf.needsInput())) throw IOException("Damaged scene"); n += k }
                for (i in 0 until row) {
                    val a = if (i >= 4) cur[i - 4].toInt() and 255 else 0; val b = up[i].toInt() and 255
                    cur[i] = (cur[i] + (if (y == y0) a else (a + b) shr 1)).toByte()
                }
                o.position(y * row); o.put(cur); val t = up; up = cur; cur = t
            }
        } finally { inf.end() }
    }
}
