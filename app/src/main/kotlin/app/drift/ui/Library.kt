package app.drift.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.drift.*
import app.drift.R
import app.drift.core.Stage
import app.drift.gl.SceneThread

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Library(onPick: () -> Unit, onOpen: (String) -> Unit, onMenu: (SceneInfo) -> Unit, onAbout: () -> Unit) {
    val scenes by LocalContext.current.drift.store.scenes.collectAsStateWithLifecycle(); val tilt = rememberTilt()
    Box(Modifier.fillMaxSize().background(Ink.black)) {
        if (scenes.isEmpty()) {
            Landscape(tilt, Modifier.fillMaxSize())
            Column(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(28.dp, 72.dp, 28.dp, 0.dp).widthIn(max = 460.dp)) {
                Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.displaySmall); Spacer(Modifier.height(14.dp)); Text(stringResource(R.string.empty_text), color = Ink.soft)
            }
        } else LazyVerticalGrid(GridCells.Adaptive(164.dp), Modifier.fillMaxSize(), contentPadding = WindowInsets.safeDrawing.add(WindowInsets(12.dp, 8.dp, 12.dp, 104.dp)).asPaddingValues(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(R.string.app_name), Modifier.padding(10.dp, 8.dp, 10.dp, 10.dp), style = MaterialTheme.typography.displaySmall) }
            itemsIndexed(scenes, key = { _, s -> s.id }, span = { i, _ -> if (i == 0) GridItemSpan(maxLineSpan) else GridItemSpan(1) }) { i, s ->
                val name = s.name.ifEmpty { stringResource(R.string.untitled) }; val label = stringResource(R.string.scene_label, name)
                Box(Modifier.animateItem().aspectRatio(if (i == 0) .92f else .7f).clip(RoundedCornerShape(24.dp)).background(Color(0xFF161618)).combinedClickable(onLongClick = { onMenu(s) }) { onOpen(s.id) }.semantics { contentDescription = label }) {
                    ScenePreview(s, tilt, Modifier.fillMaxSize())
                    if (s.name.isNotEmpty()) Text(s.name, Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)))).padding(16.dp, 28.dp, 16.dp, 14.dp), maxLines = 1, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        if (scenes.isNotEmpty()) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsTopHeight(WindowInsets.safeDrawing).background(Brush.verticalGradient(listOf(Ink.black.copy(alpha = .85f), Ink.black.copy(alpha = .55f)))))
        Row(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(16.dp).widthIn(max = 520.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Pill(stringResource(R.string.choose_photo), Modifier.weight(1f), onClick = onPick)
            Round(Glyph.INFO, stringResource(R.string.settings), Modifier.size(56.dp), back = Color(0xE6242428), onClick = onAbout)
        }
    }
}

/** While the scene is made: the photo, dim, with light rising through it as work proceeds. */
@Composable
fun Create(m: Making, onCancel: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Ink.black)) {
        if (m is Making.Working) {
            // Finding the depth is one long step without news from the model, so the light creeps ahead by itself meanwhile.
            val deep = m.stage == Stage.DEPTH && m.photo != null; val calm = LocalContext.current.drift.animationsOff
            val p by animateFloatAsState(if (deep) .33f else m.progress, tween(if (deep) 7000 else if (calm) 0 else 1200, easing = if (deep) LinearOutSlowInEasing else FastOutSlowInEasing), label = "p")
            m.photo?.let { b -> val img = remember(b) { b.asImageBitmap() }
                Image(img, null, Modifier.fillMaxSize().drawWithContent { drawContent(); val y = 1 - p; val dark = Color(0xA60B0B0D)
                    drawRect(Brush.verticalGradient(0f to dark, (y - .28f).coerceIn(0f, 1f) to dark, y.coerceIn(.001f, 1f) to dark.copy(alpha = 0f), 1f to Color.Transparent))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)), size.height * .7f, size.height)) }, contentScale = ContentScale.Crop) }
            Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(28.dp).widthIn(max = 520.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedContent(m.stage, label = "stage") { Text(stringResource(when (it) { Stage.DEPTH -> R.string.stage_depth; Stage.EDGES -> R.string.stage_edges; Stage.FILL -> R.string.stage_fill; Stage.LAYERS -> R.string.stage_layers }), style = MaterialTheme.typography.headlineSmall) }
                Spacer(Modifier.height(18.dp)); LinearProgressIndicator({ p }, Modifier.fillMaxWidth().height(3.dp), color = Ink.paper, trackColor = Ink.line, drawStopIndicator = {}); Spacer(Modifier.height(18.dp))
                Pill(stringResource(R.string.cancel), filled = false, onClick = onCancel)
            }
        } else if (m is Making.Failed) Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(when (m.reason) { Making.Reason.UNREADABLE -> R.string.fail_read; Making.Reason.MEMORY -> R.string.fail_memory; Making.Reason.OTHER -> R.string.fail_other }), textAlign = androidx.compose.ui.text.style.TextAlign.Center); Spacer(Modifier.height(24.dp)); Pill(stringResource(R.string.back), onClick = onCancel)
        }
    }
}

