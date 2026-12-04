package com.autobridge.app.launcher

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
 * Экран машины, собранный заново (ADR 0086): узкая стеклянная панель у выбранного края - четыре приложения (ADR 0094),
 * Gemini и «Назад»; остальное место - открытое приложение или, пока его нет, большие часы.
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

@Composable
private fun Sidebar(rightEdge: Boolean) {
    val m = LocalMetrics.current
    val s = m.spec
    val model = LauncherModel
    val apps = sidebarApps(model.visibleApps)
    val gemini = LauncherActions.geminiAvailable()
    val density = LocalDensity.current
    val width = maxOf(s.appIc + 2 * s.g, s.t)
    // стекло: светлее у внутреннего края, тонкая линия по нему
    val glass = Brush.horizontalGradient(
        if (rightEdge) listOf(Color.White.copy(alpha = 0.09f), Color.White.copy(alpha = 0.04f))
        else listOf(Color.White.copy(alpha = 0.04f), Color.White.copy(alpha = 0.09f)))
    Box(Modifier.width(m.dp(width)).fillMaxHeight().background(glass)) {
        Box(Modifier.align(if (rightEdge) Alignment.CenterStart else Alignment.CenterEnd).width(m.dp(1)).fillMaxHeight()
            .background(Color.White.copy(alpha = 0.12f)))
        BoxWithConstraints(Modifier.fillMaxSize().padding(vertical = m.dp(s.g8))) {
            // всё на высоту экрана без прокрутки: приложения, Gemini и «Назад» - до восьми мест
            val slots = apps.size + (if (gemini) 1 else 0) + 1
            val slotPx = with(density) { maxHeight.toPx() }.toInt() / slots.coerceAtLeast(1)
            val icon = minOf(s.appIc * 4 / 5, slotPx * 3 / 4).coerceAtLeast(s.appIc / 3)
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceEvenly) {
                for (ref in apps) SidebarApp(ref, icon, isOpen(ref, model.area, model.navigatorPkg))
                if (apps.isEmpty()) Txt(stringResource(R.string.l_sidebar_empty), s.f3, color = Pal.SEC2, maxLines = 4,
                    align = TextAlign.Center, modifier = Modifier.padding(horizontal = m.dp(s.g4)))
                if (gemini) {
                    Box(Modifier.width(m.dp(icon * 2 / 3)).height(m.dp(1)).background(Color.White.copy(alpha = 0.14f)))
                    GeminiButton(icon)
                }
                BackButton(icon)
            }
        }
    }
}

/** Иконка приложения: тап открывает его на весь экран, долгий тап по открытому - назад к часам. */
@Composable
private fun SidebarApp(ref: AppRef, iconPx: Int, open: Boolean) {
    val m = LocalMetrics.current
    val s = m.spec
    val accent = LocalAccent.current
    val shape = RoundedCornerShape(m.dp(iconPx * 3 / 10))
    Pressable(Modifier.clip(shape), description = LauncherModel.label(ref) ?: ref.pkg,
        onLong = { if (open) LauncherActions.home() }, onTap = { LauncherActions.openApp(ref) }) { pressed ->
        Box(Modifier.size(m.dp(iconPx + 2 * s.g4)).background(when {
            pressed -> Pal.SURFACE_PRESSED
            open -> accent.copy(alpha = 0.22f)
            else -> Color.Transparent
        }, shape).then(if (open) Modifier.border(m.dp(maxOf(1, s.b4 / 2)), accent.copy(alpha = 0.6f), shape) else Modifier),
            contentAlignment = Alignment.Center) {
            val icon = rememberAppIcon(ref)
            Box(Modifier.size(m.dp(iconPx)).clip(CircleShape).background(Pal.SURFACE_HI)) {
                if (icon != null) Image(icon, null, Modifier.fillMaxSize())
            }
        }
    }
}

/** Gemini: стеклянный круг с кольцом акцента и звездой; работает только по вызову - тап или кнопка голоса на руле. */
@Composable
private fun GeminiButton(iconPx: Int) {
    val m = LocalMetrics.current
    val accent = LocalAccent.current
    Pressable(Modifier.clip(CircleShape), description = "Gemini", onTap = { LauncherActions.toggleAssistant() }) { pressed ->
        Box(Modifier.size(m.dp(iconPx)).clip(CircleShape)
            .background(if (pressed) accent.copy(alpha = 0.28f) else accent.copy(alpha = 0.13f))
            .border(m.dp(maxOf(1, m.spec.b4 / 2)), accent.copy(alpha = 0.6f), CircleShape), contentAlignment = Alignment.Center) {
            SvgIcon(Ico.SPARK, iconPx / 2, accent, fill = true)
        }
    }
}

/** «Назад» в открытом приложении (двойное - к часам); на экране часов неактивна. */
@Composable
private fun BackButton(iconPx: Int) {
    val m = LocalMetrics.current
    val area = LauncherModel.area
    val enabled = area != Area.Home
    Pressable(Modifier.clip(CircleShape), enabled = enabled, description = stringResource(R.string.l_back),
        onTap = { LauncherActions.embeddedBack() }) { pressed ->
        Box(Modifier.size(m.dp(iconPx)).clip(CircleShape).background(if (pressed) Pal.SURFACE_PRESSED else Color.White.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center) {
            SvgIcon(Ico.CHEV_BACK, iconPx / 2, if (enabled) Pal.TEXT else Pal.SEC2)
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
