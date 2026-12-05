package com.autobridge.app.launcher

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.autobridge.app.AppLog
import com.autobridge.app.dex.DesktopKeys

/**
 * Knob and HU buttons in our launcher (ADR 0024): Compose focus over [Pressable] buttons, a frame as in AA.
 * Rotation - next/previous element, tilts - the neighbor in that direction, OK - press. The first movement after
 * a touch only shows the frame; any screen touch hides it. NAVI/MUSIC/HOME - launcher actions.
 */
object LauncherKnob : DesktopKeys.Sink, DesktopKeys.Rail {
    /** A button that can get knob focus; [tap] - its action on OK. */
    class Target { var tap: () -> Unit = {}; var description: String? = null }

    /** The frame is visible: since the last touch the knob was turned or its buttons pressed. */
    var visible by mutableStateOf(false)

    /**
     * The launcher activity instance on the HU screen; without it the bridge sends keys into the window as before. Each instance
     * has its own: an old activity (early finish, reconnect) does not stop reception for the live one.
     */
    @Volatile private var owner: Any? = null
    @Volatile private var lastDecline: String? = null

    fun resumed(o: Any) { owner = o }
    fun paused(o: Any) { if (owner === o) owner = null }

    private val main = Handler(Looper.getMainLooper())
    private var focus: FocusManager? = null // main thread only
    private var target: Target? = null // main thread only

    fun attach(fm: FocusManager) { focus = fm }
    fun detach(fm: FocusManager) { if (focus === fm) focus = null }

    /** Pressable reports focus; when leaving the screen - too, with on = false. */
    fun focused(t: Target, on: Boolean) {
        if (on) target = t else if (target === t) target = null
    }

    override fun rotate(delta: Int): Boolean = take(KnobLogic.forRotary(delta))
    override fun key(keycode: Int): Boolean = take(KnobLogic.forKey(keycode))

    /** Voice button: the Alice panel; third-party launcher or activity not on screen - not taken, Alice goes full display. */
    override fun voice(): Boolean {
        val decline = when {
            owner == null -> "активность лаунчера не на экране"
            LauncherModel.foreign != null -> "чужой лаунчер"
            else -> null
        }
        if (decline != null) {
            AppLog.i("ASSIST кнопка голоса: лаунчер не берёт ($decline)", false)
            return false
        }
        main.post { LauncherActions.toggleAssistant() }
        return true
    }

    /**
     * A swipe on the HU screen hides the rail (ADR 0062). Nothing to hide - null, the swipe goes into the window as a normal touch: activity
     * not on screen, third-party launcher, portrait (rail at the bottom), full-screen app (no rail already).
     */
    override fun hidden(): Boolean? = when {
        owner == null || LauncherModel.foreign != null || LauncherModel.portrait -> null
        LauncherModel.area is Area.App && EmbedHost.app.fullscreen -> null
        else -> LauncherModel.railHidden
    }

    override fun setHidden(hide: Boolean) {
        main.post { LauncherModel.railHidden = hide }
    }

    private fun take(k: Knob?): Boolean {
        if (k == null) return false
        // third-party launcher: its window handles the arrows itself, HOME goes via showDesktop
        val decline = when {
            owner == null -> "активность лаунчера не на экране"
            LauncherModel.foreign != null -> "чужой лаунчер"
            else -> null
        }
        if (decline != lastDecline) {
            lastDecline = decline
            AppLog.i("LAUNCHER шайба: ${decline?.let { "не беру ($it), клавиши идут в окно" } ?: "беру сам"}", false)
        }
        if (decline != null) return false
        main.post { if (!toWindow(k)) run(k) }
        return true
    }

    @Volatile private var lastWindow: String? = null

    /**
     * A third-party app expanded over the whole area (navigator as a window, an app from the list): the knob and arrows go into its
     * display, HOME/NAVI/MUSIC stay with the launcher, BACK the launcher does not take anyway. Our own Car App host (2GIS) - the template
     * buttons are ours, Compose focus walks them. Main thread.
     */
    private fun toWindow(k: Knob): Boolean {
        val code = KnobLogic.windowKey(k) ?: return false
        val slot = when (LauncherModel.area) {
            Area.Navigator -> EmbedHost.nav.takeUnless { it.carHost }
            is Area.App -> EmbedHost.app
            else -> null
        }
        val sent = slot != null && EmbedHost.key(slot, code)
        val where = if (sent) "окно ${slot?.name} (${slot?.pkg})" else null
        if (where != lastWindow) {
            lastWindow = where
            AppLog.i("LAUNCHER шайба: ${where?.let { "клавиши идут в $it" } ?: "фокус лаунчера"}", false)
        }
        if (sent) visible = false
        return sent
    }

