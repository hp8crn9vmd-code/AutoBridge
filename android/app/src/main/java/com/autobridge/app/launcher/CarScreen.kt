package com.autobridge.app.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import com.autobridge.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Экран машины (ADR 0086, 0094, 0095): главный - стекло на весь экран (GlassHome); в открытом приложении - узкая
 * стеклянная капсула у выбранного края: «Назад» на главный, четыре приложения и Gemini.
 */

/** Приложения панели: выбранные в настройках телефона, не больше четырёх, по порядку. */
fun sidebarApps(apps: List<AppRef>): List<AppRef> = apps.take(AppList.MAX)

/** Приложение [ref] сейчас на экране (навигатор живёт в своём окне - [Area.Navigator]). */
internal fun isOpen(ref: AppRef, area: Area, navigatorPkg: String?): Boolean =
    area == Area.App(ref) || (area == Area.Navigator && ref.pkg == navigatorPkg)

/** Область и панель у края из настроек. Край физический: в RTL Row кладёт первого ребёнка справа. */
@Composable
internal fun RowScope.WithSidebar(shown: Boolean, area: @Composable RowScope.() -> Unit) {
    if (!shown) { area(); return }
    val right = LauncherModel.sidebarRight
    val atStart = right == (LocalLayoutDirection.current == LayoutDirection.Rtl)
    if (atStart) Sidebar(right)
    area()
    if (!atStart) Sidebar(right)
}

/**
 * Панель в открытом приложении (ADR 0095): узкая плавающая капсула из того же матового стекла, что главный экран.
 * Сверху «Назад» - всегда на главный экран, ниже четыре приложения (открытое - со светлой точкой), внизу шар Gemini.
 */
@Composable
private fun Sidebar(rightEdge: Boolean) {
    val m = LocalMetrics.current
    val s = m.spec
    val model = LauncherModel
    val apps = sidebarApps(model.visibleApps)
    val gemini = LauncherActions.geminiAvailable()
    // в приложении панель стоит: под ней идёт видео приложения, лишние изменившиеся кадры ему мешают (ADR 0097)
    val time = rememberGlassTime(live = false)
    val icon = (minOf(s.w, s.h) / 13).coerceIn(s.appIc / 3, s.appIc * 3 / 5)
    val pad = icon / 4
    val inner = icon + 2 * pad
    val margin = maxOf(4, icon / 5)
    val shape = RoundedCornerShape(m.dp(inner / 2))
    Box(Modifier.width(m.dp(inner + 2 * margin)).fillMaxHeight().padding(m.dp(margin))) {
        Column(Modifier.fillMaxSize().clip(shape).glass(inner / 2f, time).padding(vertical = m.dp(pad)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(m.dp(pad))) {
            HomeBackButton(icon)
            SideDivider(icon)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(m.dp(pad), Alignment.CenterVertically)) {
                for (ref in apps) SidebarApp(ref, icon, isOpen(ref, model.area, model.navigatorPkg))
                if (apps.isEmpty()) SvgIcon(Ico.PLUS, icon / 2, Color.White.copy(alpha = 0.35f), stroke = 1.5f)
            }
            SideDivider(icon)
            MicButton(icon, time)
            if (gemini) GeminiButton(icon, time)
        }
    }
}

@Composable
private fun SideDivider(iconPx: Int) {
    val m = LocalMetrics.current
    Box(Modifier.width(m.dp(iconPx / 2)).height(m.dp(1)).background(Color.White.copy(alpha = 0.16f)))
}

