package app.drift

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.drift.ui.*
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state); enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)); if (state == null) shared(intent)
        setContent { DriftTheme { Main() } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); shared(intent) }
    private fun shared(i: Intent) { if (i.action == Intent.ACTION_SEND) IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)?.let { drift.creator.start(it) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Main() {
    val c = LocalContext.current; val app = c.drift; val view = LocalView.current; val io = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf<String?>(null) }; var fresh by rememberSaveable { mutableStateOf(false) }; var about by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf<SceneInfo?>(null) }; var target by remember { mutableStateOf<String?>(null) }; var rename by remember { mutableStateOf<SceneInfo?>(null) }; var delete by remember { mutableStateOf<SceneInfo?>(null) }
    var export by remember { mutableStateOf<Float?>(null) }; var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val making by app.creator.making.collectAsStateWithLifecycle(); val scenes by app.store.scenes.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) app.creator.start(u) }
    var chosen by rememberSaveable { mutableStateOf(0) }
    val system = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val ok = r.resultCode == Activity.RESULT_OK; if (ok) Toast.makeText(c, R.string.wallpaper_set, Toast.LENGTH_SHORT).show()
        // The new wallpaper normally picks up its scene by itself. If Android kept the running one, hand the scene over here.
        // Some phones report "cancelled" even after setting it, so an unused choice is only dropped after the same wait.
        val was = app.screens.pending; val flags = chosen
        app.scope.launch { kotlinx.coroutines.delay(6000); val sc = app.screens; if (was == null || sc.pending != was) return@launch
            sc.pending = null; if (ok) { val on = listOf(Screens.HOME, Screens.LOCK).filter { sc.active(it) }.sum(); if (on != 0) sc.assign(was, if (flags and on != 0) flags and on else on) } }
    }

    LaunchedEffect(making) { (making as? Making.Done)?.let { open = it.id; fresh = true; about = false; app.creator.reset(); view.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM.takeIf { android.os.Build.VERSION.SDK_INT >= 30 } ?: android.view.HapticFeedbackConstants.LONG_PRESS) } }

    val route = when { making is Making.Working || making is Making.Failed -> "make"; open != null && scenes.any { it.id == open } -> "view:$open"; about -> "about"; else -> "library" }
    AnimatedContent(route, Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(420)) togetherWith fadeOut(tween(300)) }, label = "screen") { r ->
        when {
            r == "make" -> { androidx.activity.compose.BackHandler { app.creator.reset() }; Create(making, app.creator::reset) }
            r.startsWith("view:") -> { val s = remember(r) { app.store.info(r.drop(5)) }; if (s != null) Viewer(s, fresh, { open = null; fresh = false }, { target = it }, { menu = it }) }
            r == "about" -> About({ about = false }, { target = it })
            else -> Library({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, { open = it; fresh = false }, { menu = it }, { about = true })
        }
    }

    @Composable fun line(text: Int, sub: String? = null, f: () -> Unit) { val tap = rememberTap(); Column(Modifier.fillMaxWidth().clickable { tap(); f() }.heightIn(min = 60.dp).padding(28.dp, 14.dp), Arrangement.Center) { Text(stringResource(text)); if (sub != null) Text(sub, color = Ink.soft, style = MaterialTheme.typography.bodySmall) } }
    fun run(work: suspend () -> Uri) { export = 0f; job = io.launch { try { work(); Toast.makeText(c, R.string.export_done, Toast.LENGTH_LONG).show() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { android.util.Log.e("Drift", "export", e); Toast.makeText(c, R.string.export_failed, Toast.LENGTH_LONG).show() } finally { export = null } } }

    menu?.let { s -> ModalBottomSheet({ menu = null }, containerColor = Ink.panel.copy(alpha = 1f)) {
        line(R.string.rename) { rename = s; menu = null }; line(R.string.duplicate) { menu = null; open = null; app.scope.launch { app.store.duplicate(s.id) } }
        line(R.string.export_video) { menu = null; val a = view.width / view.height.toFloat(); run { Exporter(app).video(s.id, a) { export = it } } }; line(R.string.export_pair) { menu = null; run { Exporter(app).sideBySide(s.id) } }
        line(R.string.delete) { delete = s; menu = null }; Spacer(Modifier.height(20.dp)) } }

    target?.let { id -> ModalBottomSheet({ target = null }, sheetState = rememberModalBottomSheetState(true), containerColor = Ink.panel.copy(alpha = 1f)) {
        val sc = app.screens
        fun go(flags: Int) { target = null; if (sc.swap(id, flags)) { Toast.makeText(c, R.string.wallpaper_set, Toast.LENGTH_SHORT).show(); return }; sc.pending = id; chosen = flags
            try { system.launch(sc.systemPreview()) } catch (e: Exception) { try { system.launch(Intent(android.app.WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) } catch (e: Exception) { Toast.makeText(c, R.string.wallpaper_unavailable, Toast.LENGTH_LONG).show() } } }
        @Composable fun hint(flags: Int, name: Int): String { val direct = listOf(Screens.HOME, Screens.LOCK).filter { flags and it != 0 }.all { sc.active(it) } && !(sc.shared && flags != Screens.HOME or Screens.LOCK)
            return if (direct) stringResource(R.string.changes_now) else if (sc.separate) stringResource(R.string.pick_there, stringResource(name)) else stringResource(R.string.system_asks) }
        Text(stringResource(R.string.where), Modifier.padding(28.dp, 4.dp, 28.dp, 10.dp), style = MaterialTheme.typography.headlineSmall)
        line(R.string.both, hint(Screens.HOME or Screens.LOCK, R.string.both)) { go(Screens.HOME or Screens.LOCK) }
        if (sc.separate) { line(R.string.home, hint(Screens.HOME, R.string.home)) { go(Screens.HOME) }; line(R.string.lock, hint(Screens.LOCK, R.string.lock)) { go(Screens.LOCK) } }
        Text(stringResource(if (!sc.separate) R.string.old_android_note else if (sc.shared && sc.active(Screens.HOME)) R.string.shared_note else R.string.brand_note), Modifier.padding(28.dp, 10.dp, 28.dp, 32.dp), color = Ink.soft, style = MaterialTheme.typography.bodySmall) } }

    rename?.let { s -> var t by remember { mutableStateOf(s.name) }; AlertDialog({ rename = null }, { TextButton({ app.store.update(s.id) { it.copy(name = t.trim()) }; rename = null }) { Text(stringResource(R.string.done)) } }, dismissButton = { TextButton({ rename = null }) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.rename)) }, text = { OutlinedTextField(t, { t = it.take(60) }, label = { Text(stringResource(R.string.name)) }, singleLine = true) }) }
    delete?.let { s -> AlertDialog({ delete = null }, { TextButton({ open = null; delete = null; app.scope.launch { kotlinx.coroutines.delay(450); app.store.remove(s.id) } }) { Text(stringResource(R.string.delete)) } }, dismissButton = { TextButton({ delete = null }) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.delete_question)) }, text = { Text(stringResource(R.string.delete_text)) }) }
    export?.let { p -> AlertDialog({ }, { TextButton({ job?.cancel(); export = null }) { Text(stringResource(R.string.cancel)) } }, title = { Text(stringResource(R.string.exporting)) }, text = { if (p > 0) LinearProgressIndicator({ p }, Modifier.fillMaxWidth(), drawStopIndicator = {}) else LinearProgressIndicator(Modifier.fillMaxWidth()) }) }
}
