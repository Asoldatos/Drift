package app.drift

import android.app.Application
import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store by lazy { Store(this) }
    val screens by lazy { Screens(this) }
    val creator by lazy { Creator(this) }

    /** The system's "remove animations" setting. Stops everything that moves by itself; tilting still works, since that follows the hand. */
    val animationsOff get() = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    /** Width over height of the screen held upright. */
    val screenAspect get() = resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) / maxOf(it.widthPixels, it.heightPixels).toFloat() }
}

val Context.drift get() = applicationContext as App