/** Иконка приложения: скруглённый квадрат, у открытого - светлое кольцо и точка; долгий тап по открытому - на главный. */
@Composable
private fun SidebarApp(ref: AppRef, iconPx: Int, open: Boolean) {
    val m = LocalMetrics.current
    val shape = RoundedCornerShape(m.dp(iconPx * 3 / 10))
    val ring = maxOf(1, iconPx / 22)
    Pressable(Modifier, description = LauncherModel.label(ref) ?: ref.pkg, focusShape = shape,
        onLong = { if (open) LauncherActions.home() }, onTap = { LauncherActions.openApp(ref) }) { pressed ->
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val icon = rememberAppIcon(ref)
            Box(Modifier.size(m.dp(iconPx)).graphicsLayer { val k = if (pressed) 0.9f else 1f; scaleX = k; scaleY = k; alpha = if (open || pressed) 1f else 0.85f }
                .clip(shape).background(Color.White.copy(alpha = 0.08f))
                .then(if (open) Modifier.border(m.dp(ring), Color.White.copy(alpha = 0.7f), shape) else Modifier)) {
                if (icon != null) Image(icon, null, Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(m.dp(maxOf(2, iconPx / 12))))
            Box(Modifier.size(m.dp(maxOf(3, iconPx / 10))).clip(CircleShape)
                .background(if (open) Color(0xFFCFE0FF) else Color.Transparent))
        }
    }
}

/** Gemini: маленький живой шар, как на главном экране; открывает приложение Gemini в окне. */
@Composable
private fun GeminiButton(iconPx: Int, time: GlassTime) {
    val m = LocalMetrics.current
    Pressable(Modifier.clip(CircleShape), description = "Gemini", focusShape = CircleShape, onTap = { LauncherActions.openGemini() }) { pressed ->
        Canvas(Modifier.size(m.dp(iconPx)).graphicsLayer { val k = if (pressed) 0.9f else 1f; scaleX = k; scaleY = k }) { geminiOrb(time) }
    }
}

/** Микрофон: голосовой ввод в поле открытого приложения вместо клавиатуры (ADR 0096). Пока слушает - светится и дышит. */
@Composable
private fun MicButton(iconPx: Int, time: GlassTime) {
    val m = LocalMetrics.current
    val listening = VoiceType.phase == VoiceType.Phase.LISTENING
    val pulse = rememberGlassTime(live = listening)
    Pressable(Modifier.clip(CircleShape), description = stringResource(R.string.l_voice_type), focusShape = CircleShape,
        onTap = { VoiceType.toggle() }) { pressed ->
        Box(Modifier.size(m.dp(iconPx)).drawBehind {
            if (listening) {
                val p = 0.5f + 0.5f * kotlin.math.sin(pulse.t.value * 2 * kotlin.math.PI.toFloat() * 24)
                drawCircle(Color(0xFF7AA7FF).copy(alpha = 0.35f + 0.25f * p), radius = size.minDimension / 2)
                drawCircle(Color(0xFFCFE0FF).copy(alpha = 0.5f * (1 - p)), radius = size.minDimension / 2 * (0.9f + 0.1f * p),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(maxOf(1f, size.minDimension / 30)))
            } else drawCircle(Color.White.copy(alpha = if (pressed) 0.22f else 0.10f), radius = size.minDimension / 2)
        }, contentAlignment = Alignment.Center) {
            SvgIcon(Ico.MIC, iconPx / 2, Color(0xFFEEF3FB), stroke = 1.8f)
        }
    }
}

/** Плашка голосового ввода снизу по центру окна: что услышано и что вставлено. */
@Composable
internal fun VoiceTypePill() {
    val phase = VoiceType.phase
    if (phase == VoiceType.Phase.IDLE) return
    val r = LauncherModel.areaRect ?: return
    val m = LocalMetrics.current
    val s = m.spec
    val label = when (phase) {
        VoiceType.Phase.LISTENING -> VoiceType.text.ifEmpty { stringResource(R.string.l_voice_listening) }
        VoiceType.Phase.DONE -> VoiceType.text
        else -> stringResource(R.string.l_voice_failed)
    }
    val w = (r.width * 0.6f).toInt()
    val h = s.t
    Box(Modifier.absoluteOffset { androidx.compose.ui.unit.IntOffset((r.left + (r.width - w) / 2).toInt(), (r.bottom - h - s.g).toInt()) }
        .width(m.dp(w)).height(m.dp(h)).clip(RoundedCornerShape(50)).background(Color(0xD90D1426))
        .border(m.dp(1), Color.White.copy(alpha = 0.16f), RoundedCornerShape(50)).padding(horizontal = m.dp(s.g)),
        contentAlignment = Alignment.Center) {
        Txt(label, s.f2, color = if (phase == VoiceType.Phase.ERROR) Color(0xFFFFB4A8) else Color(0xFFEEF3FB), align = TextAlign.Center,
            minSizePx = s.f3)
    }
}

