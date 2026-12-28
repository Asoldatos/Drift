package app.drift.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.drift.R
import app.drift.SceneInfo
import app.drift.core.Adjust
import app.drift.core.Framing
import app.drift.core.Scene
import app.drift.drift
import app.drift.gl.SceneThread
import app.drift.wallpaper.ClockFace
import kotlinx.coroutines.delay

/** Full-screen scene. Tilt or drag to look around, pinch to come closer. */
@Composable
fun Viewer(s: SceneInfo, fresh: Boolean, onBack: () -> Unit, onWallpaper: (String) -> Unit, onMenu: (SceneInfo) -> Unit) {
    val c = LocalContext.current; val app = c.drift; val view = LocalView.current; val tap = rememberTap()
    var editing by remember { mutableStateOf(false) }; var bars by remember { mutableStateOf(true) }
    var adjust by remember(s.id) { mutableStateOf(s.adjust) }; var peekZoom by remember { mutableFloatStateOf(1f) }
    var scene by remember { mutableStateOf<Scene?>(null) }; var size by remember { mutableStateOf(1 to 1) }
    var ring by remember { mutableStateOf(Offset.Unspecified) }; val ringLife = remember { Animatable(0f) }
    var note by remember { mutableStateOf(fresh && s.flat) }
    val gl = remember(s.id) { @Suppress("DEPRECATION") SceneThread(c, { view.display?.rotation ?: 0 }, saveBattery = false) { sc -> view.post { scene = sc } }.also { it.scene(s.id, s.adjust); if (fresh) it.reveal() } }
    DisposableEffect(gl) { onDispose { gl.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { gl.visible(true) }; LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { gl.visible(false) }

    val peek = adjust.copy(zoom = (adjust.zoom * peekZoom).coerceIn(1f, 6f))
    LaunchedEffect(peek) { gl.adjust(peek) }
    LaunchedEffect(adjust.clock, editing) { if (adjust.clock) gl.clock(ClockFace.draw(c), true) else gl.clock(null, false) }
    LaunchedEffect(adjust) { if (adjust != s.adjust) { delay(350); app.store.update(s.id) { it.copy(adjust = adjust) } } }
    val latest by rememberUpdatedState(adjust)
    DisposableEffect(s.id) { onDispose { if (app.store.info(s.id)?.adjust != latest && app.store.exists(s.id)) app.store.update(s.id) { it.copy(adjust = latest) } } }
    LaunchedEffect(note) { if (note) { delay(5500); note = false } }
    fun leave() { if (editing) editing = false else onBack() }
    BackHandler { leave() }

    Box(Modifier.fillMaxSize().background(Ink.black)) {
        AndroidView({ ctx -> SurfaceView(ctx).apply { holder.addCallback(object : SurfaceHolder.Callback2 {
            override fun surfaceCreated(h: SurfaceHolder) = Unit
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) { size = w to ht; gl.surface(h.surface, w, ht) }
            override fun surfaceRedrawNeeded(h: SurfaceHolder) = gl.redrawNow()
            override fun surfaceDestroyed(h: SurfaceHolder) = gl.surfaceGone()
        }) } }, Modifier.fillMaxSize())
        // The saved preview covers the moment until the full scene is on screen.
        if (!fresh) { val rest = remember { mutableStateOf(Offset.Zero) }; val cover by androidx.compose.animation.core.animateFloatAsState(if (scene == null) 1f else 0f, tween(260, 80), label = "cover")
            if (cover > 0f) ScenePreview(s, rest, Modifier.fillMaxSize().graphicsLayer { alpha = cover }) }

        Box(Modifier.fillMaxSize().pointerInput(editing) {
            detectTapGestures(onDoubleTap = { if (!editing) peekZoom = 1f }) { at ->
                val sc = scene
                if (!editing) { bars = !bars } else if (sc != null) {
                    val p = Framing.toPhoto(sc, Framing.view(sc, adjust, size.first, size.second), at.x / this.size.width, at.y / this.size.height)
                    adjust = adjust.copy(focus = sc.depthMap.sample(p[0] * sc.depthMap.w - .5f, p[1] * sc.depthMap.h - .5f).coerceIn(0f, 1f)); ring = at; tap()
                }
            }
        }.pointerInput(editing) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false); var moved = 0f; var active = false
                do {
                    val e = awaitPointerEvent(); val pan = e.calculatePan(); val z = e.calculateZoom(); moved += pan.getDistance() + kotlin.math.abs(z - 1) * 400
                    if (moved > viewConfiguration.touchSlop) active = true
                    if (active) {
                        if (editing) {
                            val sc = scene; if (sc != null) {
                                val zoom = (adjust.zoom * z).coerceIn(1f, 6f); val v = Framing.view(sc, adjust.copy(zoom = zoom), size.first, size.second)
                                val rx = sc.photoW / sc.short / 2 - v.hw; val ry = sc.photoH / sc.short / 2 - v.hh; val was = Framing.view(sc, adjust, size.first, size.second)
                                val cx = was.cx - pan.x / this.size.width * 2 * v.hw; val cy = was.cy + pan.y / this.size.height * 2 * v.hh
                                adjust = adjust.copy(zoom = zoom, panX = if (rx > 1e-4f) (cx / rx).coerceIn(-1f, 1f) else 0f, panY = if (ry > 1e-4f) (cy / ry).coerceIn(-1f, 1f) else 0f)
                            }
                        } else { if (z != 1f) peekZoom = (peekZoom * z).coerceIn(1f, 6f) else gl.drag(-pan.x / this.size.width * 2.4f, pan.y / this.size.width * 2.4f) }
                        e.changes.forEach { it.consume() }
                    }
                } while (e.changes.any { it.pressed })
                gl.dragEnd()
            }
        })

        LaunchedEffect(ring) { if (ring != Offset.Unspecified) { ringLife.snapTo(1f); ringLife.animateTo(0f, tween(900)) } }
        if (ringLife.value > 0) Canvas(Modifier.fillMaxSize()) { val k = ringLife.value; drawCircle(Color.White.copy(alpha = k), (26 + 10 * k).dp.toPx(), ring, style = Stroke(1.6.dp.toPx())) }

        AnimatedVisibility(bars && !editing, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                Round(Glyph.BACK, stringResource(R.string.back), Modifier.align(Alignment.TopStart), onClick = ::leave)
                Round(Glyph.MORE, stringResource(R.string.more), Modifier.align(Alignment.TopEnd)) { onMenu(app.store.info(s.id) ?: s) }
                Row(Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Pill(stringResource(R.string.set_wallpaper), Modifier.weight(1f)) { app.store.update(s.id) { it.copy(adjust = adjust) }; onWallpaper(s.id) }
                    Round(Glyph.TUNE, stringResource(R.string.adjust), Modifier.size(56.dp)) { peekZoom = 1f; editing = true }
                }
            }
        }
        AnimatedVisibility(note, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) { Text(stringResource(R.string.flat_note), Modifier.safeDrawingPadding().padding(top = 84.dp, start = 24.dp, end = 24.dp).clip(RoundedCornerShape(20.dp)).background(Ink.panel).padding(18.dp, 12.dp), style = MaterialTheme.typography.bodyMedium) }
        AnimatedVisibility(editing, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) { Panel(adjust, scene?.let { Framing.suggest(it, app.screenAspect) } ?: Adjust(), { adjust = it }) { editing = false } }
    }
}

