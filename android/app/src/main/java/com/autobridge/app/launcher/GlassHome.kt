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
 * Главный экран машины, «стекло» (ADR 0094, макет LauncherP/LauncherL.dc.html): часы, Gemini Live, «Телефон»,
 * «Карты» и четыре приложения пользователя на матовом стекле. Всё двигается медленно: плитки чуть плавают, по кромке
 * стекла бежит отражённый свет, его цвет тихо меняется, по фону текут световые ленты. Без анимаций - тот же вид, стоя.
 * Анимированные значения читаются только при рисовании (drawBehind / graphicsLayer): экран не перекомпонуется каждый кадр.
 */

/**
 * Медленное время экрана: [turn] - оборот отражения (28 с), [hue] - смена цвета (туда-обратно, 2×20 с), [t] - фаза 48 с.
 * Шаг - [GlassHomeLogic.TICK_MS], не каждый кадр: экран машины - это видео, каждый изменившийся кадр кодируется и
 * идёт по кабелю (ADR 0097). Без [live] или без анимаций - стоит.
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

/** Синус фазы [t] с [cycles] периодами за 48 с и сдвигом [shift] (доля периода). */
private fun wave(t: Float, cycles: Int, shift: Float = 0f): Float = sin((t * cycles + shift) * TAU)

private val BG_TOP = Color(0xFF141F36)
private val BG_MID = Color(0xFF0C1426)
private val BG_BOTTOM = Color(0xFF070C18)
private val COOL = Color(0xFF93C5FD)
private val VIOLET = Color(0xFFC4B5FD)
private val WARM = Color(0xFFFDBA8C)
private val TEXT_HI = Color(0xFFEEF3FB)
private val TEXT_SUB = Color(0xFF9FB0C9)

/** Фон: ночной градиент, два дышащих свечения и световые ленты, которые медленно плывут. */
private fun DrawScope.glassBackdrop(time: GlassTime) {
    val w = size.width
    val h = size.height
    val t = time.t.value
    drawRect(Brush.verticalGradient(listOf(BG_TOP, BG_MID, BG_BOTTOM)))
    drawRect(Brush.radialGradient(listOf(Color(0xFF1D2B47), Color.Transparent), center = Offset(w / 2, -h * 0.2f),
        radius = max(w, h) * 0.8f))
    val breathe = 0.55f + 0.15f * (1 + wave(t, 3))
    drawCircle(Brush.radialGradient(listOf(Color(0xFF608CFF).copy(alpha = 0.28f * breathe), Color.Transparent),
        center = Offset(w * 0.05f, h * 0.62f), radius = min(w, h) * 0.55f), radius = min(w, h) * 0.55f, center = Offset(w * 0.05f, h * 0.62f))
    val breathe2 = 0.55f + 0.15f * (1 + wave(t, 3, 0.4f))
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFAA82).copy(alpha = 0.14f * breathe2), Color.Transparent),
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
 * Матовое стекло: полупрозрачная заливка сверху светлее, отражения (холодное сверху и тёплое снизу) медленно меняют
 * место и цвет, по кромке вращается свет.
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

/** Плитка: стекло, лёгкое плавание (период 8 с, у каждой свой сдвиг), сжатие при нажатии. */
@Composable
private fun GlassTile(
    modifier: Modifier, radiusPx: Int, time: GlassTime, shift: Float, description: String, onTap: () -> Unit,
    floatPx: Float, content: @Composable ColumnScope.() -> Unit,
) {
    val m = LocalMetrics.current
    val shape = RoundedCornerShape(m.dp(radiusPx))
    Pressable(modifier.graphicsLayer { translationY = -floatPx * (1 + wave(time.t.value, 6, shift)) / 2 },
        description = description, focusShape = shape, onTap = onTap) { pressed ->
        Column(Modifier.matchParentSize().graphicsLayer { val k = if (pressed) 0.97f else 1f; scaleX = k; scaleY = k }
            .clip(shape).glass(radiusPx.toFloat(), time)
            .drawBehind { if (pressed) drawRect(Color.White.copy(alpha = 0.06f)) },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, content = content)
    }
}

