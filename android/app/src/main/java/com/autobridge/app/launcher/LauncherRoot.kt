package com.autobridge.app.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import com.autobridge.app.BridgeService
import com.autobridge.app.CarLifeState
import com.autobridge.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Launcher root: background by theme, the rail at the start of the line (left; with Arabic the screen is mirrored and the rail is on the right; except
 * full-screen YouTube) and the content area.
 */
@Composable
fun LauncherRoot(connected: Boolean) {
    val density = LocalDensity.current
    val model = LauncherModel
    // language direction: before any Ltr; "Map on the left", the Alice window and the return from Ltr (LocaleDir) follow it
    val localeDir = LocalLayoutDirection.current
    LaunchedEffect(Unit) {
        while (true) {
            model.status = withContext(Dispatchers.Default) { StatusReader.read(model.context, model.clock12h, model.dateMdy) }
            // HU headlight mode for the "Auto" theme
            model.huTheme = CarLifeState.huTheme
            delay(1000)
        }
    }
    // call state and log: on the main thread (PhoneStateListener takes the Looper of the creating thread)
    LaunchedEffect(Unit) {
        while (true) {
            PhoneController.tick(model.context)
            delay(1000)
        }
    }
    // "Start music automatically": once per desktop (new display = new session), not on every recomposition
    LaunchedEffect(connected) {
        if (connected) {
            delay(2000) // first MusicController session poll
            LauncherActions.autoplay()
        }
    }
    // the HU knob moves Compose focus in this window
    val focusManager = LocalFocusManager.current
    DisposableEffect(focusManager) {
        LauncherKnob.attach(focusManager)
        onDispose { LauncherKnob.detach(focusManager) }
    }
    BoxWithConstraints(Modifier.fillMaxSize().knobTouchReset()) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val railSize = model.railSize
        val twelveHour = model.clock12h
        val spec = remember(w, h, railSize, twelveHour) { LauncherSpecs.forSize(w, h, railSize, twelveHour) }
        val metrics = remember(spec, density) { LauncherMetrics(spec, density) }
        // tile layout in portrait is its own ([LauncherModel.layout]): the model drives the flag, each screen has its own spec
        SideEffect { model.portrait = spec.portrait }
        val pal = model.palette
        CompositionLocalProvider(LocalMetrics provides metrics, LocalAccent provides pal.accent, LocalPalette provides pal,
            LocalLocaleDirection provides localeDir) {
            Box(Modifier.fillMaxSize().launcherBackground(pal)) {
                if (!connected) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Txt(stringResource(R.string.l_connecting), spec.f1, color = Pal.SEC)
                    }
                } else {
                    // the old launcher screens (all apps, settings, calls...) are gone: going there means going to the clock
                    val area = model.area
                    LaunchedEffect(area) {
                        if (area != Area.Home && area != Area.Navigator && area !is Area.App) model.home()
                    }
                    // tap/go -> the new screen drawn (ADR 0138): the frame after the one that composed it
                    LaunchedEffect(area) {
                        androidx.compose.runtime.withFrameNanos { }
                        model.navShown(area)
                    }
                    // sky over the whole screen; the dock at the chosen edge (ADR 0118, bottom by default, ADR 0101), app windows
                    // and "two windows" take only the remaining area (areaRect), they do not cover the dock. The edge is physical: Ltr.
                    val side = model.dockSide
                    val dock = AppDockLogic.geometry(spec.w, spec.h, spec.t, side)
                    LaunchedEffect(spec.w, spec.h, side, dock.icon) {
                        val layout = "${spec.w}x${spec.h} side=$side icon=${dock.icon} strip=${dock.thickness} density=${"%.2f".format(java.util.Locale.ROOT, density.density)}"
                        com.autobridge.app.metrics.Metrics.summary?.layout(layout)
                        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.UI, "layout", "w" to spec.w, "h" to spec.h, "side" to side,
                            "icon" to dock.icon, "strip" to dock.thickness, "density" to density.density)
                    }
                    val areaBox: @Composable (Modifier) -> Unit = { mod ->
                        Box(mod.onGloballyPositioned { model.areaRect = it.boundsInRoot() }) {
                            if (area == Area.Home) LocaleDir { GlassHome() }
                        }
                    }
                    val strip: @Composable (Modifier) -> Unit = { mod ->
                        Box(mod, contentAlignment = Alignment.Center) { LocaleDir { Dock(dock) } }
                    }
                    Ltr {
                        when (side) {
                            DockSide.BOTTOM -> Column(Modifier.fillMaxSize().skyBackground()) {
                                areaBox(Modifier.weight(1f).fillMaxWidth())
                                strip(Modifier.fillMaxWidth().height(metrics.dp(dock.thickness)))
                            }
                            DockSide.TOP -> Column(Modifier.fillMaxSize().skyBackground()) {
                                strip(Modifier.fillMaxWidth().height(metrics.dp(dock.thickness)))
                                areaBox(Modifier.weight(1f).fillMaxWidth())
                            }
                            DockSide.LEFT -> Row(Modifier.fillMaxSize().skyBackground()) {
                                strip(Modifier.fillMaxHeight().width(metrics.dp(dock.thickness)))
                                areaBox(Modifier.weight(1f).fillMaxHeight())
                            }
                            DockSide.RIGHT -> Row(Modifier.fillMaxSize().skyBackground()) {
                                areaBox(Modifier.weight(1f).fillMaxHeight())
                                strip(Modifier.fillMaxHeight().width(metrics.dp(dock.thickness)))
                            }
                        }
                    }
                    // layers with pixel rects (boundsInRoot + absoluteOffset) are physical, inside Ltr
                    Ltr {
                        Box(Modifier.fillMaxSize()) {
                            EmbedLayers()
                            NavHostOverlay() // navigator templates on our own Car App host - above its map
                            VoiceTypePill() // voice input (ADR 0096)
                            AliceVoicePill() // assistant: listening / thinking / speaking - at the bottom center
                            LocaleDir { CallCard() }
                        }
                    }
                }
            }
        }
    }
}