@Composable
private fun Panel(a: Adjust, start: Adjust, set: (Adjust) -> Unit, done: () -> Unit) {
    val tap = rememberTap()
    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Ink.panel).pointerInput(Unit) { detectTapGestures { } }
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(24.dp, 18.dp)) {
        Text(stringResource(R.string.adjust_hint), color = Ink.soft, style = MaterialTheme.typography.bodySmall); Spacer(Modifier.height(10.dp))
        @Composable fun slide(label: Int, v: Float, r: ClosedFloatingPointRange<Float>, on: Boolean, f: (Float) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(label), Modifier.weight(.42f), color = if (on) Ink.paper else Ink.soft, style = MaterialTheme.typography.bodyMedium)
            Slider(v, f, Modifier.weight(.58f), enabled = on, valueRange = r, colors = SliderDefaults.colors(inactiveTrackColor = Ink.line)) }
        @Composable fun flip(label: Int, sub: Int?, v: Boolean, f: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(stringResource(label), style = MaterialTheme.typography.bodyMedium); if (sub != null) Text(stringResource(sub), color = Ink.soft, style = MaterialTheme.typography.bodySmall) }
            Switch(v, { tap(); f(it) }) }
        slide(R.string.depth, a.strength, 0f..1.5f, a.threeD) { set(a.copy(strength = it)) }
        slide(R.string.sensitivity, a.sensitivity, .3f..2.5f, a.threeD && !a.autoDrift) { set(a.copy(sensitivity = it)) }
        flip(R.string.three_d, null, a.threeD) { set(a.copy(threeD = it)) }
        flip(R.string.auto_drift, R.string.auto_drift_note, a.autoDrift) { set(a.copy(autoDrift = it)) }
        flip(R.string.depth_clock, R.string.depth_clock_note, a.clock) { set(a.copy(clock = it)) }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(12.dp)) { Pill(stringResource(R.string.reset), Modifier.weight(1f), filled = false) { set(start) }; Pill(stringResource(R.string.done), Modifier.weight(1f), onClick = done) }
    }
}