/** Главный экран «стекло» на всю область лаунчера. */
@Composable
internal fun GlassHome() {
    val m = LocalMetrics.current
    val s = m.spec
    val time = rememberGlassTime()
    val portrait = s.portrait
    // единица макета: ширина 960 в портрете, высота 720 в горизонтали
    val u = if (portrait) s.w / 960f else s.h / 720f
    fun px(v: Float) = max(1, (v * u).toInt())
    val model = LauncherModel
    val apps = GlassHomeLogic.homeApps(model.visibleApps, model.navigatorPkg, GlassHomeLogic.dialerPackage(model.context))
    val gemini = LauncherActions.geminiAvailable()
    Box(Modifier.fillMaxSize().drawBehind { glassBackdrop(time) }) {
        if (portrait) {
            Column(Modifier.fillMaxSize().padding(horizontal = m.dp(px(52f)), vertical = m.dp(px(44f))),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Brand(px(30f), px(74f))
                Spacer(Modifier.height(m.dp(px(40f))))
                ClockBlock(px(112f), px(20f), Alignment.CenterHorizontally)
                Spacer(Modifier.weight(0.6f))
                if (gemini) GeminiWidget(time, px(84f), px(26f), px(16f), px(34f), Modifier.fillMaxWidth().height(m.dp(px(136f))))
                Spacer(Modifier.height(m.dp(px(26f))))
                Row(Modifier.fillMaxWidth().height(m.dp(px(236f))), horizontalArrangement = Arrangement.spacedBy(m.dp(px(22f)))) {
                    MainTiles(time, px(54f), px(22f), px(16f), px(32f), px(5f))
                }
                Spacer(Modifier.height(m.dp(px(22f))))
                Row(Modifier.fillMaxWidth().height(m.dp(px(170f))), horizontalArrangement = Arrangement.spacedBy(m.dp(px(18f)))) {
                    AppTiles(apps, time, px(52f), px(17f), px(26f), px(5f))
                }
                Spacer(Modifier.weight(1f))
            }
        } else {
            Row(Modifier.fillMaxSize().padding(horizontal = m.dp(px(44f)), vertical = m.dp(px(40f))),
                horizontalArrangement = Arrangement.spacedBy(m.dp(px(34f)))) {
                Column(Modifier.width(m.dp(px(430f))).fillMaxHeight()) {
                    Brand(px(24f), px(54f), row = true)
                    Spacer(Modifier.height(m.dp(px(40f))))
                    ClockBlock(px(104f), px(20f), Alignment.Start)
                    Spacer(Modifier.weight(1f))
                    if (gemini) GeminiWidget(time, px(74f), px(24f), px(15f), px(30f), Modifier.fillMaxWidth().height(m.dp(px(122f))))
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(m.dp(px(22f)))) {
                    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(m.dp(px(22f)))) {
                        MainTiles(time, px(54f), px(22f), px(16f), px(32f), px(5f))
                    }
                    Row(Modifier.fillMaxWidth().height(m.dp(px(168f))), horizontalArrangement = Arrangement.spacedBy(m.dp(px(18f)))) {
                        AppTiles(apps, time, px(48f), px(17f), px(26f), px(5f))
                    }
                }
            }
        }
    }
}

