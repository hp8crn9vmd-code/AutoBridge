package com.autobridge.app.launcher

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.autobridge.app.R

/*
 * An Apple-style dock (ADR 0101): always at the bottom center - both on home and in apps (the app window is above it, the dock
 * does not cover it). Icons only: "Phone", "Maps", four apps of choice; past the divider - "two windows"
 * (map and app side by side) and the voice input microphone in an app. No labels, no "Back", no motion.
 */

private val ICON_TINT = Color(0xFFEEF3FB)
private val ON = Color(0xFF8FB8FF)

@Composable
internal fun Dock(g: AppDockLogic.Geometry) {
    val m = LocalMetrics.current
    val model = LauncherModel
    val area = model.area
    val time = rememberGlassTime(live = false)
    val catalog = model.catalog
    val dialer = remember(catalog) { LauncherActions.dialerRef() }
    val navPkg = model.navigatorPkg
    val navRef = remember(catalog, navPkg) { navPkg?.let { p -> catalog.firstOrNull { it.packageName == p }?.let { AppRef(it.packageName, it.className) } } }
    val apps = GlassHomeLogic.homeApps(model.visibleApps, navPkg, dialer?.pkg)
    val split = EmbedSplit.active()
    val shape = RoundedCornerShape(m.dp(g.radius))
    // the dock's padding along it is shared with the touch cells (half a gap each side), across it the cells fill it (ADR 0130)
    val edge = m.dp(maxOf(0, g.pad - g.gap / 2))
    val frame = Modifier.clip(shape).background(Color(0x990D1426)).glass(g.radius.toFloat(), time)
        .then(if (g.vertical) Modifier.padding(vertical = edge) else Modifier.padding(horizontal = edge))
    val phoneLabel = stringResource(R.string.l_home_phone)
    val mapsLabel = stringResource(R.string.l_home_maps)
    val splitLabel = stringResource(R.string.l_dock_split)
    val voiceLabel = stringResource(R.string.l_voice_type)
    @Composable fun icons() {
        DockIcon(g, dialer, Ico.PHONE, phoneLabel, open = dialer != null && area == Area.App(dialer)) { dockTap("phone"); LauncherActions.openPhone() }
        DockIcon(g, navRef, GlassHomeLogic.PIN, mapsLabel, open = area == Area.Navigator || (split && navPkg != null)) {
            dockTap("maps")
            if (model.area != Area.Navigator) LauncherActions.openNavigator()
        }
        for (ref in apps) DockIcon(g, ref, null, model.label(ref) ?: ref.pkg, open = isOpen(ref, area, navPkg)) { dockTap("app"); LauncherActions.openApp(ref) }
    }
    @Composable fun extras() {
        DockGlyph(g, if (model.split) SPLIT_ON else SPLIT, splitLabel, on = model.split) { dockTap("split"); model.toggleSplit() }
        if (area != Area.Home) DockGlyph(g, Ico.MIC, voiceLabel, on = VoiceType.phase == VoiceType.Phase.LISTENING) { dockTap("mic"); VoiceType.toggle() }
    }
    val rule = Color.White.copy(alpha = 0.22f)
    if (g.vertical) {
        // left/right (ADR 0118): one column, the rule across it
        Column(frame, horizontalAlignment = Alignment.CenterHorizontally) {
            icons()
            Box(Modifier.padding(vertical = m.dp(g.gap / 2)).height(m.dp(maxOf(1, g.icon / 40))).width(m.dp(g.icon * 7 / 10)).background(rule))
            extras()
        }
    } else {
        Row(frame, verticalAlignment = Alignment.Top) {
            icons()
            Box(Modifier.padding(horizontal = m.dp(g.gap / 2)).width(m.dp(maxOf(1, g.icon / 40))).height(m.dp(g.icon * 7 / 10))
                .align(Alignment.CenterVertically).background(rule))
            extras()
        }
    }
}

