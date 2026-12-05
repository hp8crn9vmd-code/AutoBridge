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
 * The car screen (ADR 0086, 0094, 0098, 0099): home - sky, clock and dock (GlassHome); an open app takes the whole
 * screen, the dock on a strip at the bottom (AppDock). Here - shared pieces: dock list, voice pill, call, icons.
 */

/** Panel apps: those chosen in the phone settings, no more than six, in order. */
fun sidebarApps(apps: List<AppRef>): List<AppRef> = apps.take(AppList.MAX)

/** App [ref] is on screen now (the navigator lives in its own window - [Area.Navigator]). */
internal fun isOpen(ref: AppRef, area: Area, navigatorPkg: String?): Boolean =
    area == Area.App(ref) || (area == Area.Navigator && ref.pkg == navigatorPkg)

/** Voice input pill at the bottom center of the window: what was heard and what was inserted. */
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

/** While no app is open: a big clock, the date and a hint. */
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

/** Call on top of everything: name, "Answer" (incoming) and "End". */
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
    // on ref change the slot is reused: reset, otherwise the previous app's icon would remain
    val icon by produceState(LauncherModel.cachedIcon(ref), ref) {
        value = LauncherModel.cachedIcon(ref)
        if (value == null) value = withContext(Dispatchers.IO) { LauncherModel.loadIcon(ref) }
    }
    return icon
}
