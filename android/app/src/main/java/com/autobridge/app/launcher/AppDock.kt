package com.autobridge.app.launcher

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import com.autobridge.app.R
import kotlin.math.roundToInt

/*
 * Док как в iPhone (ADR 0098, 0099): в открытом приложении оно на весь экран, снизу по центру только тонкая полоска.
 * Тап по ней - прозрачный стеклянный док по центру (не во всю ширину): шесть приложений и отдельный круг микрофона;
 * смахнуть вверх или долгий тап - на главный. Выбрал приложение - док прячется. На главном док стоит всегда.
 * Док неподвижен (ADR 0097): движется только при появлении и скрытии.
 */

object AppDockState {
    var shown by mutableStateOf(false)
    fun show() { shown = true }
    fun hide() { shown = false }
}

private val ON_BLUE = Color(0xFF8FB8FF)
private val TEXT_HI = Color(0xFFEEF3FB)

@Composable
internal fun AppDock() {
    val model = LauncherModel
    val area = model.area
    if (area == Area.Home) return
    val r = model.areaRect ?: return
    val m = LocalMetrics.current
    val s = m.spec
    val shown = AppDockState.shown
    // другое приложение - док прячется; показанный сам уходит через несколько секунд
    LaunchedEffect(area) { AppDockState.hide() }
    LaunchedEffect(shown) { if (shown) { kotlinx.coroutines.delay(AppDockLogic.AUTO_HIDE_MS); AppDockState.hide() } }
    val k by animateFloatAsState(if (shown) 1f else 0f, tween(if (LauncherModel.animations) 220 else 0), label = "dock")
    val g = AppDockLogic.geometry(s.w, s.h, s.t)
    val centerX = r.left + r.width / 2f

    // полоска «домой» снизу по центру
    if (k < 1f) {
        var hw by remember { mutableIntStateOf(0) }
        Box(Modifier.absoluteOffset { IntOffset((centerX - hw / 2f).roundToInt(), (r.bottom - g.handleTouch).roundToInt()) }
            .onSizeChanged { hw = it.width }.graphicsLayer { alpha = 1f - k }) {
            Pressable(Modifier.width(m.dp(g.handleW + 2 * g.handleTouch)).height(m.dp(g.handleTouch)),
                description = stringResource(R.string.l_dock_show),
                // как в iPhone: смахнуть вверх - домой, тап - док; долгий тап - тоже домой
                onSwipe = { _, dy -> if (dy < -g.handleTouch / 3f) { AppDockState.hide(); LauncherActions.home(); true } else false },
                onLong = { AppDockState.hide(); LauncherActions.home() },
                onTap = { AppDockState.show() }) {
                Box(Modifier.align(Alignment.Center).width(m.dp(g.handleW)).height(m.dp(g.handleH)).clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.75f)).border(m.dp(1), Color.Black.copy(alpha = 0.25f), RoundedCornerShape(50)))
            }
        }
    }
    if (k <= 0f) return

    var dw by remember { mutableIntStateOf(0) }
    val lift = (1f - k) * g.tabH / 2
    Box(Modifier.absoluteOffset { IntOffset((centerX - dw / 2f).roundToInt(), (r.bottom - g.bottom - g.tabH - 2 * g.pad + lift).roundToInt()) }
        .onSizeChanged { dw = it.width }.graphicsLayer { alpha = k }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.dp(g.gap * 2))) {
            DockBar(g, area)
            MicCircle(g)
            if (com.autobridge.app.assistant.LiveAssistant.available(LauncherModel.context)) AssistantCircle(g)
        }
    }
}

/** Док: шесть приложений пользователя, по центру; открытое - светлая капсула и синий цвет (ADR 0099). */
@Composable
internal fun DockBar(g: AppDockLogic.Geometry, area: Area) {
    val m = LocalMetrics.current
    val model = LauncherModel
    val time = rememberGlassTime(live = false)
    val shape = RoundedCornerShape(50)
    val apps = sidebarApps(model.visibleApps)
    Row(Modifier.clip(shape).background(Color(0x8C0D1426)).glass((g.tabH + 2 * g.pad) / 2f, time).padding(m.dp(g.pad)),
        horizontalArrangement = Arrangement.spacedBy(m.dp(g.gap)), verticalAlignment = Alignment.CenterVertically) {
        if (apps.isEmpty()) Txt(stringResource(R.string.l_sidebar_empty), g.label, color = TEXT_HI, align = TextAlign.Center,
            maxLines = 2, modifier = Modifier.width(m.dp(g.tabW * 4)).padding(horizontal = m.dp(g.pad)))
        for (ref in apps) {
            val label = model.label(ref) ?: ref.pkg
            DockTab(g, label, isOpen(ref, area, model.navigatorPkg), {
                val icon = rememberAppIcon(ref)
                Box(Modifier.size(m.dp(g.icon)).clip(RoundedCornerShape(m.dp(g.icon * 3 / 10)))) {
                    if (icon != null) Image(icon, null, Modifier.matchParentSize())
                }
            }) { AppDockState.hide(); LauncherActions.openApp(ref) }
        }
    }
}

