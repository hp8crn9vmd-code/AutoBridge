package com.autobridge.app.launcher

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.autobridge.app.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Car home screen, "glass" (ADR 0094, mockup LauncherP/LauncherL.dc.html): clock, Gemini Live, "Phone",
 * "Maps" and four user apps on frosted glass. Everything moves slowly: tiles float a little, reflected light runs along the
 * glass edge, its color changes quietly, light ribbons flow across the background. Without animations - the same look, static.
 * Animated values are read only while drawing (drawBehind / graphicsLayer): the screen is not recomposed every frame.
 */

/**
 * Slow screen time: [turn] - reflection revolution (28 s), [hue] - color change (back and forth, 2×20 s), [t] - 48 s phase.
 * Step - [GlassHomeLogic.TICK_MS], not every frame: the car screen is video, every changed frame is encoded and
 * goes over the cable (ADR 0097). Without [live] or without animations - static.
 */
internal class GlassTime(ms: State<Long>) {
    val turn: State<Float> = derivedStateOf { GlassHomeLogic.turn(ms.value) }
    val hue: State<Float> = derivedStateOf { FastOutSlowInEasing.transform(GlassHomeLogic.hueLinear(ms.value)) }
    val t: State<Float> = derivedStateOf { GlassHomeLogic.phase(ms.value) }
}

@Composable
internal fun rememberGlassTime(live: Boolean = true): GlassTime {
    val animate = live && LauncherModel.animations
    val ms = produceState(GlassHomeLogic.STILL_MS, animate) {
        if (!animate) { value = GlassHomeLogic.STILL_MS; return@produceState }
        val start = android.os.SystemClock.uptimeMillis() - GlassHomeLogic.STILL_MS
        while (true) {
            value = android.os.SystemClock.uptimeMillis() - start
            kotlinx.coroutines.delay(GlassHomeLogic.TICK_MS)
        }
    }
    return remember(ms) { GlassTime(ms) }
}

private const val TAU = (2 * PI).toFloat()

/** Sine of phase [t] with [cycles] periods per 48 s and shift [shift] (fraction of a period). */
private fun wave(t: Float, cycles: Int, shift: Float = 0f): Float = sin((t * cycles + shift) * TAU)

private val BG_TOP = Color(0xFF141F36)
private val BG_MID = Color(0xFF0C1426)
private val BG_BOTTOM = Color(0xFF070C18)
private val COOL = Color(0xFF93C5FD)
private val VIOLET = Color(0xFFC4B5FD)
private val WARM = Color(0xFFFDBA8C)
private val TEXT_HI = Color(0xFFEEF3FB)
private val TEXT_SUB = Color(0xFF9FB0C9)

/** Background: sky by time of day ([GlassHomeLogic.sky]), two breathing glows and slowly drifting light ribbons. */
private fun DrawScope.glassBackdrop(time: GlassTime, sky: GlassHomeLogic.Sky) {
    val w = size.width
    val h = size.height
    val t = time.t.value
    drawRect(Brush.verticalGradient(listOf(Color(sky.top), Color(sky.mid), Color(sky.bottom))))
    drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.07f), Color.Transparent), center = Offset(w / 2, -h * 0.2f),
        radius = max(w, h) * 0.8f))
    val breathe = 0.55f + 0.15f * (1 + wave(t, 3))
    drawCircle(Brush.radialGradient(listOf(Color(0xFF608CFF).copy(alpha = 0.28f * breathe), Color.Transparent),
        center = Offset(w * 0.05f, h * 0.62f), radius = min(w, h) * 0.55f), radius = min(w, h) * 0.55f, center = Offset(w * 0.05f, h * 0.62f))
    val breathe2 = 0.55f + 0.15f * (1 + wave(t, 3, 0.4f))
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFAA82).copy(alpha = sky.warm * breathe2), Color.Transparent),
        center = Offset(w * 0.95f, h * 0.08f), radius = min(w, h) * 0.45f), radius = min(w, h) * 0.45f, center = Offset(w * 0.95f, h * 0.08f))
    val ribbon = Brush.linearGradient(listOf(Color(0x008FB4FF), Color(0xBFCFE0FF), Color(0xB3FFC9A3), Color(0x008FB4FF)),
        start = Offset(0f, 0f), end = Offset(w, 0f))
    val unit = min(w, h) / 720f
    fun curve(x0: Float, y0: Float, c1x: Float, c1y: Float, c2x: Float, c2y: Float, x1: Float, y1: Float) = Path().apply {
        moveTo(x0, y0); cubicTo(c1x, c1y, c2x, c2y, x1, y1)
    }
    translate(-40 * unit * (1 + wave(t, 1)) / 2, 26 * unit * (1 + wave(t, 1)) / 2) {
        drawPath(curve(-40f, h * .62f, w * .25f, h * .52f, w * .55f, h * .48f, w + 60f, h * .30f), ribbon,
            style = Stroke(1.6f * unit, cap = StrokeCap.Round))
        drawPath(curve(-40f, h * .66f, w * .3f, h * .56f, w * .6f, h * .50f, w + 60f, h * .36f), ribbon, alpha = 0.6f,
            style = Stroke(0.8f * unit, cap = StrokeCap.Round))
    }
    translate(36 * unit * wave(t, 1, 0.25f), -22 * unit * wave(t, 1, 0.25f)) {
        drawPath(curve(-60f, h * .95f, w * .3f, h * .92f, w * .7f, h * .86f, w + 60f, h * .70f), ribbon,
            style = Stroke(1.4f * unit, cap = StrokeCap.Round))
    }
}