/** Логотип: светящийся изгиб и «AutoBridge» с разрядкой. */
@Composable
private fun Brand(fontPx: Int, arcPx: Int, row: Boolean = false) {
    val m = LocalMetrics.current
    val arc = @Composable {
        Canvas(Modifier.width(m.dp(arcPx)).height(m.dp(arcPx * 34 / 74))) {
            val k = size.width / 74f
            val p = Path().apply { moveTo(2 * k, 30 * k); cubicTo(22 * k, 30 * k, 28 * k, 4 * k, 37 * k, 4 * k); cubicTo(46 * k, 4 * k, 52 * k, 30 * k, 72 * k, 30 * k) }
            drawPath(p, Brush.horizontalGradient(listOf(Color(0x009FC0FF), Color.White, Color(0x00FFC9A3))), style = Stroke(2 * k, cap = StrokeCap.Round))
        }
    }
    val word = @Composable {
        BasicText("AutoBridge", style = TextStyle(color = Color(0xFFE8EEF8), fontSize = m.sp(fontPx), letterSpacing = m.sp(fontPx * 3 / 10),
            fontFamily = LauncherFonts.family(LocalContext.current, false, FontWeight.Light), fontWeight = FontWeight.Light))
    }
    if (row) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.dp(fontPx / 2))) { arc(); word() }
    else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(m.dp(fontPx / 5))) { arc(); word() }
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

/** «Телефон» и «Карты»: две большие плитки. */
@Composable
private fun RowScope.MainTiles(time: GlassTime, iconPx: Int, labelPx: Int, subPx: Int, radiusPx: Int, floatPx: Int) {
    val m = LocalMetrics.current
    val phone = stringResource(R.string.l_home_phone)
    val maps = stringResource(R.string.l_home_maps)
    val navLabel = LauncherModel.navigatorPkg?.let { LauncherModel.packageLabel(it) }
    GlassTile(Modifier.weight(1f).fillMaxHeight(), radiusPx, time, 0f, phone, { LauncherActions.openPhone() }, floatPx.toFloat()) {
        SvgIcon(Ico.PHONE, iconPx, TEXT_HI, stroke = 1.5f)
        Spacer(Modifier.height(m.dp(labelPx / 2)))
        Txt(phone, labelPx, color = TEXT_HI, weight = FontWeight.Medium)
    }
    GlassTile(Modifier.weight(1f).fillMaxHeight(), radiusPx, time, 0.5f, maps, { LauncherActions.openNavigator() }, floatPx.toFloat()) {
        SvgIcon(GlassHomeLogic.PIN, iconPx, TEXT_HI, stroke = 1.5f)
        Spacer(Modifier.height(m.dp(labelPx / 2)))
        Txt(maps, labelPx, color = TEXT_HI, weight = FontWeight.Medium)
        if (navLabel != null) Txt(navLabel, subPx, color = TEXT_SUB, modifier = Modifier.padding(horizontal = m.dp(subPx)))
    }
}

