package com.autobridge.app.ui

import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.autobridge.app.MainActivity
import com.autobridge.app.R
import com.autobridge.app.dex.AdbReason
import com.autobridge.app.dex.DelegatedDesktopAccess
import com.autobridge.app.dex.PhoneActivation
import com.autobridge.app.dex.PhoneActivationPolicy
import com.autobridge.app.dex.PhoneActivationState
import com.autobridge.app.dex.VdmDesktop

/**
 * "Activation from the phone": attempt status, button, manual input of ports and code. The work itself happens in
 * PhoneActivationService (the app restarts on activation), here only launching and display.
 * In the "Mode" section (embedded = false) this is a card with three fields; in onboarding and on the home screen - the old look.
 */
class PhoneActivationBlock(
    private val host: MainActivity,
    /** Items for an unpaired phone; null - pa_step_1..3 from "Mode". */
    private val unpairedSteps: List<String>? = null,
    private val hintRes: Int = R.string.pa_hint,
    /**
     * Onboarding step: the title ([titleView]) is placed by the screen in the step title slot, the "Activate", "Cancel" and
     * "Enter port and code manually" buttons are on the screen too (at the bottom, like other steps); the block keeps status, mockup, items and manual input fields.
     */
    private val embedded: Boolean = false,
) {
    private val c = host
    private val state = PhoneActivationState(c)
    val view: LinearLayout = c.vbox(8)
    /** "Activate AutoBridge", after activation - green "Activated". */
    private val title: TextView
    val titleView: TextView get() = title
    /** Attempt progress and errors; empty when the title said everything. */
    private val status: TextView
    private val steps: LinearLayout
    private var stepsPaired: Boolean? = null
    private val activate: LinearLayout
    private val cancel: LinearLayout
    private val manualToggle: LinearLayout
    private val manualBox: LinearLayout
    private val forget: LinearLayout
    /** "Mode" card only: "Activate again" instead of fields for an activated phone, the title and the card itself. */
    private val again: LinearLayout
    private val activationTitle: TextView
    private val card: LinearLayout
    /** "Activate again" pressed: fields are back on screen until an attempt starts. */
    private var editing = false
    /** Since "Activate again" was pressed there has been an attempt: its failure is shown and fields stay visible, success resets [editing]. */
    private var tried = false
    private val pairPort: EditText
    private val code: EditText
    private val connectPort: EditText
    private var awaitingPermission = false
    /** Access activated and no attempt running: the title became green "Activated". Updated in [refresh]. */
    var ready = false
        private set
    /** Primary button label: "Activate" or "Activate again". Updated in [refresh]. */
    var activateLabel: String = c.getString(R.string.pa_button)
        private set
    /** Number of the attempt whose log has already been requested in this screen session: the tick runs every 500 ms. */
    private var collected: String? = null

    init {
        title = c.text(c.getString(R.string.pa_title), 24f, 600).apply { letterSpacing = -0.01f; lineHeight = c.dp(30) }
        status = c.text("", 16f, 600)
        activate = if (embedded) c.primaryButton(c.getString(R.string.pa_button)) else c.primaryButton(c.getString(R.string.pa_button), heightDp = 52, sp = 16f)
        activate.setOnClickListener { if (embedded) onActivate() else onActivateCard() }
        cancel = c.tonalButton(c.getString(R.string.pa_cancel)).apply { setOnClickListener { PhoneActivation.cancel(c) } }
        manualToggle = c.containerButton(c.getString(R.string.pa_manual_toggle)).apply {
            setOnClickListener { manualBox.visibility = if (manualBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        }
        manualBox = c.vbox(if (embedded) 8 else 12)
        forget = c.linkButton(c.getString(R.string.pa_forget), 48, 15f).apply {
            setOnClickListener {
                PhoneActivation.forgetPairing(c)
                Toast.makeText(c, R.string.pa_forget_done, Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        again = c.outlineButton(c.getString(R.string.pa_again), heightDp = 52, sp = 16f).apply {
            setOnClickListener { editing = true; tried = false; refresh() }
        }
        activationTitle = c.sectionTitle(c.getString(R.string.pa_card_title))
        card = c.vbox(12).apply { background = c.shape(c.clr(R.color.surf), 20); pad(c, 16, 16, 16, 16) }
        if (embedded) {
            // the same layout as the onboarding steps (StepParts): title, attempt progress, screen mockup, numbered list, explanation, buttons
            view.addView(status, lp(WRAP, WRAP).margins(c, 0, 0, 8, 8))
            view.addView(c.stepMockCard(Mocks.developerOptions(c), compact = true), lp(MATCH, WRAP))
            steps = c.vbox().also { view.addView(it, lp(MATCH, WRAP).margins(c, 0, 18, 0, 0)) }
            view.addView(c.stepHint(c.getString(hintRes)), lp(MATCH, WRAP))
            view.addView(activate, c.lpDp(MATCH, 64).margins(c, 0, 8, 0, 0))
            view.addView(cancel, c.lpDp(MATCH, 52))
            view.addView(manualToggle, c.lpDp(MATCH, 56))
            manualBox.visibility = View.GONE
            manualBox.addView(c.text(c.getString(R.string.pa_manual_hint), 13f, 400, c.clr(R.color.on2)), lp(WRAP, WRAP).margins(c, 8, 0, 8, 0))
            pairPort = field(c.getString(R.string.pa_field_pair_port))
            code = field(c.getString(R.string.pa_field_code))
            connectPort = field(c.getString(R.string.pa_field_connect_port))
            listOf(pairPort, code, connectPort).forEach { manualBox.addView(it, c.lpDp(MATCH, 52)) }
            manualBox.addView(c.tonalButton(c.getString(R.string.pa_manual_go)).apply { setOnClickListener { onManual() } }, c.lpDp(MATCH, 52))
            view.addView(manualBox, lp(MATCH, WRAP))
            view.addView(forget, c.lpDp(MATCH, 48))
        } else {
            // Field names were set by the product owner and differ from adb terms; mapped by the phone windows:
            //  1) "Pairing port" (the main "Wireless debugging" window) - this is the adb connect port  -> connectPort;
            //  2) "Connection code" - the pairing code from the popup window                              -> code;
            //  3) "Connection port" (the popup window with the code) - this is the adb pair port          -> pairPort.
            steps = c.vbox()
            connectPort = field("43313", true)
            code = field("278263", true)
            pairPort = field("43331", true)
            fun labeled(label: Int, f: EditText) = c.vbox(6).apply {
                addView(c.text(c.getString(label), 13f, 400, c.clr(R.color.on2)))
                addView(f, c.lpDp(MATCH, 48))
            }
            manualBox.addView(labeled(R.string.pa_card_port_main, connectPort), lp(MATCH, WRAP))
            manualBox.addView(View(c).apply { background = c.shape(c.clr(R.color.surf2), 1) }, c.lpDp(c.dp(64), 2).apply { gravity = Gravity.CENTER_HORIZONTAL })
            manualBox.addView(labeled(R.string.pa_card_code, code), lp(MATCH, WRAP))
            manualBox.addView(labeled(R.string.pa_card_port_popup, pairPort), lp(MATCH, WRAP))
            card.addView(manualBox, lp(MATCH, WRAP))
            card.addView(status, lp(MATCH, WRAP))
            card.addView(activate, c.lpDp(MATCH, 52))
            card.addView(cancel, c.lpDp(MATCH, 52))
            view.addView(activationTitle, lp(WRAP, WRAP))
            view.addView(card, lp(MATCH, WRAP))
            view.addView(again, c.lpDp(MATCH, 52).margins(c, 0, 8, 0, 0))
        }
        refresh()
    }

    /** From the screen tick (500 ms) and onShow: all checks are cheap. */
    fun refresh() {
        val live = PhoneActivation.status
        val access = DelegatedDesktopAccess.status(c)
        val paired = state.paired
        val busy = PhoneActivation.busy
        val failed = !busy && live.step == PhoneActivation.Step.FAILED &&
            (access != DelegatedDesktopAccess.Status.READY || (!embedded && editing && tried))
        val (text, color) = when {
            busy -> c.getString(stepText(live.step)) to R.color.warn
            failed ->
                c.getString(R.string.pa_s_failed, live.detail ?: c.getString(live.reason?.messageRes ?: AdbReason.INTERNAL.messageRes)) to R.color.warn
            else -> attempt(access, state)
        }
        // title and status in one: "Activated" replaces the call to action, the separate line is only attempt progress and errors
        ready = !busy && access == DelegatedDesktopAccess.Status.READY
        title.text = c.getString(if (ready) R.string.bm_act_on else R.string.pa_title)
        title.setTextColor(c.clr(if (ready) R.color.ok else R.color.on))
        // in the "Mode" card "access lost" is shown by the banner at the top (like "not activated"), here only attempt progress and errors
        val plain = !failed && (ready || (!busy && (text == c.getString(R.string.bm_act_off) || (!embedded && text == c.getString(R.string.bm_act_lost)))))
        status.text = text
        status.setTextColor(c.clr(color))
        status.visibility = if (plain) View.GONE else View.VISIBLE
        if (embedded && stepsPaired != paired) {
            // a paired phone does not need a code: steps 2 and 3 are replaced by one line
            stepsPaired = paired
            steps.removeAllViews()
            val items = if (paired) listOf(c.getString(R.string.pa_step_paired))
                else unpairedSteps ?: listOf(R.string.pa_step_1, R.string.pa_step_2, R.string.pa_step_3).map { c.getString(it) }
            steps.addView(c.numberedList(items), lp(MATCH, WRAP))
        }
        activateLabel = c.getString(if (paired || access == DelegatedDesktopAccess.Status.READY) R.string.pa_button_again else R.string.pa_button)
        if (!embedded) {
            if (busy) tried = true
            else if (ready && tried && live.step != PhoneActivation.Step.FAILED) { editing = false; tried = false }
            // an activated phone does not need the fields until "Activate again" is pressed
            val fields = busy || !ready || editing
            activationTitle.visibility = if (fields) View.VISIBLE else View.GONE
            card.visibility = if (fields) View.VISIBLE else View.GONE
            again.visibility = if (fields) View.GONE else View.VISIBLE
            activate.visibility = if (busy) View.GONE else View.VISIBLE
            cancel.visibility = if (busy) View.VISIBLE else View.GONE
            return
        }
        (activate.getChildAt(0) as TextView).text = activateLabel
        activate.visibility = View.GONE
        cancel.visibility = View.GONE
        manualToggle.visibility = View.GONE
        if (busy) manualBox.visibility = View.GONE
        forget.visibility = if (paired && !busy) View.VISIBLE else View.GONE
    }

    /** Result of the last attempt after an app restart: shown by access state, not by the message. */
    private fun attempt(access: DelegatedDesktopAccess.Status, state: PhoneActivationState): Pair<String, Int> {
        val nonce = state.nonce
        if (nonce != null) {
            when (state.progress(access == DelegatedDesktopAccess.Status.READY)) {
                PhoneActivationPolicy.Progress.READY -> state.clear()
                PhoneActivationPolicy.Progress.PENDING ->
                    return c.getString(R.string.pa_s_pending) to R.color.warn
                PhoneActivationPolicy.Progress.EXPIRED -> {
                    // A restart may have interrupted reading the log: ask once, then show what there is.
                    if (!state.failureChecked && collected != nonce) {
                        collected = nonce
                        PhoneActivation.collectFailure(c)
                    }
                    val why = state.failure
                    if (access != DelegatedDesktopAccess.Status.READY) {
                        return (if (why != null) c.getString(R.string.pa_s_expired_why, why) else c.getString(R.string.pa_s_expired)) to R.color.warn
                    }
                    state.clear()
                }
            }
        }
        return when (access) {
            DelegatedDesktopAccess.Status.READY -> c.getString(R.string.bm_act_on) to R.color.ok
            DelegatedDesktopAccess.Status.PERMISSION_LOST -> c.getString(R.string.bm_act_lost) to R.color.warn
            DelegatedDesktopAccess.Status.INACTIVE -> c.getString(R.string.bm_act_off) to R.color.warn
        }
    }

    private fun stepText(step: PhoneActivation.Step): Int = when (step) {
        PhoneActivation.Step.WAIT_CODE -> R.string.pa_s_wait_code
        PhoneActivation.Step.PAIRING -> R.string.pa_s_pairing
        PhoneActivation.Step.CONNECTING -> R.string.pa_s_connecting
        PhoneActivation.Step.STARTING -> R.string.pa_s_starting
        else -> R.string.pa_s_searching
    }

    // --- launch ---

    private fun missingPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            add(Manifest.permission.POST_NOTIFICATIONS)
        // Android 17: without the permission mDNS port discovery is silently blocked; loopback to adbd itself does not need it
        if (Build.VERSION.SDK_INT >= 37 && c.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED)
            add(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }

    /** Onboarding step buttons: the same actions as the block buttons. */
    fun activateNow() = onActivate()

    fun cancelNow() = PhoneActivation.cancel(c)

    fun toggleManual() {
        if (PhoneActivation.busy) return
        manualBox.visibility = if (manualBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun onActivate() {
        if (PhoneActivation.busy) return
        val ask = missingPermissions()
        if (ask.isNotEmpty()) {
            awaitingPermission = true
            host.requestPermissions(ask.toTypedArray(), REQ_PHONE_ACTIVATION)
            return
        }
        begin()
    }

    /** System request result: a refusal does not block, the user still has manual input. */
    fun onPermissionResult() {
        if (!awaitingPermission) return
        awaitingPermission = false
        begin()
    }

    private fun begin() {
        val needsCode = !state.paired
        com.autobridge.app.AppLog.i("PHONE activate paired=${state.paired} ${VdmDesktop.debugSettingsRaw(c)} " +
            "usbMissing=${VdmDesktop.usbDebugMissing(c)} notif=${c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()}")
        // Android turns off "Wireless debugging" itself on network change and reboot: the paired phone then knocks on
        // the old port and fails with REFUSED within a second (log 2026-11-03) - lead to the debugging screen and say what to turn on
        if (!needsCode && Settings.Global.getInt(c.contentResolver, ADB_WIFI_ENABLED, 1) == 0) {
            status.text = c.getString(R.string.pa_need_wifi_debug)
            status.setTextColor(c.clr(R.color.warn))
            status.visibility = View.VISIBLE
            if (!view.isAttachedToWindow) Toast.makeText(c, R.string.pa_need_wifi_debug, Toast.LENGTH_LONG).show()
            runCatching { c.startActivity(PhoneActivation.developerSettingsIntent()) }
            return
        }
        // Android 17: without USB debugging Samsung stops adbd when the HU connects, and the car screen goes dark with the phone
        if (VdmDesktop.usbDebugMissing(c)) {
            status.text = c.getString(R.string.pa_need_usb_debug)
            status.setTextColor(c.clr(R.color.warn))
            status.visibility = View.VISIBLE
            if (!view.isAttachedToWindow) Toast.makeText(c, R.string.pa_need_usb_debug, Toast.LENGTH_LONG).show()
            runCatching { c.startActivity(PhoneActivation.developerSettingsIntent()) }
            return
        }
        if (needsCode && !c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            status.text = c.getString(R.string.pa_need_notif)
            status.setTextColor(c.clr(R.color.warn))
            manualBox.visibility = View.VISIBLE
            // block without display (button on the home screen): nobody will see the status, say it with a toast
            if (!view.isAttachedToWindow) Toast.makeText(c, R.string.pa_need_notif, Toast.LENGTH_LONG).show()
            return
        }
        PhoneActivation.start(c)
        // the pairing code is entered in a notification over the system window: lead the user to the debugging screen
        if (needsCode) runCatching { c.startActivity(PhoneActivation.developerSettingsIntent()) }
        refresh()
    }

    /** Card button: all fields empty - normal activation (code from the notification), otherwise manual with the entered values. */
    private fun onActivateCard() {
        if (listOf(pairPort, code, connectPort).all { it.text.isNullOrBlank() }) onActivate() else onManual()
    }

    private fun onManual() {
        if (PhoneActivation.busy) return
        val pair = pairPort.text.toString().toIntOrNull() ?: 0
        val connect = connectPort.text.toString().toIntOrNull() ?: 0
        val digits = code.text.toString().trim()
        if (!state.paired) {
            if (!PhoneActivationPolicy.isValidPort(pair)) { pairPort.error = c.getString(R.string.pa_field_bad_port); return }
            if (!PhoneActivationPolicy.isValidCode(digits)) { code.error = c.getString(R.string.pa_field_bad_code); return }
        } else if (!PhoneActivationPolicy.isValidPort(connect)) {
            connectPort.error = c.getString(R.string.pa_field_bad_port)
            return
        }
        if (connect != 0 && !PhoneActivationPolicy.isValidPort(connect)) { connectPort.error = c.getString(R.string.pa_field_bad_port); return }
        PhoneActivation.start(c, if (state.paired) 0 else pair, if (state.paired) null else digits, connect)
        code.text.clear()
        refresh()
    }

    private companion object {
        /** Notifications (code input) and local network (mDNS port discovery) before activation; 38-41 are taken in SettingsSectionScreen and CarPairing. */
        const val REQ_PHONE_ACTIVATION = 42

        /** Settings.Global.ADB_WIFI_ENABLED is a hidden constant, apps may read it. */
        const val ADB_WIFI_ENABLED = "adb_wifi_enabled"
    }

    /** [outlined] - a "Mode" card field: border on the screen background; otherwise a surf2 plate (onboarding). */
    private fun field(hint: String, outlined: Boolean = false): EditText = EditText(c).apply {
        this.hint = hint
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(c.clr(R.color.on))
        setHintTextColor(c.clr(R.color.on2))
        background = if (outlined) c.shape(c.clr(R.color.bg), 12, c.clr(R.color.line), 1) else c.shape(c.clr(R.color.surf2), 14)
        pad(c, if (outlined) 14 else 16, 0, if (outlined) 14 else 16, 0)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_NUMBER
        typeface = c.sans(400)
    }
}
