package app.drift.wallpaper

import android.app.KeyguardManager
import android.app.WallpaperColors
import android.app.wallpaper.WallpaperDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PersistableBundle
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import app.drift.R
import app.drift.Screens
import app.drift.Shuffle
import app.drift.core.Adjust
import app.drift.drift
import app.drift.gl.SceneThread

/** Shows saved scenes. No AI runs here. */
class DriftWallpaper : WallpaperService() {
    private val engines = java.util.concurrent.CopyOnWriteArrayList<SceneEngine>()

    override fun onCreateEngine(): Engine = SceneEngine(null)

    @RequiresApi(36)
    override fun onCreateEngine(description: WallpaperDescription): Engine? = Engine36(description.content.getString("scene"))

    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= TRIM_MEMORY_BACKGROUND) engines.forEach { it.trim() } }

    /** Android 16 and later remember with each screen which scene belongs to it. */
    @RequiresApi(36)
    private inner class Engine36(scene: String?) : SceneEngine(scene) {
        override fun onApplyWallpaper(which: Int): WallpaperDescription? {
            val id = screens.pending ?: screens.get(Screens.HOME) ?: return super.onApplyWallpaper(which)
            screens.assign(id, which); screens.pending = null
            return WallpaperDescription.Builder().setId(id).setTitle(getString(R.string.app_name)).setContent(PersistableBundle().apply { putString("scene", id) }).build()
        }
    }

    open inner class SceneEngine(private val described: String?) : Engine() {
        protected val app = drift; protected val screens = app.screens
        private var gl: SceneThread? = null; private var shown: String? = null; private var adjust = Adjust(); private var receiver: BroadcastReceiver? = null
        private val keyguard = getSystemService(KeyguardManager::class.java)
        private val changed: (String?) -> Unit = { id -> mainExecutor.execute { if (gl != null && (id == null || id == shown)) refresh() } }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder); engines += this; setTouchEventsEnabled(false)
            gl = SceneThread(this@DriftWallpaper, { turn() }, saveBattery = true)
            // Android 16 has onApplyWallpaper for this, but not every system preview calls it. A scene still pending belongs to this new engine.
            if (!isPreview) screens.pending?.let { screens.pending = null; screens.assign(it, flags()) }
            screens.listen(changed); refresh()
            receiver = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = onSystem(i.action) }
            val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_TIME_CHANGED); addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) }
            ContextCompat.registerReceiver(this@DriftWallpaper, receiver, f, ContextCompat.RECEIVER_EXPORTED)
        }

        @Suppress("DEPRECATION")
        private fun turn() = (if (Build.VERSION.SDK_INT >= 29) displayContext?.getSystemService(android.view.WindowManager::class.java)?.defaultDisplay?.rotation else null) ?: 0
        private fun flags() = if (Build.VERSION.SDK_INT >= 34) wallpaperFlags.takeIf { it != 0 } ?: BOTH else BOTH

        /** Which scene this screen should show right now. */
        private fun wanted(): String? {
            if (isPreview) return screens.resolve(screens.pending ?: screens.get(Screens.HOME) ?: app.store.scenes.value.firstOrNull()?.id)
            val f = flags(); val saved = screens.get(if (f and Screens.HOME != 0) Screens.HOME else Screens.LOCK)
            return listOf(saved, described, screens.get(Screens.HOME), app.store.scenes.value.firstOrNull()?.id).map { screens.resolve(it) }.firstOrNull { app.store.exists(it) }
        }

        private fun refresh() {
            val id = wanted() ?: return; val a = app.store.info(id)?.adjust ?: Adjust(); val new = id != shown
            shown = id; adjust = a; gl?.scene(id, a); clock(true); if (new) notifyColorsChanged()
        }

        private fun onSystem(action: String?) {
            when (action) {
                // Turn to the next scene while nobody sees it.
                Intent.ACTION_SCREEN_OFF -> if (screens.shuffleMode == Shuffle.UNLOCK && this === engines.firstOrNull { !it.isPreview } && usesShuffle()) { screens.advance(); screens.sceneChanged(null) } else refreshIfTurned()
                Intent.ACTION_USER_PRESENT -> clock(false)
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> if (isVisible) { gl?.visible(false); gl?.visible(true) }
                else -> { refreshIfTurned(); clock(true) }
            }
        }
        private fun usesShuffle() = screens.get(Screens.HOME) == Screens.SHUFFLE || screens.get(Screens.LOCK) == Screens.SHUFFLE
        private fun refreshIfTurned() { if (wanted() != shown) refresh() }

        /** The clock belongs to the home screen; the system draws its own on the lock screen. */
        private fun clock(redraw: Boolean) {
            val on = adjust.clock && (isPreview || (flags() and Screens.HOME != 0 && !keyguard.isKeyguardLocked))
            gl?.clock(if (adjust.clock && redraw) ClockFace.draw(this@DriftWallpaper) else null, on)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { super.onSurfaceChanged(holder, format, width, height); gl?.surface(holder.surface, width, height) }
        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) { super.onSurfaceRedrawNeeded(holder); gl?.redrawNow() }
        override fun onSurfaceDestroyed(holder: SurfaceHolder) { gl?.surfaceGone(); super.onSurfaceDestroyed(holder) }
        override fun onVisibilityChanged(visible: Boolean) { if (visible) { refreshIfTurned(); clock(true) }; gl?.visible(visible) }
        override fun onWallpaperFlagsChanged(which: Int) { super.onWallpaperFlagsChanged(which); refresh() }
        override fun onComputeColors(): WallpaperColors? { val b = shown?.let { app.store.small(it) } ?: return null; return WallpaperColors.fromBitmap(b).also { b.recycle() } }
        fun trim() { gl?.trim() }

        override fun onDestroy() {
            engines -= this; screens.unlisten(changed); receiver?.let { runCatching { unregisterReceiver(it) } }; receiver = null; gl?.release(); gl = null; super.onDestroy()
        }
    }

    private companion object { const val BOTH = Screens.HOME or Screens.LOCK }
}
