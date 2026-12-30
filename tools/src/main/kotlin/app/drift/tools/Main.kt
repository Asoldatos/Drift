package app.drift.tools

import app.drift.core.*
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX = 2048

fun read(f: File): Picture {
    val i = ImageIO.read(f); val b = BufferedImage(i.width, i.height, BufferedImage.TYPE_INT_RGB); b.createGraphics().drawImage(i, 0, 0, null)
    val p = Picture(i.width, i.height, b.getRGB(0, 0, i.width, i.height, null, 0, i.width)); val k = MAX / max(p.w, p.h).toFloat()
    return if (k >= 1) p else Ops.resize(p, (p.w * k).roundToInt(), (p.h * k).roundToInt())
}
fun image(p: Picture) = BufferedImage(p.w, p.h, BufferedImage.TYPE_INT_RGB).also { it.setRGB(0, 0, p.w, p.h, p.px, 0, p.w) }
fun write(b: BufferedImage, f: File) {
    if (f.extension == "png") { ImageIO.write(b, "png", f); return }
    val w = ImageIO.getImageWritersByFormatName("jpg").next(); val q = w.defaultWriteParam; q.compressionMode = ImageWriteParam.MODE_EXPLICIT; q.compressionQuality = .93f
    f.delete(); ImageIO.createImageOutputStream(f).use { w.output = it; w.write(null, IIOImage(b, null, null), q) }; w.dispose()
}
private fun direct(f: File): ByteBuffer { val b = f.readBytes(); return ByteBuffer.allocateDirect(b.size).order(ByteOrder.nativeOrder()).apply { put(b); rewind() } }

/** Shows a premultiplied layer over magenta, to judge its outline. */
private fun over(l: Layer, bg: Int = 0xFF00FF) = Picture(l.w, l.h, IntArray(l.w * l.h) { i ->
    fun c(k: Int) = l.rgba.get(i * 4 + k).toInt() and 255
    val t = 255 - c(3)
    (255 shl 24) or (clamp255(c(0) + (bg shr 16 and 255) * t / 255) shl 16) or (clamp255(c(1) + (bg shr 8 and 255) * t / 255) shl 8) or clamp255(c(2) + (bg and 255) * t / 255)
})

/** Writes the folder the app keeps for a scene, so a slow emulator can be tested without running the models there. */
private fun phone(s: Scene, photo: Picture, file: File, dir: File) {
    dir.mkdirs(); file.copyTo(File(dir, "scene"), true); write(image(photo), File(dir, "still.jpg")); val k = min(1f, 900f / max(s.w, s.h)); val w = (s.w * k).toInt(); val h = (s.h * k).toInt()
    s.layers.forEachIndexed { i, l ->
        val full = BufferedImage(s.w, s.h, BufferedImage.TYPE_INT_ARGB_PRE); val px = (full.raster.dataBuffer as java.awt.image.DataBufferInt).data
        for (y in 0 until l.h) for (x in 0 until l.w) { val q = (y * l.w + x) * 4; fun c(o: Int) = l.rgba.get(q + o).toInt() and 255
            px[(y + l.y) * s.w + x + l.x] = c(3) shl 24 or (c(0) shl 16) or (c(1) shl 8) or c(2) }
        val o = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB); val g = o.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); g.drawImage(full, 0, 0, w, h, null)
        ImageIO.write(o, "png", File(dir, "p$i.webp")) // Android looks at the content, not at the name
    }
    val p = Framing.suggest(s, .46f).toProperties(); p["name"] = ""; p["created"] = "${System.currentTimeMillis()}"; p["flat"] = "${s.flat}"; p["aspect"] = "${s.photoW / s.photoH.toFloat()}"
    p["depths"] = s.layers.joinToString(",") { l -> "${l.depth.v.sorted()[l.depth.v.size / 2]}" }; p["focusDepth"] = "${s.focus}"; p["shift"] = "${s.maxShift}"; File(dir, "meta").writer().use { p.store(it, null) }
}

/** usage: tools loop <out dir> <scene file>...   Writes the frames of one slow, seamless movement (used for the pictures in docs/). */
private fun loop(out: File, files: List<String>) {
    val gl = DesktopGl(); val r = Renderer(gl); r.init(); val n = 96; val w = 480; val h = 1040
    for (f in files.map { File(it) }) {
        val dir = File(out, "loop/${f.nameWithoutExtension}").apply { mkdirs() }; val s = SceneFile.load(f); r.load(s); val a = Framing.suggest(s, w / h.toFloat())
        gl.target(w, h)
        for (i in 0 until n) { val t = 2 * Math.PI * i / n; r.draw(a, Math.sin(t).toFloat(), .5f * Math.sin(2 * t).toFloat(), w, h); write(image(gl.read()), File(dir, "%02d.png".format(i))) }
    }
}