/** Четыре приложения пользователя; пустые места - тусклый «+» с подсказкой. */
@Composable
private fun RowScope.AppTiles(apps: List<AppRef>, time: GlassTime, iconPx: Int, labelPx: Int, radiusPx: Int, floatPx: Int) {
    val m = LocalMetrics.current
    val hint = stringResource(R.string.l_sidebar_empty)
    for (i in 0 until GlassHomeLogic.APPS) {
        val ref = apps.getOrNull(i)
        val shift = 0.15f + i * 0.22f
        if (ref == null) {
            GlassTile(Modifier.weight(1f).fillMaxHeight().graphicsLayer { alpha = 0.55f }, radiusPx, time, shift, hint, {},
                floatPx.toFloat()) {
                SvgIcon(Ico.PLUS, iconPx * 2 / 3, TEXT_SUB, stroke = 1.5f)
            }
            continue
        }
        val label = LauncherModel.label(ref) ?: ref.pkg
        GlassTile(Modifier.weight(1f).fillMaxHeight(), radiusPx, time, shift, label, { LauncherActions.openApp(ref) }, floatPx.toFloat()) {
            val icon = rememberAppIcon(ref)
            Box(Modifier.size(m.dp(iconPx)).clip(RoundedCornerShape(m.dp(iconPx * 3 / 10)))) {
                if (icon != null) Image(icon, null, Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(m.dp(labelPx * 2 / 3)))
            Txt(label, labelPx, color = TEXT_HI, align = TextAlign.Center, minSizePx = labelPx * 3 / 4,
                modifier = Modifier.padding(horizontal = m.dp(labelPx / 2)))
        }
    }
}

/** Gemini Live: живая кладка с переливающимся шаром, кольцом и волной голоса; работает только по вызову (тап). */
@Composable
private fun GeminiWidget(time: GlassTime, orbPx: Int, titlePx: Int, subPx: Int, radiusPx: Int, modifier: Modifier) {
    val m = LocalMetrics.current
    val shape = RoundedCornerShape(m.dp(radiusPx))
    val open = LauncherModel.assistantOpen
    Pressable(modifier, description = "Gemini Live", focusShape = shape, onTap = { LauncherActions.openGemini() }) { pressed ->
        Row(Modifier.matchParentSize().clip(shape).glass(radiusPx.toFloat(), time)
            .drawBehind { if (pressed) drawRect(Color.White.copy(alpha = 0.06f)) }
            .padding(horizontal = m.dp(titlePx)), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(m.dp(titlePx))) {
            Canvas(Modifier.size(m.dp(orbPx))) { geminiOrb(time) }
            Column(Modifier.weight(1f)) {
                BasicText("Gemini Live", style = TextStyle(color = TEXT_HI, fontSize = m.sp(titlePx),
                    fontFamily = LauncherFonts.family(LocalContext.current, false, FontWeight.Normal)))
                Txt(stringResource(if (open) R.string.l_gemini_live_on else R.string.l_gemini_live_sub), subPx, color = TEXT_SUB)
            }
            Canvas(Modifier.width(m.dp(subPx * 3)).height(m.dp(subPx * 3 / 2))) { voiceWave(time, open) }
        }
    }
}

/** Шар Gemini: вращающийся спектр, блик, медленный пульс и расходящееся кольцо. */
internal fun DrawScope.geminiOrb(time: GlassTime) {
    val t = time.t.value
    val r0 = min(size.width, size.height) / 2
    val c = center
    val pulse = 1f + 0.035f * wave(t, 10)
    val r = r0 * 0.82f * pulse
    val ringP = (t * 10) % 1f
    drawCircle(Color(0xFFBECDFF).copy(alpha = 0.5f * (1 - ringP)), radius = r * (0.95f + 0.25f * ringP), center = c,
        style = Stroke(max(1f, r0 * 0.03f)))
    drawCircle(Brush.radialGradient(listOf(Color(0x7396AAFF), Color.Transparent), center = c, radius = r0), radius = r0, center = c)
    rotate(time.turn.value * 360f, c) {
        drawCircle(Brush.sweepGradient(listOf(Color(0xFF7AA7FF), Color(0xFFB49CFF), Color(0xFFFFB48A), Color(0xFF7FD6FF), Color(0xFF7AA7FF)), c),
            radius = r, center = c)
    }
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.9f), Color.White.copy(alpha = 0.15f), Color.Transparent),
        center = Offset(c.x - r * 0.3f, c.y - r * 0.4f), radius = r * 0.75f), radius = r, center = c)
}

/** Пять полосок голоса: в покое еле дышат, при открытом помощнике - живее. */
private fun DrawScope.voiceWave(time: GlassTime, active: Boolean) {
    val t = time.t.value
    val n = 5
    val bw = size.width / (n * 2f)
    for (i in 0 until n) {
        val amp = if (active) 0.5f + 0.5f * wave(t, 30, i * 0.2f) else 0.35f + 0.2f * wave(t, 8, i * 0.2f)
        val h = max(bw, size.height * amp.coerceIn(0.15f, 1f))
        val x = bw / 2 + i * 2 * bw
        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFC7D6FF), Color(0xFF8FB1FF))), topLeft = Offset(x, (size.height - h) / 2),
            size = androidx.compose.ui.geometry.Size(bw, h), cornerRadius = CornerRadius(bw / 2))
    }
}
