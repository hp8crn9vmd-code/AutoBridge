package com.autobridge.app.launcher

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.delay
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.absoluteOffset
import com.autobridge.app.AppLog
import com.autobridge.app.R
import com.autobridge.app.carapp.CarAppHost
import com.autobridge.app.carapp.CarAreas
import com.autobridge.app.carapp.Box as CarBox
import kotlin.math.roundToInt


/** "package/class" key for launching a package: the first entry from the launchable app catalog. */
private fun keyFor(pkg: String?): String? =
    pkg?.let { p -> LauncherModel.catalog.firstOrNull { it.packageName == p }?.key }

/**
 * Live windows of other apps over the content. They live in the root, not inside screens: the TextureView must survive
 * going home, otherwise the texture dies under a running app.
 */
@Composable
fun EmbedLayers() {
    val model = LauncherModel
    val area = model.area
    val areaRect = model.areaRect
    val navKey = keyFor(model.navigatorPkg)

    // navigator over the whole area; in "two windows" (ADR 0101) - map on the left, app on the right
    val split = EmbedSplit.active()
    val halves = if (split && areaRect != null) AppDockLogic.split(areaRect, LocalMetrics.current.spec.g / 2f) else null
    val navTarget = halves?.first ?: areaRect
    LaunchedEffect(navKey, navTarget?.width, navTarget?.height, areaRect?.width, areaRect?.height) {
        EmbedHost.want(EmbedHost.nav, navKey, navTarget?.width?.roundToInt() ?: 0, navTarget?.height?.roundToInt() ?: 0,
            navTarget?.width?.roundToInt() ?: 0, navTarget?.height?.roundToInt() ?: 0)
    }
    // our own Car App host: full-screen surface, its center 1:1 in the card, and the navigator's visible area too
    val carNav = EmbedHost.nav.carHost
    val navCrop: CarBox? = null
    LaunchedEffect(carNav, navCrop) { if (carNav) CarAppHost.setCrop(navCrop) }
    SideEffect { EmbedHost.navCrop = navCrop }
    // app: one window for all apps, switching apps = launch into the same display.
    // An app tile on home (YouTube or any from "Layers") takes this same window at tile size: opening
    // another app displaces it, returning home relaunches it (there are only two slots, the second is the navigator).
    val appKey = model.appKey
    // before the user opens an app, the window holds the dock app being pre-launched, hidden (ADR 0140)
    val prewarmKey = if (appKey == null) model.currentPrewarmKey() else null
    val slotKey = appKey ?: prewarmKey
    val appTarget = halves?.second ?: areaRect
    LaunchedEffect(slotKey, appTarget?.width, appTarget?.height) {
        EmbedHost.want(EmbedHost.app, slotKey, appTarget?.width?.roundToInt() ?: 0, appTarget?.height?.roundToInt() ?: 0,
            prewarm = appKey == null && slotKey != null)
    }
    LaunchedEffect(area) {
        when (area) {
            Area.Navigator -> EmbedHost.refresh(EmbedHost.nav)
            is Area.App -> EmbedHost.refresh(EmbedHost.app)
            else -> Unit
        }
    }

    val navShown = navKey != null && (area == Area.Navigator || split)
    // no app label in the corner: in 2:1/1:2 it covered the navigator buttons (the Yandex Maps cross)
    // the navigator tile is live, like the app tile: touches go to the map, full screen - via the navigation button
    // on the rail or the knob (the owner 11.11, h1045)
    EmbedLayer(EmbedHost.nav, navTarget, shown = navShown, interactive = true,
        rounded = area != Area.Navigator, background = LocalPalette.current.mapBg,
        starting = stringResource(R.string.l_nav_starting), onCardTap = null,
        crop = navCrop, buffer = if (carNav && navTarget != null) navTarget.width.roundToInt() to navTarget.height.roundToInt() else null)
    if (slotKey != null) {
        val label = model.starting ?: ""
        // hidden: a 1x1 window keeps the TextureView drawing, so the child display exists for the pre-launch
        EmbedLayer(EmbedHost.app, appTarget, shown = appKey != null && (area is Area.App || split), interactive = true, rounded = false,
            background = LocalPalette.current.bgSolid, starting = stringResource(R.string.l_starting, label), onCardTap = null,
            hidden = appKey == null)
    }

    // Alice panel: next to the rail (left; right in RTL), full height, 0.8 of the height wide; a dim on the other side, tapping it closes
    val assistOpen = model.assistantOpen
    val aliceKey = remember(assistOpen) { if (assistOpen) LauncherActions.aliceKey() else null }
    val rtl = localeRtl()
    val aliceRect = areaRect?.let {
        val w = (it.height * 0.8f).roundToInt()
        if (rtl) Rect(it.right - w, it.top, it.right, it.bottom) else Rect(it.left, it.top, it.left + w, it.bottom)
    }
    LaunchedEffect(aliceKey, aliceRect?.width, aliceRect?.height) {
        if (aliceKey != null && aliceRect != null) {
            val w = aliceRect.width.roundToInt()
            val h = aliceRect.height.roundToInt()
            AppLog.i("ASSIST панель ${w}x$h, окно $aliceKey", false)
            EmbedHost.want(EmbedHost.alice, aliceKey, w, h)
        } else EmbedHost.want(EmbedHost.alice, null, 0, 0)
    }
    val aliceHidden = model.assistantHidden
    if (assistOpen && !aliceHidden && aliceRect != null) {
        // the layer lies in an Ltr root: padding(start) and width are from the left edge of the screen
        val scrim = if (rtl) {
            val widthDp = with(LocalDensity.current) { aliceRect.left.roundToInt().toDp() }
            Modifier.fillMaxHeight().width(widthDp)
        } else {
            val startDp = with(LocalDensity.current) { aliceRect.right.roundToInt().toDp() }
            Modifier.fillMaxSize().padding(start = startDp)
        }
        Pressable(scrim.background(Color(0xAA000000)),
            onTap = { LauncherActions.closeAssistant("тап по затемнению") }) {}
    }
    // the layer lives on after closing (as with the app): the TextureView must survive the panel
    var aliceUsed by remember { mutableStateOf(false) }
    if (assistOpen) aliceUsed = true
    if (aliceUsed) {
        EmbedLayer(EmbedHost.alice, aliceRect, shown = assistOpen && !aliceHidden, interactive = true, rounded = false,
            background = LocalPalette.current.bgSolid, starting = stringResource(R.string.l_alice_starting), onCardTap = null,
            hidden = assistOpen && aliceHidden)
    }
}