/** usage: tools <models dir> <out dir> <photo>...   Renders each scene at the centre and the four extremes. */
fun main(args: Array<String>) {
    if (args[0] == "loop") return loop(File(args[1]), args.drop(2))
    if (args[0] == "web") return web(File(args[1]), args.drop(2))
    val models = File(args[0]); val out = File(args[1]).apply { mkdirs() }
    val gl = DesktopGl(); val r = Renderer(gl); r.init()
    val depth = DepthAnythingV2(direct(File(models, "dav2s_int8.onnx")), 4); val fill = MiGan(direct(File(models, "migan.onnx")), 4)
    for (path in args.drop(2)) {
        val f = File(path); val name = f.nameWithoutExtension; val photo = read(f); println("== $name ${photo.w}x${photo.h}")
        val t0 = System.nanoTime(); val made = SceneBuilder(depth, fill) { println("   $it") }.build(photo); val t1 = System.nanoTime()
        val file = File(out, "$name.scene"); SceneFile.save(made, file); val t2 = System.nanoTime(); var s = SceneFile.load(file); val t3 = System.nanoTime()
        println("   build ${(t1 - t0) / 1000000} ms, save ${(t2 - t1) / 1000000} ms, load ${(t3 - t2) / 1000000} ms, ${file.length() / 1024} KB, focus ${s.focus}")
        System.getenv("SHIFT")?.toFloat()?.let { q -> s = Scene(s.w, s.h, s.pad, s.layers, s.focus, q, s.flat, s.average, s.depthMap) } // try a stronger effect
        if (System.getenv("PHONE") != null) phone(s, photo, file, File(out, "phone/$name"))
        r.load(s)
        // Whole photo at its own size: the centre must match the original.
        gl.target(photo.w, photo.h); val a = Adjust(); r.draw(a, 0f, 0f, photo.w, photo.h); val c = gl.read()
        var worst = 0; var sum = 0L; var bad = 0
        for (i in c.px.indices) { var m = 0; for (sh in intArrayOf(16, 8, 0)) { val q = abs((c.px[i] shr sh and 255) - (photo.px[i] shr sh and 255)); sum += q; m = max(m, q) }; worst = max(worst, m); if (m > 3) bad++ }
        println("   centre vs photo: mean ${"%.3f".format(sum / 3.0 / c.px.size)} worst $worst, pixels off by more than 3: $bad")
        val views = linkedMapOf("centre" to (0f to 0f), "left" to (-1f to 0f), "right" to (1f to 0f), "top" to (0f to 1f), "bottom" to (0f to -1f))
        val pics = views.map { (n, e) -> r.draw(a, e.first, e.second, photo.w, photo.h); val p = image(gl.read()); write(p, File(out, "${name}_$n.jpg")); p }
        // The same on a phone-shaped screen, as the wallpaper would show it.
        val b = Framing.suggest(s, 720 / 1594f); println("   phone framing ${b.panX} ${b.panY}")
        gl.target(720, 1594); for ((n, e) in mapOf("pc" to (0f to 0f), "pl" to (-1f to -1f), "pr" to (1f to 1f))) { r.draw(b, e.first, e.second, 720, 1594); write(image(gl.read()), File(out, "${name}_$n.jpg")) }
        write(image(over(s.layers.last())), File(out, "${name}_front.jpg"))
        val back = s.layers[0]; write(image(over(back)), File(out, "${name}_back.jpg"))
        val dm = s.depthMap; write(image(Picture(dm.w, dm.h, IntArray(dm.w * dm.h) { val g = (dm.v[it] * 255).toInt(); (255 shl 24) or g * 0x10101 })), File(out, "${name}_depth.png"))
        // One sheet to look at.
        val h = 640; val w = photo.w * h / photo.h; val sheet = BufferedImage(w * 4, h * 2, BufferedImage.TYPE_INT_RGB); val g = sheet.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        val all = pics + listOf(image(over(s.layers.last())), image(over(back)), image(Picture(dm.w, dm.h, IntArray(dm.w * dm.h) { (dm.v[it] * 255).toInt() * 0x10101 })))
        all.forEachIndexed { i, p -> val small = image(Ops.resize(Picture(p.width, p.height, p.getRGB(0, 0, p.width, p.height, null, 0, p.width)), min(w, p.width * h / p.height), h)); g.drawImage(small, i % 4 * w, i / 4 * h, null) }
        write(sheet, File(out, "${name}_sheet.jpg"))
    }
    fill.close()
}

/** usage: tools web <out dir> <scene file>...   Unpacks scenes for the website: site/export.py turns the result into small files. */
private fun web(out: File, scenes: List<String>) {
    for (path in scenes) {
        val f = File(path); val s = SceneFile.load(f); val dir = File(out, f.nameWithoutExtension).apply { mkdirs() }
        fun grid(p: Plane) = """{"w":${p.w},"h":${p.h},"v":[${p.v.joinToString(",") { (it * 65535).toInt().toString() }}]}"""
        s.layers.forEachIndexed { i, l -> val b = ByteArray(l.w * l.h * 4); l.rgba.duplicate().apply { position(0) }.get(b); File(dir, "$i.rgba").writeBytes(b) }
        File(dir, "scene.json").writeText("""{"w":${s.w},"h":${s.h},"pad":${s.pad},"focus":${s.focus},"maxShift":${s.maxShift},"average":${s.average and 0xFFFFFF},"depth":${grid(s.depthMap)},"layers":[""" +
            s.layers.joinToString(",") { """{"x":${it.x},"y":${it.y},"w":${it.w},"h":${it.h},"depth":${grid(it.depth)}}""" } + "]}")
    }
}
