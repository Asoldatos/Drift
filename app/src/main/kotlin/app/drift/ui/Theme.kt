package app.drift.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.drift.R

object Ink { val black = Color(0xFF0B0B0D); val panel = Color(0xF2151517); val line = Color(0x24FFFFFF); val paper = Color(0xFFF4F0EA); val soft = Color(0xB8F4F0EA) }

@OptIn(ExperimentalTextApi::class)
private fun face(w: Int) = Font(R.font.commissioner, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val Commissioner = FontFamily(face(300), face(400), face(500), face(600))

@Composable
fun DriftTheme(content: @Composable () -> Unit) {
    fun s(size: Int, w: Int, lh: Int, ls: Float = 0f) = TextStyle(fontFamily = Commissioner, fontWeight = FontWeight(w), fontSize = size.sp, lineHeight = lh.sp, letterSpacing = ls.sp)
    MaterialTheme(
        colorScheme = darkColorScheme(primary = Ink.paper, onPrimary = Ink.black, secondary = Ink.paper, background = Ink.black, surface = Ink.black, surfaceContainerHigh = Color(0xFF1A1A1D), surfaceContainerHighest = Color(0xFF2A2A2E),
            onSurface = Ink.paper, onBackground = Ink.paper, onSurfaceVariant = Ink.soft, outline = Ink.line, secondaryContainer = Color(0xFF2A2A2E), onSecondaryContainer = Ink.paper),
        typography = Typography(displaySmall = s(40, 300, 46, -.8f), headlineSmall = s(26, 400, 32, -.3f), titleMedium = s(17, 500, 24), bodyLarge = s(17, 400, 25), bodyMedium = s(15, 400, 22), bodySmall = s(13, 400, 19), labelLarge = s(16, 500, 22)),
    ) { CompositionLocalProvider(LocalContentColor provides Ink.paper) { content() } }
}

/** The one strong button on a screen. */
@Composable
fun Pill(text: String, modifier: Modifier = Modifier, filled: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val down by src.collectIsPressedAsState(); val tap = rememberTap()
    Box(modifier.scale(if (down) .97f else 1f).heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(if (filled) Ink.paper.copy(alpha = if (enabled) 1f else .35f) else Color(0x66151517))
        .clickable(src, ripple(), enabled, role = Role.Button) { tap(); onClick() }.padding(horizontal = 26.dp, vertical = 14.dp), Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (filled) Ink.black else Ink.paper, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

enum class Glyph { BACK, MORE, TUNE, CHECK, INFO }

/** Round button with a hand-drawn thin glyph. */
@Composable
fun Round(glyph: Glyph, label: String, modifier: Modifier = Modifier, back: Color = Color(0x66151517), onClick: () -> Unit) {
    val tap = rememberTap()
    Box(modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape).background(back).clickable(role = Role.Button) { tap(); onClick() }.semantics { contentDescription = label }, Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.size(22.dp)) { glyph(glyph) }
    }
}

private fun DrawScope.glyph(g: Glyph) {
    val c = Ink.paper; val st = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round); val w = size.width; val h = size.height
    fun path(vararg p: Float) = drawPath(Path().apply { moveTo(p[0] * w, p[1] * h); for (i in 2 until p.size step 2) lineTo(p[i] * w, p[i + 1] * h) }, c, style = st)
    fun dot(x: Float, y: Float, r: Float, fill: Boolean = true) = drawCircle(c, r * w, androidx.compose.ui.geometry.Offset(x * w, y * h), style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else st)
    when (g) {
        Glyph.BACK -> { path(.62f, .16f, .28f, .5f, .62f, .84f) }
        Glyph.MORE -> { dot(.16f, .5f, .075f); dot(.5f, .5f, .075f); dot(.84f, .5f, .075f) }
        Glyph.TUNE -> { path(.08f, .3f, .5f, .3f); path(.8f, .3f, .92f, .3f); dot(.65f, .3f, .13f, false); path(.08f, .72f, .2f, .72f); path(.5f, .72f, .92f, .72f); dot(.35f, .72f, .13f, false) }
        Glyph.CHECK -> path(.14f, .54f, .4f, .78f, .86f, .24f)
        Glyph.INFO -> { path(.1f, .32f, .36f, .32f, .64f, .7f, .9f, .7f); path(.1f, .7f, .36f, .7f, .64f, .32f, .9f, .32f) }
    }
}

/** Soft haptic tick. */
@Composable
fun rememberTap(): () -> Unit { val v = androidx.compose.ui.platform.LocalView.current; return remember(v) { { v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK) } } }