    private var lastHome = 0L // main thread only

    private fun run(k: Knob) {
        when (k) {
            Knob.OK -> {
                val t = target
                if (visible && t != null) {
                    AppLog.i("LAUNCHER шайба OK: «${t.description ?: "без подписи"}», экран=${LauncherModel.area}", false)
                    t.tap()
                } else reveal()
            }
            Knob.HOME -> {
                val now = android.os.SystemClock.uptimeMillis()
                if (KnobLogic.doubleHome(lastHome, now)) {
                    lastHome = 0
                    visible = false
                    AppLog.i("LAUNCHER кнопка ГУ HOME дважды за ${KnobLogic.DOUBLE_HOME_MS} мс: меню ГУ", false)
                    LauncherActions.huDesktop()
                } else {
                    lastHome = now
                    act(k) { LauncherActions.home() }
                }
            }
            Knob.NAVI -> act(k) { LauncherActions.openNavigator() }
            Knob.MUSIC -> act(k) { LauncherActions.openMusic() }
            else -> if (!visible || target == null) reveal() else {
                val fm = focus
                if (fm == null || !fm.moveFocus(direction(k))) AppLog.i("LAUNCHER шайба $k: фокус не сдвинулся" +
                    (if (fm == null) " (нет FocusManager)" else ""), false)
            }
        }
    }

    private fun act(k: Knob, action: () -> Unit) {
        visible = false
        AppLog.i("LAUNCHER кнопка ГУ $k, экран=${LauncherModel.area}", false)
        action()
    }

    /** The frame appears where the focus was before the touch; no focus (the screen changed) - on the first button. */
    private fun reveal() {
        val fm = focus
        if (fm == null) { AppLog.i("LAUNCHER шайба: нет FocusManager, рамку не показать", false); return }
        visible = true
        val moved = target != null || fm.moveFocus(FocusDirection.Next)
        AppLog.i("LAUNCHER шайба: рамка фокуса на «${target?.description ?: if (moved) "?" else "нет кнопок"}», " +
            "экран=${LauncherModel.area}", false)
    }

    private fun direction(k: Knob): FocusDirection = when (k) {
        Knob.NEXT -> FocusDirection.Next
        Knob.PREVIOUS -> FocusDirection.Previous
        Knob.UP -> FocusDirection.Up
        Knob.DOWN -> FocusDirection.Down
        Knob.LEFT -> FocusDirection.Left
        else -> FocusDirection.Right
    }

    /** Color of the gap between the frame and the button - the theme background, so the frame reads on both artwork and gold. */
    fun gapColor(pal: LauncherPalette): Color = pal.bgStops.first().second
}

/** Focus frame inside the button bounds: outside it would be cut by the card clip. Ring [color] with a [gap] under it. */
fun Modifier.knobRing(show: Boolean, shape: Shape, color: Color, gap: Color, widthPx: Float): Modifier =
    if (!show) this else drawWithContent {
        drawContent()
        ring(shape, 0f, widthPx, color)
        ring(shape, widthPx, widthPx * 0.6f, gap)
    }

private fun DrawScope.ring(shape: Shape, insetPx: Float, width: Float, color: Color) {
    val d = insetPx + width / 2
    val sz = Size(size.width - 2 * d, size.height - 2 * d)
    if (sz.width <= 0f || sz.height <= 0f) return
    val outline = shape.createOutline(sz, layoutDirection, this)
    drawContext.transform.translate(d, d)
    drawOutline(outline, color, style = Stroke(width))
    drawContext.transform.translate(-d, -d)
}

/** Any screen touch hides the knob frame. Looks at DOWN before the buttons and takes nothing. */
fun Modifier.knobTouchReset(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type == PointerEventType.Press && LauncherKnob.visible) LauncherKnob.visible = false
        }
    }
}