/** Вкладка: иконка и подпись; открытая - светлая капсула и синий цвет, как выбранная вкладка в iPhone. */
@Composable
private fun DockTab(g: AppDockLogic.Geometry, label: String, on: Boolean, icon: @Composable (Color) -> Unit, onTap: () -> Unit) {
    val m = LocalMetrics.current
    val shape = RoundedCornerShape(50)
    val color = if (on) ON_BLUE else TEXT_HI
    Pressable(Modifier.clip(shape), description = label, focusShape = shape, onTap = onTap) { pressed ->
        Column(Modifier.width(m.dp(g.tabW)).height(m.dp(g.tabH)).drawBehind {
            if (on || pressed) drawRoundRect(Color.White.copy(alpha = if (pressed) 0.24f else 0.16f), cornerRadius = CornerRadius(size.height / 2))
        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            icon(color)
            Spacer(Modifier.height(m.dp(g.label / 3)))
            Txt(label, g.label, color = color, weight = FontWeight.Medium, align = TextAlign.Center, minSizePx = g.label * 3 / 4,
                modifier = Modifier.padding(horizontal = m.dp(g.label / 3)))
        }
    }
}

/** Отдельный стеклянный круг: голосовой ввод в поле открытого приложения (ADR 0096). */
@Composable
private fun MicCircle(g: AppDockLogic.Geometry) {
    val m = LocalMetrics.current
    val size = g.tabH + 2 * g.pad
    val time = rememberGlassTime(live = false)
    val listening = VoiceType.phase == VoiceType.Phase.LISTENING
    Pressable(Modifier.clip(CircleShape), description = stringResource(R.string.l_voice_type), focusShape = CircleShape,
        onTap = { AppDockState.hide(); VoiceType.toggle() }) { pressed ->
        Box(Modifier.size(m.dp(size)).clip(CircleShape).background(if (listening) Color(0xCC3B6FE0) else Color(0x8C0D1426))
            .glass(size / 2f, time).drawBehind { if (pressed) drawCircle(Color.White.copy(alpha = 0.2f)) },
            contentAlignment = Alignment.Center) {
            SvgIcon(Ico.MIC, g.icon, TEXT_HI, stroke = 1.8f)
        }
    }
}

/** Круг помощника Gemini Live (ADR 0100): живой спектр, пока сессия открыта. */
@Composable
internal fun AssistantCircle(g: AppDockLogic.Geometry) {
    val m = LocalMetrics.current
    val size = g.tabH + 2 * g.pad
    val live = com.autobridge.app.assistant.LiveAssistant
    val active = live.phase != com.autobridge.app.assistant.LiveAssistant.Phase.IDLE
    val time = rememberGlassTime(live = active)
    Pressable(Modifier.clip(CircleShape), description = stringResource(R.string.l_live_title), focusShape = CircleShape,
        onTap = { AppDockState.hide(); live.toggle() }) { pressed ->
        Box(Modifier.size(m.dp(size)).clip(CircleShape).background(Color(0x8C0D1426)).glass(size / 2f, time)
            .drawBehind {
                val r = this.size.minDimension / 2
                val k = if (active) 0.5f + 0.5f * kotlin.math.sin(time.t.value * 2 * kotlin.math.PI.toFloat() * 24) else 0f
                rotate(time.turn.value * 360f * (if (active) 8 else 1)) {
                    drawCircle(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(Color(0xFF7AA7FF), Color(0xFFB49CFF),
                        Color(0xFFFFB48A), Color(0xFF7FD6FF), Color(0xFF7AA7FF))), radius = r * (0.42f + 0.06f * k))
                }
                drawCircle(Color.White.copy(alpha = 0.35f), radius = r * 0.16f, center = center.copy(x = center.x - r * 0.12f, y = center.y - r * 0.14f))
                if (pressed) drawCircle(Color.White.copy(alpha = 0.2f))
            })
    }
}