private val OFFSCREEN = IntOffset(-100_000, -100_000)

@Composable
internal fun EmbedLayer(
    slot: EmbedSlot, target: Rect?, shown: Boolean, interactive: Boolean, rounded: Boolean, background: Color,
    starting: String, onCardTap: (() -> Unit)?,
    /** Texture buffer [buffer] (px) is larger than the window: show its part [crop] 1:1; crop null - the buffer fills the window. */
    crop: CarBox? = null, buffer: Pair<Int, Int>? = null,
    /**
     * The display lives without being shown (hidden Alice): a 1x1 px window in the corner. Off screen the TextureView does not draw and does not provide
     * a SurfaceTexture, the child display is not created (stand 07.11: the slot hung in CONNECTING).
     */
    hidden: Boolean = false,
) {
    var last by remember(slot) { mutableStateOf<Rect?>(null) }
    if (target != null) last = target
    val rect = last ?: return
    val m = LocalMetrics.current
    val density = LocalDensity.current
    SideEffect { slot.interactive = shown && interactive }
    val status = slot.status
    if (shown && status == EmbedStatus.READY && slot === EmbedHost.app) {
        LaunchedEffect(Unit) { LauncherModel.launchLock.finish(); LauncherModel.starting = null }
    }
    val shape = RoundedCornerShape(if (rounded) m.dp(m.spec.radius) else m.dp(0))
    val w = with(density) { rect.width.roundToInt().toDp() }
    val h = with(density) { rect.height.roundToInt().toDp() }
    // A hidden layer is moved off screen: AndroidView in Compose takes touches within its bounds even when INVISIBLE,
    // and a hidden navigator card swallowed the "All apps" arrows. The TextureView itself stays alive.
    val onePx = with(density) { 1.toDp() }
    Box(
        Modifier.absoluteOffset { when { shown -> IntOffset(rect.left.roundToInt(), rect.top.roundToInt()); hidden -> IntOffset.Zero; else -> OFFSCREEN } }
            .size(if (hidden && !shown) onePx else w, if (hidden && !shown) onePx else h).clip(shape),
    ) {
        // textureGen: the restart button asks for a new TextureView (a fresh texture without the old producer)
        androidx.compose.runtime.key(slot.textureGen) { AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = true
                    val view = this
                    EmbedHost.adoptable(slot)?.let { runCatching { setSurfaceTexture(it) } }
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            // a hidden TextureView may drop its texture (Android frees hardware layers of a view it does not
                            // draw) and make a fresh one when shown again; the slot's texture still carries the running app:
                            // put it back instead of recreating the window and relaunching the app (6.4.9: Maps, ADR 0140)
                            val keep = EmbedHost.adoptable(slot)
                            if (keep != null && keep !== st && runCatching { view.setSurfaceTexture(keep) }.isSuccess) {
                                EmbedHost.textureKept(slot)
                                return
                            }
                            EmbedHost.textureAvailable(slot, st)
                        }
                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                        // the texture belongs to the slot: the child display's producer runs under it
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = synchronized(slot.lock) { slot.texture !== st }
                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = EmbedHost.frameArrived(slot)
                    }
                    setOnTouchListener { v, ev ->
                        if (!slot.interactive) false else { EmbedHost.touch(slot, ev, v.width, v.height); true }
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { v ->
                v.visibility = if (shown || hidden) android.view.View.VISIBLE else android.view.View.INVISIBLE
                // TextureView stretches the buffer over the window; the matrix restores 1:1 scale and shifts to the crop
                val b = buffer
                v.setTransform(if (crop == null || b == null) null else android.graphics.Matrix().apply {
                    setScale(b.first / crop.width.toFloat(), b.second / crop.height.toFloat())
                    postTranslate(-crop.left.toFloat(), -crop.top.toFloat())
                })
            },
        ) }
        if (shown) {
            if (status != EmbedStatus.READY) {
                Box(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (status == EmbedStatus.FAILED) {
                            Pressable(Modifier.fillMaxSize(), onTap = { EmbedHost.retry(slot) }) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Txt(stringResource(R.string.l_nav_failed), m.spec.f2, color = Pal.SEC2, maxLines = 3, align = TextAlign.Center)
                                }
                            }
                        } else Txt(starting, if (rounded) m.spec.fs else m.spec.f1, color = Pal.SEC2, weight = FontWeight.Medium,
                            maxLines = 2, align = TextAlign.Center)
                    }
                }
            } else if (onCardTap != null && !interactive) {
                // navigator card: a tap expands the window, touches do not go into the app
                Pressable(Modifier.fillMaxSize(), onTap = onCardTap) {}
            }
        }
    }
}

/** Area under an embedded app: the layer is drawn on top, only the background here. */
@Composable
fun EmbedAreaBackdrop() {
    Box(Modifier.fillMaxSize().background(LocalPalette.current.bgSolid))
}