/**
 * Frosted glass: a semi-transparent fill lighter at the top, reflections (cold at the top and warm at the bottom) slowly change
 * place and color, light rotates along the edge.
 */
internal fun Modifier.glass(radiusPx: Float, time: GlassTime): Modifier = drawBehind {
    val r = CornerRadius(radiusPx)
    val w = size.width
    val h = size.height
    drawRoundRect(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.04f),
        Color.White.copy(alpha = 0.07f)), start = Offset.Zero, end = Offset(w * 0.45f, h)), cornerRadius = r)
    val hue = time.hue.value
    val reach = max(w, h)
    drawRoundRect(Brush.radialGradient(listOf(lerpColor(COOL, VIOLET, hue).copy(alpha = 0.24f), Color.Transparent),
        center = Offset(w * (0.2f + 0.6f * hue), -h * 0.1f), radius = reach * 0.7f), cornerRadius = r)
    drawRoundRect(Brush.radialGradient(listOf(WARM.copy(alpha = 0.16f), Color.Transparent),
        center = Offset(w * (0.9f - 0.7f * hue), h * 1.15f), radius = reach * 0.6f), cornerRadius = r)
    val a = time.turn.value * TAU
    val d = reach / 2
    val c = Offset(w / 2, h / 2)
    val rim = Brush.linearGradient(
        listOf(COOL.copy(alpha = 0.75f), lerpColor(VIOLET, COOL, hue).copy(alpha = 0.55f), Color.White.copy(alpha = 0.08f), WARM.copy(alpha = 0.6f)),
        start = Offset(c.x - cos(a) * d, c.y - sin(a) * d), end = Offset(c.x + cos(a) * d, c.y + sin(a) * d))
    val stroke = max(1f, 1.3f * density)
    drawRoundRect(rim, topLeft = Offset(stroke / 2, stroke / 2), size = androidx.compose.ui.geometry.Size(w - stroke, h - stroke),
        cornerRadius = CornerRadius(max(0f, radiusPx - stroke / 2)), style = Stroke(stroke))
}

private fun lerpColor(a: Color, b: Color, f: Float): Color = Color(
    a.red + (b.red - a.red) * f, a.green + (b.green - a.green) * f, a.blue + (b.blue - a.blue) * f, a.alpha + (b.alpha - a.alpha) * f)

/** Sky by time of day (ADR 0099): recomputed once a minute together with the clock. */
@Composable
internal fun rememberSky(): GlassHomeLogic.Sky {
    val time = LauncherModel.status.time
    return remember(time) {
        val c = java.util.Calendar.getInstance()
        GlassHomeLogic.sky(c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE))
    }
}

/** Background of the whole car screen: sky and static light ribbons (ADR 0101: no motion - the encoder and cable are free). */
@Composable
internal fun Modifier.skyBackground(): Modifier {
    val sky = rememberSky()
    val time = rememberGlassTime(live = false)
    return drawBehind { glassBackdrop(time, sky) }
}

/** Home screen (ADR 0101): only the clock with the date; the sky is the root background, the dock is under the area. */
@Composable
internal fun GlassHome() {
    val m = LocalMetrics.current
    val s = m.spec
    val short = min(s.w, s.h)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // quieter home (ADR 0130): the clock 13% of the short side (was 18%), the date with it
        ClockBlock(short * 13 / 100, max(13, short / 42), Alignment.CenterHorizontally)
    }
}

@Composable
private fun ClockBlock(clockPx: Int, datePx: Int, align: Alignment.Horizontal) {
    val m = LocalMetrics.current
    val status = LauncherModel.status
    Column(horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(m.dp(datePx / 2))) {
        BasicText(status.time, style = TextStyle(
            brush = Brush.verticalGradient(listOf(Color.White, Color(0xFFB9C8E0))), fontSize = m.sp(clockPx),
            fontFamily = LauncherFonts.family(LocalContext.current, false, FontWeight.ExtraLight), fontWeight = FontWeight.ExtraLight,
            letterSpacing = m.sp(clockPx / 50)))
        if (status.date.isNotEmpty()) BasicText(status.date, style = TextStyle(color = Color(0xFFAEBBD1), fontSize = m.sp(datePx),
            letterSpacing = m.sp(datePx / 4), fontFamily = LauncherFonts.family(LocalContext.current, false, FontWeight.Light)))
    }
}