/** «Назад»: из приложения сразу на главный экран. */
@Composable
private fun HomeBackButton(iconPx: Int) {
    val m = LocalMetrics.current
    Pressable(Modifier.clip(CircleShape), description = stringResource(R.string.l_back), focusShape = CircleShape,
        onTap = { LauncherActions.home() }) { pressed ->
        Box(Modifier.size(m.dp(iconPx)).clip(CircleShape)
            .background(Color.White.copy(alpha = if (pressed) 0.22f else 0.10f))
            .border(m.dp(1), Color.White.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            SvgIcon(Ico.CHEV_BACK, iconPx / 2, Color(0xFFEEF3FB), stroke = 1.8f)
        }
    }
}

/** Пока приложение не открыто: большие часы, дата и подсказка. */
@Composable
internal fun IdleClock() {
    val m = LocalMetrics.current
    val s = m.spec
    val status = LauncherModel.status
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(status.time, minOf(s.h / 4, s.w / 6), color = Pal.TEXT, weight = FontWeight.Light, mono = true)
            if (status.date.isNotEmpty()) Txt(status.date, s.f1, color = Pal.SEC, align = TextAlign.Center)
            Spacer(Modifier.height(m.dp(s.g * 2)))
            Txt(stringResource(R.string.l_idle_hint), s.f2, color = Pal.SEC2, align = TextAlign.Center, maxLines = 2)
        }
    }
}

/** Звонок поверх всего: имя, «Ответить» (входящий) и «Завершить». */
@Composable
internal fun CallCard() {
    val state = PhoneController.callState
    if (state == CallState.IDLE) return
    val m = LocalMetrics.current
    val s = m.spec
    val ctx = LauncherModel.context
    val shape = RoundedCornerShape(m.dp(s.radius))
    Box(Modifier.fillMaxSize().padding(m.dp(s.g)), contentAlignment = Alignment.BottomCenter) {
        Row(Modifier.width(m.dp(minOf(s.w - 2 * s.g, s.t * 6))).height(m.dp(s.t * 3 / 2)).clip(shape)
            .background(Color(0xF00B1626)).border(m.dp(1), Color.White.copy(alpha = 0.14f), shape)
            .padding(horizontal = m.dp(s.g)), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(m.dp(s.g))) {
            Column(Modifier.weight(1f)) {
                Txt(stringResource(if (state == CallState.RINGING) R.string.l_call_incoming else R.string.l_call_ongoing), s.f3, color = Pal.SEC)
                Txt(PhoneController.callTitle, s.f1, color = Pal.TEXT, weight = FontWeight.SemiBold)
            }
            if (state == CallState.RINGING) CallButton(Ico.CALL, Pal.GREEN, stringResource(R.string.l_call_accept)) { PhoneController.accept(ctx) }
            CallButton(Ico.CALL_END, Color(0xFFE5484D), stringResource(R.string.l_hangup)) { PhoneController.end(ctx) }
        }
    }
}

@Composable
private fun CallButton(icon: List<String>, color: Color, desc: String, onTap: () -> Unit) {
    val m = LocalMetrics.current
    val size = m.spec.t * 4 / 5
    Pressable(Modifier.clip(CircleShape), description = desc, onTap = onTap) { pressed ->
        Box(Modifier.size(m.dp(size)).clip(CircleShape).background(if (pressed) color.copy(alpha = 0.7f) else color),
            contentAlignment = Alignment.Center) {
            SvgIcon(icon, size / 2, Color.White, fill = true)
        }
    }
}

@Composable
fun rememberAppIcon(ref: AppRef): ImageBitmap? {
    // при смене ref слот переиспользуется: сбрасываем, иначе осталась бы иконка прошлого приложения
    val icon by produceState(LauncherModel.cachedIcon(ref), ref) {
        value = LauncherModel.cachedIcon(ref)
        if (value == null) value = withContext(Dispatchers.IO) { LauncherModel.loadIcon(ref) }
    }
    return icon
}