private class Licence(val name: String, val kind: String, val by: String, val file: String)
private val LICENCES = listOf(
    Licence("Depth Anything V2 Small", "Apache-2.0", "Lihe Yang and others. ONNX export by Fabio Milentiansen Sim, reduced to 8 bits.", "apache"), Licence("MI-GAN", "MIT", "Picsart AI Research", "migan"),
    Licence("ONNX Runtime", "MIT", "Microsoft", "ort"), Licence("Commissioner", "SIL Open Font License 1.1", "Kostas Bartsokas", "ofl"),
    Licence("Kotlin, kotlinx.coroutines", "Apache-2.0", "JetBrains", "apache"), Licence("Jetpack Compose, AndroidX, Material 3", "Apache-2.0", "The Android Open Source Project", "apache"))

@Composable
fun About(onBack: () -> Unit, onWallpaper: (String) -> Unit) {
    val c = LocalContext.current; val app = c.drift; val scenes by app.store.scenes.collectAsStateWithLifecycle(); val still = remember { mutableStateOf(Offset.Zero) }
    var ids by remember { mutableStateOf(app.screens.shuffleIds) }; var mode by remember { mutableStateOf(app.screens.shuffleMode) }; val tap = rememberTap()
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(Ink.black).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(20.dp, 12.dp)) {
        Round(Glyph.BACK, stringResource(R.string.back), onClick = onBack); Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.shuffle), style = MaterialTheme.typography.headlineSmall); Text(stringResource(R.string.shuffle_text), Modifier.padding(top = 6.dp, bottom = 16.dp), color = Ink.soft)
        if (scenes.size < 2) Text(stringResource(R.string.shuffle_need), color = Ink.soft, style = MaterialTheme.typography.bodyMedium) else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((m, t) in listOf(Shuffle.UNLOCK to R.string.shuffle_unlock, Shuffle.HOURLY to R.string.shuffle_hourly, Shuffle.DAILY to R.string.shuffle_daily)) FilterChip(mode == m, { tap(); mode = m; app.screens.shuffleMode = m }, { Text(stringResource(t), Modifier.padding(vertical = 12.dp)) }, shape = RoundedCornerShape(22.dp)) }
            Text(stringResource(R.string.shuffle_pick), Modifier.padding(top = 14.dp, bottom = 10.dp), color = Ink.soft, style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (s in scenes) { val on = s.id in ids; val label = stringResource(R.string.scene_label, s.name.ifEmpty { stringResource(R.string.untitled) })
                Box(Modifier.size(78.dp, 104.dp).clip(RoundedCornerShape(16.dp)).clickable { tap(); ids = if (on) ids - s.id else ids + s.id; app.screens.shuffleIds = ids }.semantics { contentDescription = label; stateDescription(on) }) {
                    ScenePreview(s, still, Modifier.fillMaxSize()); Box(Modifier.fillMaxSize().background(if (on) Color.Transparent else Color(0x990B0B0D)).then(if (on) Modifier.border(2.dp, Ink.paper, RoundedCornerShape(16.dp)) else Modifier)) } } }
            Pill(stringResource(R.string.shuffle_set), Modifier.padding(top = 18.dp).fillMaxWidth(), enabled = ids.count { i -> scenes.any { it.id == i } } >= 2) { onWallpaper(Screens.SHUFFLE) }
        }
        Spacer(Modifier.height(40.dp)); Text(stringResource(R.string.about), style = MaterialTheme.typography.headlineSmall)
        for (t in listOfNotNull(R.string.about_text, R.string.battery_note, R.string.animations_note, if (SceneThread.hasGyro(c)) null else R.string.no_gyro_note, if (app.screens.separate) null else R.string.old_android_note, R.string.brand_note)) Text(stringResource(t), Modifier.padding(top = 10.dp), color = Ink.soft, style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.licences), Modifier.padding(top = 28.dp), style = MaterialTheme.typography.titleMedium)
        var shown by remember { mutableStateOf<Licence?>(null) }
        for (l in LICENCES) Column(Modifier.fillMaxWidth().clickable { shown = if (shown == l) null else l }.padding(vertical = 8.dp)) {
            Text("${l.name} · ${l.kind}", style = MaterialTheme.typography.bodyMedium); Text(l.by, color = Ink.soft, style = MaterialTheme.typography.bodySmall)
            if (shown == l) Text(remember(l) { c.assets.open("licences/${l.file}.txt").bufferedReader().use { it.readText() } }, Modifier.padding(top = 8.dp), color = Ink.soft, style = MaterialTheme.typography.bodySmall)
        }
        Text("Drift ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 28.dp, bottom = 20.dp), color = Ink.soft, style = MaterialTheme.typography.bodySmall)
    }
}
private fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.stateDescription(on: Boolean) { set(androidx.compose.ui.semantics.SemanticsProperties.Selected, on) }
