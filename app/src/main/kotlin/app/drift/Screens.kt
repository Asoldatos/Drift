package app.drift

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.edit
import app.drift.wallpaper.DriftWallpaper

enum class Shuffle { UNLOCK, HOURLY, DAILY }

/**
 * Which scene belongs to which screen. The special id [SHUFFLE] stands for "take turns".
 *
 * Only the system can put a live wallpaper on a screen, after the person confirms. Once Drift is there, the app may swap scenes by itself.
 */
class Screens(private val app: App) {
    private val p = app.getSharedPreferences("screens", Context.MODE_PRIVATE)
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(String?) -> Unit>()
    fun listen(f: (String?) -> Unit) { listeners += f }
    fun unlisten(f: (String?) -> Unit) { listeners -= f }
    /** null means the choice of scenes changed; otherwise the settings of this one scene. */
    fun sceneChanged(id: String?) = listeners.forEach { it(id) }

    private fun key(flag: Int) = if (flag == LOCK) "lock" else "home"
    fun get(flag: Int): String? = p.getString(key(flag), null)
    var pending: String?
        get() = p.getString("pending", null)?.takeIf { System.currentTimeMillis() - p.getLong("pendingAt", 0) < 30 * 60_000 }
        set(v) = p.edit { putString("pending", v); putLong("pendingAt", System.currentTimeMillis()) }

    fun assign(id: String, flags: Int) {
        p.edit { if (flags and HOME != 0) putString("home", id); if (flags and LOCK != 0) putString("lock", id) }; app.store.clean(); sceneChanged(null)
    }
    fun uses(id: String) = get(HOME) == id || get(LOCK) == id || pending == id

    // --- where is Drift now? ---
    val separate get() = Build.VERSION.SDK_INT >= 34
    fun active(flag: Int): Boolean {
        val m = WallpaperManager.getInstance(app)
        return try {
            fun ours(i: android.app.WallpaperInfo?) = i?.packageName == app.packageName
            if (!separate) ours(m.wallpaperInfo)
            else if (flag == HOME) ours(m.getWallpaperInfo(HOME))
            // No separate lock wallpaper means the lock screen shows the home one.
            else if (m.getWallpaperId(LOCK) < 0) ours(m.getWallpaperInfo(HOME)) else ours(m.getWallpaperInfo(LOCK))
        } catch (e: Exception) { false }
    }
    /** True when one single wallpaper serves both screens, so they can't differ until lock is set separately. */
    val shared get() = !separate || runCatching { WallpaperManager.getInstance(app).getWallpaperId(LOCK) < 0 }.getOrDefault(true)

    /** Swaps the scene at once if Drift already runs on those screens. Returns false if the system has to be asked. */
    fun swap(id: String, flags: Int): Boolean {
        for (f in listOf(HOME, LOCK)) if (flags and f != 0 && !active(f)) return false
        if (shared && flags != HOME or LOCK) return false
        assign(id, flags); return true
    }
    fun systemPreview() = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(app, DriftWallpaper::class.java))

    // --- shuffle ---
    var shuffleMode: Shuffle
        get() = Shuffle.entries.getOrElse(p.getInt("mode", 0)) { Shuffle.UNLOCK }
        set(v) { p.edit { putInt("mode", v.ordinal) }; sceneChanged(null) }
    var shuffleIds: List<String>
        get() = p.getString("shuffle", "")!!.split(",").filter { it.isNotEmpty() }
        set(v) { p.edit { putString("shuffle", v.joinToString(",")) }; sceneChanged(null) }
    fun dropFromShuffle(id: String) { if (id in shuffleIds) shuffleIds = shuffleIds - id }
    fun advance() = p.edit { putInt("turn", p.getInt("turn", 0) + 1) }

    fun resolve(id: String?): String? {
        if (id != SHUFFLE) return id
        val l = shuffleIds.filter { app.store.exists(it) }; if (l.isEmpty()) return app.store.scenes.value.firstOrNull()?.id
        val now = System.currentTimeMillis() + java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis())
        val n = when (shuffleMode) { Shuffle.UNLOCK -> p.getInt("turn", 0).toLong(); Shuffle.HOURLY -> now / 3_600_000; Shuffle.DAILY -> now / 86_400_000 }
        return l[Math.floorMod(n, l.size.toLong()).toInt()]
    }

    companion object { const val HOME = WallpaperManager.FLAG_SYSTEM; const val LOCK = WallpaperManager.FLAG_LOCK; const val SHUFFLE = "shuffle" }
}
