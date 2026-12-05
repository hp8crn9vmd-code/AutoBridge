package com.autobridge.app.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.toPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Press animation curves from the Teyes.dc.html mockup. */
object PressEasing {
    /** Logo and gear: cubic-bezier(.45,0,.2,1). */
    val SPIN = CubicBezierEasing(0.45f, 0f, 0.2f, 1f)
    /** "Card view": cubic-bezier(.3,0,.2,1). */
    val DROP = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)
    /** "Back": CSS ease-in-out. */
    val IN_OUT = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
}

/**
 * Press animation progress 0..1, linear: the icon applies the curve and keyframes.
 * At rest 1 (end of animation = original look); every DOWN restarts from zero.
 */
class PressAnim(private val scope: CoroutineScope, private val ms: Int) {
    private val anim = Animatable(1f)
    val progress: Float get() = anim.value
    fun play() {
        if (!LauncherModel.animations) return
        scope.launch {
            anim.snapTo(0f)
            anim.animateTo(1f, tween(ms, easing = LinearEasing))
        }
    }
}

@Composable
fun rememberPressAnim(ms: Int): PressAnim {
    val scope = rememberCoroutineScope()
    return remember(ms) { PressAnim(scope, ms) }
}

/** "Back" keyframe values: the chevron flies left and fades by 40%, at 41% appears from the right and returns. */
internal object BackKeyframes {
    /** X offset in viewBox-24 units and opacity. */
    fun at(p: Float): Pair<Float, Float> = when {
        p >= 1f -> 0f to 1f
        p <= 0.4f -> PressEasing.IN_OUT.transform(p / 0.4f).let { -14f * it to 1f - it }
        p < 0.41f -> 14f to 0f
        else -> PressEasing.IN_OUT.transform((p - 0.41f) / 0.59f).let { 14f * (1f - it) to it }
    }
}

private fun parse(d: String): Path = PathParser().parsePathString(d).toPath()

private fun DrawScope.strokePath(p: Path, color: Color, width: Float) =
    drawPath(p, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))

/** The rail's "Back" chevron animated by [progress]; mirrored in RTL (points right, rail on the right). */
@Composable
fun BackIcon(sizePx: Int, color: Color, progress: () -> Float) {
    val m = LocalMetrics.current
    val path = remember { parse(Ico.CHEV_BACK[0]) }
    Canvas(Modifier.mirrorRtl().size(m.dp(sizePx))) {
        val sc = size.minDimension / 24f
        val (dx, alpha) = BackKeyframes.at(progress())
        scale(sc, sc, pivot = Offset.Zero) {
            translate(left = dx) { strokePath(path, color.copy(alpha = color.alpha * alpha), 2f) }
        }
    }
}

/** AutoBridge logo: the arrows make 2 turns around the center, the small screen in the center is still. */
@Composable
fun LogoIcon(sizePx: Int, color: Color, progress: () -> Float) {
    val m = LocalMetrics.current
    val paths = remember { VIco.LOGO.map { parse(it.d) } }
    Canvas(Modifier.size(m.dp(sizePx))) {
        val sc = size.minDimension / VIco.LOGO_VIEWPORT
        val deg = 720f * PressEasing.SPIN.transform(progress().coerceIn(0f, 1f))
        scale(sc, sc, pivot = Offset.Zero) {
            for ((i, vp) in VIco.LOGO.withIndex()) {
                // the last path is the small screen, the first four are the arrows
                if (i < VIco.LOGO.size - 1) rotate(deg, pivot = Offset(24f, 24f)) { drawVPath(vp, paths[i], color) }
                else drawVPath(vp, paths[i], color)
            }
        }
    }
}

private fun DrawScope.drawVPath(vp: VPath, p: Path, color: Color) {
    if (vp.fill) drawPath(p, color, style = Fill)
    vp.strokeW?.let { strokePath(p, color, it) }
}

/** Gear: one turn per animation. */
@Composable
fun GearIcon(sizePx: Int, color: Color, progress: () -> Float) {
    SvgIcon(Ico.GEAR, sizePx, color, stroke = 2f,
        modifier = Modifier.graphicsLayer { rotationZ = 360f * PressEasing.SPIN.transform(progress().coerceIn(0f, 1f)) })
}

/**
 * "Card view": a new tile drops from the top (-7 units, fades in), the previous top one moves down into the bottom's place (-5 -> 0),
 * the previous bottom one slides down (+6) and fades.
 */
@Composable
fun LayersIcon(sizePx: Int, color: Color, progress: () -> Float) {
    val m = LocalMetrics.current
    val top = remember { parse(Ico.LAYERS[0]) }
    val low = remember { parse(Ico.LAYERS[1]) }
    Canvas(Modifier.size(m.dp(sizePx))) {
        val sc = size.minDimension / 24f
        val p = progress().coerceIn(0f, 1f)
        val e = PressEasing.DROP.transform(p)
        scale(sc, sc, pivot = Offset.Zero) {
            translate(top = -7f * (1f - e)) { strokePath(top, color.copy(alpha = color.alpha * e), 2f) }
            translate(top = -5f * (1f - e)) { strokePath(low, color, 2f) }
            if (p < 1f) translate(top = 6f * e) { strokePath(low, color.copy(alpha = color.alpha * (1f - e)), 2f) }
        }
    }
}