/** App icon 1:1, with a dot under an open one (like Apple). No icon - an outline glyph. */
@Composable
private fun DockIcon(g: AppDockLogic.Geometry, ref: AppRef?, fallback: List<String>?, description: String, open: Boolean, onTap: () -> Unit) {
    val m = LocalMetrics.current
    val shape = RoundedCornerShape(m.dp(g.icon * 23 / 100))
    Pressable(cell(g), description = description, focusShape = shape, onTap = onTap) { pressed ->
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            val icon = ref?.let { rememberAppIcon(it) }
            Box(Modifier.size(m.dp(g.icon)).graphicsLayer { val k = if (pressed) 0.88f else 1f; scaleX = k; scaleY = k }.clip(shape)
                .background(if (icon == null) Color.White.copy(alpha = 0.12f) else Color.Transparent), contentAlignment = Alignment.Center) {
                if (icon != null) Image(icon, null, Modifier.matchParentSize())
                else if (fallback != null) SvgIcon(fallback, g.icon / 2, ICON_TINT, stroke = 1.7f)
            }
            Box(Modifier.height(m.dp(g.dot)), contentAlignment = Alignment.Center) {
                if (open) Box(Modifier.size(m.dp(maxOf(3, g.dot * 6 / 10))).clip(CircleShape).background(Color.White.copy(alpha = 0.85f)))
            }
        }
    }
}

/** Round button past the divider: "two windows" and microphone; enabled - blue. */
@Composable
private fun DockGlyph(g: AppDockLogic.Geometry, glyph: List<String>, description: String, on: Boolean, onTap: () -> Unit) {
    val m = LocalMetrics.current
    Pressable(cell(g), description = description, focusShape = CircleShape, onTap = onTap) { pressed ->
        // the same top as an app icon (its dot is below), so icons and glyphs line up
        Box(Modifier.align(Alignment.Center).padding(bottom = if (g.vertical) 0.dp else m.dp(g.dot)).size(m.dp(g.icon)).clip(CircleShape).drawBehind {
            drawCircle(when { on -> ON.copy(alpha = 0.32f); pressed -> Color.White.copy(alpha = 0.22f); else -> Color.White.copy(alpha = 0.10f) })
        }, contentAlignment = Alignment.Center) {
            SvgIcon(glyph, g.icon / 2, if (on) ON else ICON_TINT, stroke = 1.7f)
        }
    }
}

/** A dock button tap for the session summary (ADR 0138): kind only, never the app name. */
private fun dockTap(kind: String) {
    com.autobridge.app.metrics.Metrics.summary?.dockTap(kind)
}

/** One button's touch cell (ADR 0130): larger than the icon, the cells tile the dock. */
@Composable
private fun cell(g: AppDockLogic.Geometry): Modifier {
    val m = LocalMetrics.current
    return if (g.vertical) Modifier.size(m.dp(g.cellAcross), m.dp(g.cellAlong)) else Modifier.size(m.dp(g.cellAlong), m.dp(g.cellAcross))
}

/** "Two windows": two rectangles side by side; enabled - the left one hatched. */
private val SPLIT = listOf("M3 5h18v14H3z", "M12 5v14")
private val SPLIT_ON = listOf("M3 5h18v14H3z", "M12 5v14", "M5.5 9h4", "M5.5 12h4", "M5.5 15h4")

/** The "two windows" layout for the layers (ADR 0101): map and app side by side when enabled and both are present. */
internal object EmbedSplit {
    fun active(): Boolean {
        val model = LauncherModel
        val area = model.area
        return model.split && model.navigatorPkg != null && model.appKey != null && (area == Area.Navigator || area is Area.App)
    }

    /** The map window in "two windows" or null (then the map takes the whole area). */
    fun navRect(gapPx: Float): androidx.compose.ui.geometry.Rect? =
        LauncherModel.areaRect?.takeIf { active() }?.let { AppDockLogic.split(it, gapPx).first }
}
