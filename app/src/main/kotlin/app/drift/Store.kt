package app.drift

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.drift.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.Properties
import kotlin.math.max

data class SceneInfo(val id: String, val name: String, val created: Long, val adjust: Adjust, val flat: Boolean, val aspect: Float, val depths: List<Float>, val focus: Float, val shift: Float)

/** Scenes on disk: one folder each, with the scene, a flat still, small previews and a text file of settings. */
class Store(private val app: App) {
    private val root = File(app.filesDir, "scenes").apply { mkdirs() }
    private val state = MutableStateFlow(scan()); val scenes: StateFlow<List<SceneInfo>> = state

    private fun dir(id: String) = File(root, id)
    fun sceneFile(id: String) = File(dir(id), "scene")
    fun preview(id: String, layer: Int) = File(dir(id), "p$layer.webp")
    fun still(id: String): Bitmap? = BitmapFactory.decodeFile(File(dir(id), "still.jpg").path)
    fun small(id: String): Bitmap? = BitmapFactory.decodeFile(File(dir(id), "still.jpg").path, BitmapFactory.Options().apply { inSampleSize = 8 })
    fun exists(id: String?) = id != null && sceneFile(id).exists()
    fun info(id: String?): SceneInfo? = if (id == null) null else state.value.find { it.id == id } ?: read(dir(id))

    private fun scan(): List<SceneInfo> {
        root.listFiles()?.forEach { if (it.name.startsWith("tmp") && System.currentTimeMillis() - it.lastModified() > 3_600_000) it.deleteRecursively() }
        return root.listFiles().orEmpty().filter { !File(it, "removed").exists() }.mapNotNull(::read).sortedByDescending { it.created }
    }

    private fun read(d: File): SceneInfo? = runCatching {
        if (d.name.startsWith("tmp") || !File(d, "scene").exists()) return null
        val p = Properties(); File(d, "meta").reader().use { p.load(it) }
        SceneInfo(d.name, p.getProperty("name", ""), p.getProperty("created", "0").toLong(), Adjust.from(p), p.getProperty("flat") == "true",
            p.getProperty("aspect", "1").toFloat(), p.getProperty("depths", "0").split(",").map { it.toFloat() }, p.getProperty("focusDepth", "0.5").toFloat(), p.getProperty("shift", "0.05").toFloat())
    }.getOrNull()

    private fun write(d: File, s: SceneInfo) {
        val p = s.adjust.toProperties()
        p["name"] = s.name; p["created"] = "${s.created}"; p["flat"] = "${s.flat}"; p["aspect"] = "${s.aspect}"; p["depths"] = s.depths.joinToString(","); p["focusDepth"] = "${s.focus}"; p["shift"] = "${s.shift}"
        val t = File(d, "meta.tmp"); t.writer().use { p.store(it, null) }; t.renameTo(File(d, "meta"))
    }

    fun add(scene: Scene, photo: Bitmap, name: String): String {
        val tmp = File(root, "tmp" + System.nanoTime()).apply { mkdirs() }
        try {
            SceneFile.save(scene, File(tmp, "scene"))
            File(tmp, "still.jpg").outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            val k = minOf(1f, 900f / max(scene.w, scene.h)); val pw = max(1, (scene.w * k).toInt()); val ph = max(1, (scene.h * k).toInt())
            scene.layers.forEachIndexed { i, l -> small(scene, l, pw, ph).let { b -> File(tmp, "p$i.webp").outputStream().use { o -> @Suppress("DEPRECATION") b.compress(Bitmap.CompressFormat.WEBP, 88, o) }; b.recycle() } }
            val info = SceneInfo(System.currentTimeMillis().toString(36), name, System.currentTimeMillis(), Framing.suggest(scene, app.screenAspect), scene.flat, scene.photoW / scene.photoH.toFloat(),
                scene.layers.map { l -> l.depth.v.sorted()[l.depth.v.size / 2] }, scene.focus, scene.maxShift)
            write(tmp, info); check(tmp.renameTo(dir(info.id))) { "rename" }
            state.update { listOf(info) + it }; return info.id
        } finally { tmp.deleteRecursively() }
    }

    /** A small copy of one sheet, for the library, where many scenes move at once. */
    private fun small(s: Scene, l: Layer, pw: Int, ph: Int): Bitmap {
        val full = Bitmap.createBitmap(l.w, l.h, Bitmap.Config.ARGB_8888); l.rgba.rewind(); full.copyPixelsFromBuffer(l.rgba); l.rgba.rewind()
        val o = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(o); val kx = pw / s.w.toFloat(); val ky = ph / s.h.toFloat()
        // Halve step by step so thin hair does not flicker.
        var b = full; while (b.width > l.w * kx * 2 && b.height > l.h * ky * 2 && b.width > 2 && b.height > 2) { val n = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true); b.recycle(); b = n }
        c.drawBitmap(b, null, android.graphics.RectF(l.x * kx, l.y * ky, (l.x + l.w) * kx, (l.y + l.h) * ky), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)); b.recycle(); return o
    }

    fun update(id: String, change: (SceneInfo) -> SceneInfo) {
        val n = change(info(id) ?: return); write(dir(id), n); state.update { l -> l.map { if (it.id == id) n else it } }; app.screens.sceneChanged(id)
    }

    fun duplicate(id: String) {
        val s = info(id) ?: return; val now = System.currentTimeMillis(); val n = s.copy(id = now.toString(36), created = now); val tmp = File(root, "tmp$now")
        if (dir(id).copyRecursively(tmp)) { write(tmp, n); if (tmp.renameTo(dir(n.id))) state.update { listOf(n) + it } } else tmp.deleteRecursively()
    }

    /** A scene that is still on a screen only leaves the library. Its files go once no screen shows it. */
    fun remove(id: String) {
        state.update { l -> l.filter { it.id != id } }; app.screens.dropFromShuffle(id)
        if (app.screens.uses(id)) File(dir(id), "removed").createNewFile() else dir(id).deleteRecursively()
    }
    fun clean() { root.listFiles()?.forEach { if (File(it, "removed").exists() && !app.screens.uses(it.name)) it.deleteRecursively() } }
}
