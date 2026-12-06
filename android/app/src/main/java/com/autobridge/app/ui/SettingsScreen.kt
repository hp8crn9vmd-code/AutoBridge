package com.autobridge.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.autobridge.app.AppLocale
import com.autobridge.app.AppLog
import com.autobridge.app.AppTheme
import com.autobridge.app.BuildConfig
import com.autobridge.app.CarLifeState
import com.autobridge.app.MainActivity
import com.autobridge.app.R
import com.autobridge.app.aa.AaPrefs
import com.autobridge.app.aa.CarPreset
import com.autobridge.app.aa.CustomVideoMode
import com.autobridge.app.aa.EqPreset
import com.autobridge.app.aa.FpsSetting
import com.autobridge.app.aa.MicMode
import com.autobridge.app.aa.VideoMode
import com.autobridge.app.dex.DelegatedDesktopAccess
import com.autobridge.app.dex.DexPrefs
import com.autobridge.app.dex.VdmHostRestart
import com.autobridge.app.dex.VideoRangeMode
import com.autobridge.app.link.car.CarProfile
import com.autobridge.app.link.car.WlMode
import com.autobridge.app.link.car.WlModePrefs
import com.autobridge.app.update.UpdatePrefs
import com.autobridge.app.update.Updater

/** "Back + title" header and a scrolling body. */
fun scaffold(ctx: Context, title: String, onBack: () -> Unit, body: View): LinearLayout = ctx.vbox().apply {
    val header = ctx.hbox(4).apply {
        pad(ctx, 4, 8, 8, 0)
        addView(ctx.iconButton(R.drawable.ic_back, ctx.clr(R.color.on), ctx.getString(R.string.set_back)).apply { setOnClickListener { onBack() } })
        addView(ctx.text(title, 22f, 600))
    }
    addView(header, ctx.lpDp(MATCH, 64))
    addView(ScrollView(ctx).apply {
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(body, ViewGroup.LayoutParams(MATCH, WRAP))
    }, lp(MATCH, 0, 1f))
}

/** Settings sections: one row each on the main screen, each with its own screen inside (SettingsSectionScreen). */
enum class SettingsSection(val key: String, val titleRes: Int, val iconRes: Int) {
    /** Desktop activation (one mode - the AutoBridge launcher, nothing to choose): the "mode" key stayed the same. */
    MODE("mode", R.string.bm_title, R.drawable.ic_plug),

    /** Six apps on the car screen: selection and order (LauncherPrefs.apps, the launcher picks it up immediately). */
    CAR_APPS("car_apps", R.string.ca_title, R.drawable.ic_apps),
    APPEARANCE("appearance", R.string.set_sec_appearance, R.drawable.ic_palette),
    VIDEO("video", R.string.set_video, R.drawable.ic_video),
    SOUND("sound", R.string.set_sec_sound, R.drawable.ic_mic),

    /** Equalizer: entered from "Sound and microphone", no row of its own on the main screen. */
    EQ("eq", R.string.eq_title, R.drawable.ic_equalizer),

    /** Wireless: only in a build with BuildConfig.WIRELESS_BETA. */
    WIRELESS("wireless", R.string.wl_title, R.drawable.ic_wifi),
    UPDATES("updates", R.string.upd_title, R.drawable.ic_download);

    companion object {
        /** Sections of this build: without the wireless beta it is absent from both the menu and the key; without updates - their section. */
        fun shown(): List<SettingsSection> = values().filter {
            (it != WIRELESS || BuildConfig.WIRELESS_BETA) && (it != UPDATES || Updater.ENABLED)
        }

        fun byKey(key: String?): SettingsSection? = shown().firstOrNull { it.key == key }

        /** Rows of the main settings screen: subsections (EQ) open from their sections. */
        fun menu(): List<SettingsSection> = shown().filter { it != EQ }
    }
}

/** Two languages: English and Arabic. "System default" resolves to one of them ([shownLang]). */
private val LANGS = listOf(
    "en" to R.string.lang_en,
    "ar" to R.string.lang_ar,
)

/** Selected language for the mark: an explicit choice or the system language (Arabic - Arabic, anything else - English). */
private fun shownLang(c: Context): String = AppLocale.get(c).takeIf { it != AppLocale.SYSTEM }
    ?: if (android.content.res.Resources.getSystem().configuration.locales[0].language == "ar") "ar" else "en"

private val THEMES = listOf(
    AppTheme.SYSTEM to R.string.theme_system,
    AppTheme.LIGHT to R.string.theme_light,
    AppTheme.MEDIUM to R.string.theme_medium,
    AppTheme.DARK to R.string.theme_dark,
)

internal val MICS = listOf(
    Triple(MicMode.CAR, R.string.mic_car_title, R.string.mic_car_sub),
    Triple(MicMode.PHONE, R.string.mic_phone_title, R.string.mic_phone_sub),
    Triple(MicMode.AUTO, R.string.mic_auto_title, R.string.mic_auto_sub),
)

internal val EQ_PRESETS = listOf(
    EqPreset.FLAT to R.string.eq_preset_flat,
    EqPreset.BASS to R.string.eq_preset_bass,
    EqPreset.VOCAL to R.string.eq_preset_vocal,
    EqPreset.ROCK to R.string.eq_preset_rock,
    EqPreset.ELECTRONIC to R.string.eq_preset_electronic,
    EqPreset.CUSTOM to R.string.eq_preset_custom,
)

internal fun Context.eqPresetName(p: EqPreset): String = getString(EQ_PRESETS.first { it.first == p }.second)

/** Desktop activation state from the PC: label and color. Cheap (checks four permissions), fine for the ticker. */
private fun Context.desktopActivation(): Pair<String, Int> = when (DelegatedDesktopAccess.status(this)) {
    DelegatedDesktopAccess.Status.READY -> getString(R.string.bm_act_on) to R.color.ok
    DelegatedDesktopAccess.Status.PERMISSION_LOST -> getString(R.string.bm_act_lost) to R.color.warn
    DelegatedDesktopAccess.Status.INACTIVE -> getString(R.string.bm_act_off) to R.color.warn
}

internal fun Context.micMissing(aa: AaPrefs): Boolean =
    aa.micMode != MicMode.CAR && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED

/** Update status line and its color: the same on the main screen and in the "Updates" section. */
private fun Context.updateStatus(): Pair<String, Int> {
    val rel = Updater.available(this)
    val err = Updater.error
    return when {
        Updater.step == Updater.Step.CHECKING -> getString(R.string.upd_status_checking) to R.color.on2
        Updater.step == Updater.Step.DOWNLOADING -> getString(R.string.upd_status_downloading, rel?.version ?: "", Updater.progress) to R.color.on2
        Updater.step == Updater.Step.INSTALLING -> getString(R.string.upd_status_installing) to R.color.on2
        err != null -> err.get(this) to R.color.warn
        rel != null -> getString(R.string.upd_status_available, rel.version) to R.color.acc
        UpdatePrefs(this).lastCheck > 0 -> getString(R.string.upd_status_latest) to R.color.ok
        else -> getString(R.string.upd_status_never) to R.color.on2
    }
}

/** Main settings screen: sections with current values, help, version. */
class SettingsScreen(host: MainActivity) : Screen(host) {
    private val aa = AaPrefs(ctx)
    private val summaries = HashMap<SettingsSection, TextView>()
    override val view: View

    init {
        val c = ctx
        val body = c.vbox(12).apply { pad(c, 16, 4, 16, 16) }

        val sections = c.card()
        for ((i, s) in SettingsSection.menu().withIndex()) {
            if (i > 0) sections.addView(c.divider())
            sections.addView(sectionRow(s))
        }
        body.addView(sections, lp(MATCH, WRAP))

        body.addView(c.sectionTitle(c.getString(R.string.set_help)))
        val links = c.card().apply {
            addView(link(R.drawable.ic_report, c.getString(R.string.set_report_title), c.getString(R.string.set_report_note), false) { LogShare.shareReport(c) })
            addView(c.divider())
            addView(link(R.drawable.ic_alert, c.getString(R.string.diag_settings_item), null, false) { host.showDiag() })
            addView(c.divider())
            addView(link(R.drawable.ic_refresh_btn, c.getString(R.string.set_rerun_setup), null, false) { host.showOnboarding(rerun = true) })
            addView(c.divider())
            addView(link(R.drawable.ic_check, c.getString(R.string.set_check_ready), null, false) { host.showOnboarding(checklist = true) })
            addView(c.divider())
            addView(link(R.drawable.ic_terminal, c.getString(R.string.set_for_devs), null, true) { host.showDev() })
            addView(c.divider())
            addView(link(R.drawable.ic_logo, c.getString(R.string.about_title), c.getString(R.string.about_note), false) { host.showAbout() })
        }
        body.addView(links, lp(MATCH, WRAP))

        body.addView(View(c), lp(MATCH, c.dp(12), 1f))
        val ver = try {
            c.packageManager.getPackageInfo(c.packageName, 0).versionName
        } catch (_: Exception) {
            "?"
        }
        body.addView(c.text(c.getString(R.string.set_footer, ver), 13f, 400, c.clr(R.color.on2)).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))

        refreshSummaries()
        view = scaffold(c, c.getString(R.string.set_title), { host.back() }, body)
    }

    override fun onShow() = refreshSummaries()

    override fun tick() = refreshSummaries()

    override fun onPermissionResult() = refreshSummaries()

    private fun sectionRow(s: SettingsSection): View {
        val c = ctx
        val sum = c.text("", 14f, 400, c.clr(R.color.on2)).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        summaries[s] = sum
        return c.hbox(14).apply {
            pad(c, 14, 12, 12, 12)
            minimumHeight = c.dp(76)
            background = c.rippleBg(null, 0)
            isClickable = true
            setOnClickListener { host.showSettingsSection(s) }
            val badge = FrameLayout(c).apply {
                background = c.shape(c.clr(R.color.pric), 14)
                addView(c.icon(s.iconRes, 22, c.clr(R.color.acc)), FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER))
            }
            addView(badge, c.lpDp(c.dp(44), 44))
            val col = c.vbox(2).apply {
                addView(c.text(c.getString(s.titleRes), 17f, 500))
                addView(sum)
            }
            addView(col, lp(0, WRAP, 1f))
            addView(c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
        }
    }

    /** Labels under the sections: current values, and when there is a problem - its description in the warning color. */
    private fun refreshSummaries() {
        val c = ctx
        fun set(s: SettingsSection, text: String, color: Int = R.color.on2) {
            val tv = summaries[s] ?: return
            if (tv.text.toString() != text) tv.text = text
            tv.setTextColor(c.clr(color))
        }
        val (act, actColor) = c.desktopActivation()
        set(SettingsSection.MODE, act, actColor)

        set(SettingsSection.CAR_APPS, c.getString(R.string.ca_sum, com.autobridge.app.launcher.LauncherPrefs(c).apps.size,
            com.autobridge.app.launcher.AppList.MAX))

        val lang = c.getString(LANGS.first { it.first == shownLang(c) }.second)
        val theme = c.getString(THEMES.firstOrNull { it.first == AppTheme.get(c) }?.second ?: R.string.theme_system)
        set(SettingsSection.APPEARANCE, c.getString(R.string.set_sum_appearance, lang, theme))

        val mode = c.getString(if (aa.transcode) R.string.set_transcode_title else R.string.set_direct_title)
        val geo = aa.videoGeometry.effective(aa.transcode)
        val res = if (geo is VideoMode) c.getString(geo.titleRes) else geo.outLabel
        set(SettingsSection.VIDEO, listOfNotNull(mode, res, c.getString(aa.fpsSetting.titleRes)).joinToString(" · "))

        if (c.micMissing(aa)) {
            set(SettingsSection.SOUND, c.getString(R.string.mic_no_permission), R.color.warn)
        } else {
            val mic = c.getString(R.string.set_sum_mic, c.getString(MICS.first { it.first == aa.micMode }.second))
            val eq = if (aa.usbAudio && !aa.eq.isFlat) c.getString(R.string.eq_sum, c.eqPresetName(aa.eqPreset)) else null
            set(SettingsSection.SOUND, listOfNotNull(if (aa.usbAudio) c.getString(R.string.set_usb_audio_title) else null, eq, mic).joinToString(" · "))
        }

        val (upd, color) = c.updateStatus()
        set(SettingsSection.UPDATES, upd, color)

        if (BuildConfig.WIRELESS_BETA) {
            val car = CarProfile(c)
            val dev = car.btName ?: car.btMac ?: ""
            val carText = when {
                !car.isSet -> null
                WlModePrefs(c).mode == WlMode.BOX -> dev      // the remembered device is a box, "Car:" would be untrue here
                else -> c.getString(R.string.wl_car_line, dev)
            }
            set(SettingsSection.WIRELESS, listOfNotNull(CarLifeState.wireless ?: c.getString(R.string.wl_off), carText).joinToString(" · "))
        }
    }

    private fun link(icon: Int, title: String, note: String?, chevron: Boolean, onClick: () -> Unit): View {
        val c = ctx
        return c.hbox(14).apply {
            pad(c, 16, 0, 16, 0)
            background = c.rippleBg(null, 0)
            isClickable = true
            setOnClickListener { onClick() }
            addView(c.icon(icon, 22, c.clr(R.color.on2)))
            addView(c.text(title, 16f, 500), lp(0, WRAP, 1f))
            if (note != null) addView(c.text(note, 13f, 400, c.clr(R.color.on2)))
            if (chevron) addView(c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
            layoutParams = c.lpDp(MATCH, 56)
        }
    }
}

/** A toggle of several buttons in a frame; the selected one is filled with pric and marked "✓". */
class Segmented(val ctx: Context, private val labels: List<String>, sp: Float, val onPick: (Int) -> Unit) {
    private val buttons = ArrayList<TextView>()
    val view: LinearLayout = ctx.hbox().apply {
        background = ctx.shape(0, 24, ctx.clr(R.color.line), 1.5f)
        clipToOutline = true
    }

    init {
        for ((i, label) in labels.withIndex()) {
            val b = ctx.text(label, sp, 600).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                pad(ctx, 6, 0, 6, 0)
                isClickable = true
                setOnClickListener { onPick(i) }
            }
            buttons.add(b)
            view.addView(b, lp(0, ctx.dp(48), 1f))
        }
    }

    fun setSelected(sel: Int) {
        for ((i, b) in buttons.withIndex()) {
            val on = i == sel
            b.background = ctx.rippleBg(if (on) ctx.shape(ctx.clr(R.color.pric), 0) else null, 0)
            b.setTextColor(ctx.clr(if (on) R.color.onpric else R.color.on))
            b.text = if (on) "✓ ${labels[i]}" else labels[i]
        }
    }

    /** A disabled toggle is dimmed, taps do not pass (the click is on each button, not on the frame). */
    fun setEnabled(on: Boolean) {
        view.alpha = if (on) 1f else 0.45f
        for (b in buttons) {
            b.isEnabled = on
            b.isClickable = on
        }
    }
}

/** One settings section (language and theme, video, sound, HU, updates). */
class SettingsSectionScreen(host: MainActivity, val section: SettingsSection) : Screen(host) {
    private val aa = AaPrefs(ctx)
    private val langRows = LinkedHashMap<String, RadioRow>()
    private val themeRows = LinkedHashMap<String, RadioRow>()
    private var actHost: LinearLayout? = null
    /** Activation status banner at the top of "Own launcher" mode. */
    private var actBanner: View? = null
    private var actBannerIcon: ImageView? = null
    private var actBannerText: TextView? = null
    /** "Calls and contacts" row: visible if AutoBridge is selected and not everything is allowed. */
    private var phoneCardRow: View? = null
    private var ownLauncherSelected = true
    private var phoneActivation: PhoneActivationBlock? = null
    private var customResNote: TextView? = null
    private var resField: LinearLayout? = null
    private var resValue: TextView? = null
    private var resRatio: TextView? = null
    private var resSub: TextView? = null
    private var resChevron: ImageView? = null
    private var resPopup: PopupWindow? = null
    private var desktopFpsSeg: Segmented? = null
    private var desktopFpsNote: TextView? = null
    private var videoRangeSeg: Segmented? = null
    private var updStatus: TextView? = null
    private var updButton: TextView? = null
    /** "Over the air" section (plan stage 3, ADR 0104): only for SettingsSection.WIRELESS. */
    private val wireless: WirelessSettings? = if (section == SettingsSection.WIRELESS) WirelessSettings(host) else null
    private val body: LinearLayout = ctx.vbox(6).apply { pad(ctx, 16, 4, 16, 16) }
    /** Equalizer (plan stage 3, ADR 0104): only for SettingsSection.EQ. */
    private val eq: EqualizerSection? = if (section == SettingsSection.EQ) EqualizerSection(ctx, aa, body) else null
    /** Sound (plan stage 3, ADR 0104): only for SettingsSection.SOUND. */
    private val sound: SoundSection? = if (section == SettingsSection.SOUND)
        SoundSection(host, aa, body, { t, c -> note(t, c) }, { d, l, s, p -> PickField(d, l, s, p) }) else null
    override val view: View

    init {
        when (section) {
            SettingsSection.MODE -> buildMode()
            SettingsSection.CAR_APPS -> buildCarApps()
            SettingsSection.APPEARANCE -> buildAppearance()
            SettingsSection.VIDEO -> buildVideo()
            SettingsSection.SOUND -> sound!!.build()
            SettingsSection.EQ -> eq!!.build()
            SettingsSection.UPDATES -> body.addView(updateCard(), lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
            SettingsSection.WIRELESS -> body.addView(wireless!!.card(), lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
        }
        view = scaffold(ctx, ctx.getString(section.titleRes), { host.back() }, body)
    }

    override fun onShow() {
        if (section == SettingsSection.MODE) refreshMode()      // activation may have been done while the screen was closed
        if (section == SettingsSection.VIDEO) refreshVideoMode()      // the custom resolution may have been changed in the developer section
        sound?.refreshMic()
        eq?.refresh()
        sound?.refreshEqEntry()
        if (section == SettingsSection.UPDATES) Updater.checkOnOpen(ctx)
        refreshUpdate()
        wireless?.refresh()
    }

    override fun onHide() {
        resPopup?.dismiss()
        sound?.dismiss()
        wireless?.onHide()
    }

    override fun tick() {
        if (section == SettingsSection.MODE) refreshMode()
        refreshUpdate()
        wireless?.refresh()
    }

    override fun onPermissionResult() {
        sound?.refreshMic()
        refreshPhoneCardPermissions()
        phoneActivation?.onPermissionResult()
        sound?.onPermissionResult()
        wireless?.onPermissionResult()
    }

    override fun onActivityResultDone() { wireless?.refresh() }

    /** "Over the air" section: rebuilt only when what is drawn on it changes ([WlView]), otherwise input fields lose focus. */

    private companion object {
        /** Shelter (F-Droid/Play, GPL): creates a work profile on Android 14 and older (ADR 0129). */
        const val SHELTER = "net.typeblog.shelter"
        /** Permissions of the "Phone" card of the AutoBridge Desktop launcher. */
        const val REQ_PHONE_CARD = 41
        val PHONE_CARD_PERMISSIONS = listOf(
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS,
        )
        /** Groups of the resolution dropdown; WIDE_836 has no row of its own (it is WIDE_976 in passthrough). */
        val RES_STANDARD = listOf(VideoMode.R800, VideoMode.R1024, VideoMode.R720, VideoMode.R1080)
        val RES_WIDE = listOf(VideoMode.WIDE, VideoMode.WIDE_MID, VideoMode.WIDE_HD, VideoMode.WIDE_640, VideoMode.WIDE_2_1, VideoMode.WIDE_976)
        val RES_PORTRAIT = listOf(VideoMode.PORTRAIT_960, VideoMode.PORTRAIT_1152, VideoMode.SQUARE_1080)
        /** Words of the car name not needed in the resolution list: years, engine, hybrid, facelift. */
        val CAR_NAME_NOISE = Regex("""(?i)(19|20)\d\d([–-](19|20)?\d\d)?|\d\.\dT|гибрид|hybrid|дорестайл|рестайлинг|restyling|facelift|pre-facelift""")
    }

    private fun note(text: String, color: Int = R.color.on2): TextView =
        ctx.text(text, 13f, 400, ctx.clr(color)).also { body.addView(it, lp(WRAP, WRAP).margins(ctx, 8, 2, 8, 0)) }

    // --- bridge mode ---

    private fun buildMode() {
        val c = ctx
        fun top() = lp(MATCH, WRAP).margins(c, 0, 10, 0, 0)
        // AutoBridge: one mode (own desktop) - only activation and "Hide from Recents"
        actHost = c.vbox(16).also { body.addView(it, top()) }
        addHideFromRecents()
        refreshMode()
    }

    /** "Hide AutoBridge from Recents" — in both modes (the owner 30.11: relevant for AA too). */
    private fun addHideFromRecents() {
        val c = ctx
        val dex = DexPrefs(c)
        body.addView(ToggleRow(c, c.getString(R.string.bm_hide_recents_title), c.getString(R.string.bm_hide_recents_sub), dex.hideFromRecents) {
            dex.hideFromRecents = it
            AppLog.i("настройка: скрыть из Недавних -> $it")
            host.applyHideFromRecents()
        }.view, lp(MATCH, WRAP).margins(c, 0, 16, 0, 0))
    }

    private fun refreshMode() {
        val c = ctx
        sound?.refreshUsbAudio()
        val box = actHost ?: return
        box.visibility = View.VISIBLE
        if (box.childCount == 0) buildActivation(box)      // the token is created only when the block is first needed
        refreshActBanner()
        refreshPhoneCardPermissions()      // permissions may have been granted in system settings
        phoneActivation?.refresh()
    }

    /** Status banner at the top of "Own launcher": "access lost" is shown as "not activated". */
    private fun refreshActBanner() {
        val c = ctx
        val on = DelegatedDesktopAccess.status(c) == DelegatedDesktopAccess.Status.READY
        if (actBanner?.tag == on) return
        actBanner?.tag = on
        val fg = c.clr(if (on) R.color.ok else R.color.warn)
        actBanner?.background = c.shape(c.clr(if (on) R.color.okc else R.color.warnc), 16)
        actBannerIcon?.setImageResource(if (on) R.drawable.ic_check else R.drawable.ic_alert_circle)
        actBannerIcon?.imageTintList = ColorStateList.valueOf(fg)
        actBannerText?.text = c.getString(if (on) R.string.bm_banner_on else R.string.bm_banner_off)
        actBannerText?.setTextColor(fg)
    }

    /** "Mode" section block for the own launcher: status, launcher choice, call permissions (AutoBridge only), activation. */
    private fun buildActivation(box: LinearLayout) {
        val c = ctx
        val icon = c.icon(R.drawable.ic_alert_circle, 22, c.clr(R.color.warn))
        val label = c.text("", 16f, 600)
        actBannerIcon = icon
        actBannerText = label
        actBanner = c.hbox(12).apply {
            minimumHeight = c.dp(56)
            pad(c, 16, 0, 16, 0)
            addView(icon)
            addView(label, lp(0, WRAP, 1f))
        }.also { box.addView(it, lp(MATCH, WRAP)) }
        refreshActBanner()
        // call log, contacts, calling and answering from the HU screen exist only in our launcher; the row is created before the list: it calls the callback right away
        val permRow = phoneCardRow().also { phoneCardRow = it }
        // the launcher on the HU is always our own (Smart Launcher and other third-party ones removed): the old choice is erased
        DexPrefs(c).desktopComponent = null
        ownLauncherSelected = true
        box.addView(permRow, lp(MATCH, WRAP))
        phoneActivation = PhoneActivationBlock(host).also { box.addView(it.view, lp(MATCH, WRAP)) }
        val dex = DexPrefs(c)
        box.addView(ToggleRow(c, c.getString(R.string.bm_auto_react_title), c.getString(R.string.bm_auto_react_sub), dex.autoReactivate) {
            dex.autoReactivate = it
            AppLog.i("настройка: восстанавливать активацию -> $it")
            // already activated: pin 5555 now, while there is Wi-Fi, rather than wait for the next activation
            if (it && DelegatedDesktopAccess.isReady(c)) VdmHostRestart.pinAfterActivation(c)
        }.view, lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
        refreshPhoneCardPermissions()
    }

    private fun missingPhoneCardPermissions(): List<String> = PHONE_CARD_PERMISSIONS.filter {
        ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
    }

    private fun requestPhoneCardPermissions() {
        val ask = missingPhoneCardPermissions()
        if (ask.isEmpty()) {
            Toast.makeText(ctx, R.string.l_perm_granted, Toast.LENGTH_SHORT).show()
            return
        }
        host.requestPermissions(ask.toTypedArray(), REQ_PHONE_CARD)
    }

    /** The "Calls and contacts" row is needed while AutoBridge is selected and something is not allowed; otherwise it does not exist at all. */
    private fun refreshPhoneCardPermissions() {
        phoneCardRow?.visibility = if (ownLauncherSelected && missingPhoneCardPermissions().isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun phoneCardRow(): View {
        val c = ctx
        return c.hbox(14).apply {
            minimumHeight = c.dp(72)
            pad(c, 16, 12, 12, 12)
            background = c.shape(c.clr(R.color.surf), 16)
            val tile = FrameLayout(c).apply {
                background = c.shape(c.clr(R.color.surf2), 12)
                addView(c.icon(R.drawable.ic_phone, 20, c.clr(R.color.acc)), FrameLayout.LayoutParams(c.dp(20), c.dp(20), Gravity.CENTER))
            }
            addView(tile, c.lpDp(c.dp(40), 40))
            addView(c.vbox(2).apply {
                addView(c.text(c.getString(R.string.l_perm_title), 16f, 500))
                addView(c.text(c.getString(R.string.l_perm_sub), 13f, 400, c.clr(R.color.on2)).apply { lineHeight = c.dp(17) })
            }, lp(0, WRAP, 1f))
            addView(c.primaryButton(c.getString(R.string.l_perm_allow), heightDp = 40, sp = 15f).apply {
                setOnClickListener { requestPhoneCardPermissions() }
            }, c.lpDp(WRAP, 40))
        }
    }

    // --- language and theme ---

    private fun buildAppearance() {
        val c = ctx
        body.addView(c.sectionTitle(c.getString(R.string.lang_title)))
        for ((tag, titleRes) in LANGS) {
            val row = RadioRow(c, c.getString(titleRes), "") { setLang(tag) }
            langRows[tag] = row
            body.addView(row.view, lp(MATCH, WRAP))
        }
        refreshLang()

        body.addView(c.sectionTitle(c.getString(R.string.theme_title)))
        for ((mode, titleRes) in THEMES) {
            val row = RadioRow(c, c.getString(titleRes), "") { setTheme(mode) }
            themeRows[mode] = row
            body.addView(row.view, lp(MATCH, WRAP))
        }
        refreshTheme()
    }

    private fun setLang(tag: String) {
        if (shownLang(ctx) == tag && AppLocale.get(ctx) != AppLocale.SYSTEM) return
        AppLocale.set(ctx, tag)
        refreshLang()
    }

    private fun refreshLang() {
        val cur = shownLang(ctx)
        for ((tag, row) in langRows) row.setSelected(cur == tag)
    }

    private fun setTheme(mode: String) {
        if (AppTheme.get(ctx) == mode) return
        AppTheme.set(ctx, mode)
        refreshTheme()
        host.recreate()      // theme and colors are read when the activity is created
    }

    private fun refreshTheme() {
        val cur = AppTheme.get(ctx)
        for ((mode, row) in themeRows) row.setSelected(cur == mode)
    }

    // --- video ---

    /**
     * "Apps in the car": up to [AppList.MAX] apps on the HU screen. At the top the selected ones in order (arrows, remove),
     * below the installed ones with a toggle. Written to LauncherPrefs.apps - the launcher on the HU changes the row right away.
     */
    /** The "Independent car apps" card (design SpaceNoneAr / SpaceOnEn, ADR 0129). */
    private fun renderSpaceCard(box: LinearLayout, profiles: List<com.autobridge.app.dex.SpaceProbe.Profile>, independent: Int, chosen: Int) {
        val c = ctx
        box.removeAllViews()
        box.visibility = View.VISIBLE
        val found = profiles.isNotEmpty()
        val accent = c.clr(if (found) R.color.ok else R.color.acc)
        fun alpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)
        box.background = c.shape(alpha(accent, 0x10), 22, alpha(accent, 0x4D), 1)
        box.pad(c, 16, 16, 16, 16)
        box.addView(c.hbox(12).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(FrameLayout(c).apply {
                background = c.shape(accent, 20)
                addView(c.icon(R.drawable.ic_layers, 22, c.clr(if (found) R.color.onok else R.color.onpri)),
                    FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER))
            }, lp(c.dp(40), c.dp(40)))
            addView(c.vbox(2).apply {
                addView(c.text(if (found) c.getString(R.string.ca_space_on_title, independent, chosen) else c.getString(R.string.ca_space_none_title), 17f, 700))
                if (found) addView(c.text(c.getString(R.string.ca_space_on_sub, spaceType(profiles.first().type)), 13f, 400, c.clr(R.color.on2)))
            }, lp(0, WRAP, 1f))
        })
        box.addView(c.text(c.getString(if (found) R.string.ca_space_on_text else R.string.ca_space_none_text), 14f, 400).apply { lineHeight = c.dp(22) })
        if (found) return
        box.addView(c.primaryButton(c.getString(R.string.ca_space_create), heightDp = 48, sp = 15f).apply {
            setOnClickListener { openSpaceSetup() }
        }, lp(MATCH, WRAP))
        box.addView(c.text(c.getString(R.string.ca_space_create_note), 12f, 400, c.clr(R.color.on2)))
    }

    private fun spaceType(type: String): String = ctx.getString(when (type) {
        "managed" -> R.string.ca_space_type_managed
        "private" -> R.string.ca_space_type_private
        "clone" -> R.string.ca_space_type_clone
        else -> R.string.ca_space_type_other
    })

    /** Android 15+: the security settings, where Private Space lives; older: Shelter's store page (it creates a work profile). */
    private fun openSpaceSetup() {
        val c = ctx
        AppLog.i("настройка: создать вторую область (SDK ${android.os.Build.VERSION.SDK_INT})")
        val intents = if (android.os.Build.VERSION.SDK_INT >= 35) listOf(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))
        else listOf(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$SHELTER")),
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=$SHELTER")))
        for (i in intents) {
            if (runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }

    private fun buildCarApps() {
        val c = ctx
        val lprefs = com.autobridge.app.launcher.LauncherPrefs(c)
        val max = com.autobridge.app.launcher.AppList.MAX
        // the launcher on the HU listens to LauncherPrefs and moves the panel right away
        var markSide: () -> Unit = {}
        fun setSide(side: com.autobridge.app.launcher.DockSide) {
            lprefs.dockSide = side
            AppLog.i("настройка: док приложений -> $side")
            markSide()
        }
        note(c.getString(R.string.ca_side_note))
        body.addView(c.sectionTitle(c.getString(R.string.ca_side_title)))
        val sideRows = listOf(
            com.autobridge.app.launcher.DockSide.BOTTOM to R.string.ca_side_bottom,
            com.autobridge.app.launcher.DockSide.TOP to R.string.ca_side_top,
            com.autobridge.app.launcher.DockSide.LEFT to R.string.ca_side_left,
            com.autobridge.app.launcher.DockSide.RIGHT to R.string.ca_side_right,
        ).map { (side, title) -> side to RadioRow(c, c.getString(title), "") { setSide(side) } }
        markSide = { for ((side, row) in sideRows) row.setSelected(lprefs.dockSide == side) }
        for ((_, row) in sideRows) body.addView(row.view, lp(MATCH, WRAP))
        markSide()
        // typing in app windows (ADR 0128): the phone's keyboard on the car screen or voice only (ADR 0096)
        body.addView(c.sectionTitle(c.getString(R.string.ca_typing_title)))
        var markTyping: () -> Unit = {}
        fun setTyping(voiceOnly: Boolean) {
            lprefs.voiceOnlyTyping = voiceOnly
            AppLog.i("настройка: ввод в окнах приложений -> ${if (voiceOnly) "только голос" else "клавиатура машины"}")
            markTyping()
        }
        val typingRows = listOf(
            false to RadioRow(c, c.getString(R.string.ca_typing_keyboard), c.getString(R.string.ca_typing_keyboard_sub)) { setTyping(false) },
            true to RadioRow(c, c.getString(R.string.ca_typing_voice), c.getString(R.string.ca_typing_voice_sub)) { setTyping(true) },
        )
        markTyping = { for ((voice, row) in typingRows) row.setSelected(lprefs.voiceOnlyTyping == voice) }
        for ((_, row) in typingRows) body.addView(row.view, lp(MATCH, WRAP))
        markTyping()
        note(c.getString(R.string.ca_typing_note))
        // independent car apps (ADR 0129): a second space on the phone and which chosen apps have a copy there
        val spaceBox = c.vbox(8)
        spaceBox.visibility = View.GONE
        body.addView(spaceBox, lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
        var spaceProfiles: List<com.autobridge.app.dex.SpaceProbe.Profile>? = null
        var spacePkgs = emptySet<String>()
        note(c.getString(R.string.ca_intro, max))
        val chosenTitle = c.sectionTitle("")
        body.addView(chosenTitle)
        val chosenBox = c.vbox(6)
        body.addView(chosenBox, lp(MATCH, WRAP))
        body.addView(c.sectionTitle(c.getString(R.string.ca_installed)))
        val installedBox = c.vbox(6)
        body.addView(installedBox, lp(MATCH, WRAP))
        var labels = emptyMap<String, String>()
        val toggles = LinkedHashMap<String, ToggleRow>()
        fun label(r: com.autobridge.app.launcher.AppRef) = labels[r.key] ?: r.pkg
        fun arrow(text: String, enabled: Boolean, onTap: () -> Unit) = c.text(text, 20f, 600, c.clr(R.color.on)).apply {
            gravity = Gravity.CENTER
            minWidth = c.dp(44)
            minHeight = c.dp(44)
            alpha = if (enabled) 1f else 0.3f
            isEnabled = enabled
            background = c.rippleBg(null, 22)
            setOnClickListener { onTap() }
        }
        lateinit var render: () -> Unit
        fun save(list: List<com.autobridge.app.launcher.AppRef>) {
            lprefs.apps = list
            AppLog.i("настройка: приложения в машине -> ${list.joinToString { it.pkg }}")
            render()
        }
        render = {
            val list = lprefs.apps
            spaceProfiles?.let { renderSpaceCard(spaceBox, it, list.count { r -> r.pkg in spacePkgs }, list.size) }
            chosenTitle.text = c.getString(R.string.ca_on_screen, list.size, max)
            chosenBox.removeAllViews()
            if (list.isEmpty()) chosenBox.addView(c.text(c.getString(R.string.ca_empty), 15f, 400, c.clr(R.color.on2)).apply {
                pad(c, 16, 12, 16, 12)
            })
            list.forEachIndexed { i, ref ->
                chosenBox.addView(c.hbox(4).apply {
                    minimumHeight = c.dp(56)
                    pad(c, 16, 4, 6, 4)
                    background = c.shape(c.clr(R.color.surf), 16)
                    addView(c.text("${i + 1}", 15f, 600, c.clr(R.color.acc)), lp(c.dp(26), WRAP))
                    val independent = ref.pkg in spacePkgs
                    addView(c.vbox(2).apply {
                        addView(c.hbox(8).apply {
                            addView(c.text(label(ref), 16f, 500), lp(WRAP, WRAP))
                            if (independent) addView(c.text(c.getString(R.string.ca_space_badge), 12f, 600, c.clr(R.color.onok)).apply {
                                background = c.shape(c.clr(R.color.ok), 8)
                                pad(c, 8, 2, 8, 2)
                            })
                        })
                        if (!independent && !spaceProfiles.isNullOrEmpty()) addView(c.text(c.getString(R.string.ca_space_missing), 12f, 400, c.clr(R.color.on2)))
                    }, lp(0, WRAP, 1f))
                    addView(arrow("↑", i > 0) { save(com.autobridge.app.launcher.AppList.move(lprefs.apps, ref, -1)) })
                    addView(arrow("↓", i < list.size - 1) { save(com.autobridge.app.launcher.AppList.move(lprefs.apps, ref, 1)) })
                    addView(arrow("✕", true) { save(com.autobridge.app.launcher.AppList.remove(lprefs.apps, ref)) })
                }, lp(MATCH, WRAP))
            }
            for ((key, row) in toggles) row.setChecked(list.any { it.key == key })
        }
        render()
        Thread({
            val pm = c.packageManager
            val found = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo }
                .filter { it.packageName != c.packageName }
                .map { com.autobridge.app.launcher.AppRef(it.packageName, it.name) to it.loadLabel(pm).toString() }
                .distinctBy { it.first.key }
                .sortedBy { it.second.lowercase() }
            val profiles = com.autobridge.app.dex.SpaceProbe.profiles(c)
            val inSpace = com.autobridge.app.dex.SpaceProbe.packagesInProfiles(c)
            Handler(Looper.getMainLooper()).post {
                spaceProfiles = profiles
                spacePkgs = inSpace
                labels = found.associate { it.first.key to it.second }
                installedBox.removeAllViews()
                toggles.clear()
                for ((ref, name) in found) {
                    lateinit var row: ToggleRow
                    row = ToggleRow(c, name, null, lprefs.apps.any { it.key == ref.key }, minHeightDp = 56) { on ->
                        val list = lprefs.apps
                        if (on && com.autobridge.app.launcher.AppList.full(list)) {
                            row.setChecked(false)
                            Toast.makeText(c, c.getString(R.string.ca_full, max), Toast.LENGTH_SHORT).show()
                            return@ToggleRow
                        }
                        save(if (on) com.autobridge.app.launcher.AppList.add(list, ref) else com.autobridge.app.launcher.AppList.remove(list, ref))
                    }
                    toggles[ref.key] = row
                    installedBox.addView(row.view, lp(MATCH, WRAP))
                }
                render()
            }
        }, "car-apps").apply { isDaemon = true; start() }
    }

    private fun buildVideo() {
        val c = ctx

        body.addView(c.sectionTitle(c.getString(R.string.set_video_range_title)))
        val rangeSeg = Segmented(c, listOf(
            c.getString(R.string.set_video_range_auto),
            c.getString(R.string.set_video_range_limited),
            c.getString(R.string.set_video_range_full),
        ), 15f) { setVideoRangeMode(VideoRangeMode.entries[it]) }
        videoRangeSeg = rangeSeg
        body.addView(rangeSeg.view, lp(MATCH, WRAP))
        note(c.getString(R.string.set_video_range_note))
        refreshVideoRange()

        body.addView(c.sectionTitle(c.getString(R.string.set_resolution)))
        customResNote = note("").apply { visibility = View.GONE }
        body.addView(resolutionField(), lp(MATCH, WRAP))
        note(c.getString(R.string.set_apply_next))

        run {
            body.addView(c.sectionTitle(c.getString(R.string.set_desktop_fps_title)))
            val dFps = FpsSetting.values().filter { it != FpsSetting.FPS60 }
            val dSeg = Segmented(c, dFps.map { c.getString(it.titleRes) }, 15f) { setDesktopFps(dFps[it]) }
            desktopFpsSeg = dSeg
            body.addView(dSeg.view, lp(MATCH, WRAP))
            desktopFpsNote = note("")
            note(c.getString(R.string.set_desktop_fps_note))
            refreshDesktopFps()
        }

        refreshVideoMode()
    }

    private fun setVideoMode(m: VideoMode) {
        if (blocked(m)) return      // crop: transcoding or SPS crop (h529)
        aa.videoMode = m
        refreshVideoMode()
    }

    /** The mode is unavailable without transcoding: in passthrough it would collapse to 1280×720 (a crop with scaling cannot be done with an SPS crop). */
    private fun blocked(m: VideoMode): Boolean = m != VideoMode.R720 && m.effective(aa.transcode) == VideoMode.R720

    /** The list row that shows the mode: WIDE_836 is not shown separately, it is WIDE_976 in passthrough. */
    private fun rowOf(m: VideoMode): VideoMode = if (m == VideoMode.WIDE_836) VideoMode.WIDE_976 else m

    /** Row resolution: in passthrough WIDE_976 shows 1920×836; an unavailable row - its own, not 1280×720. */
    private fun rowLabel(m: VideoMode): String = (if (blocked(m)) m else m.effective(aa.transcode)).outLabel

    private fun ratioOf(m: VideoMode): String = when (m) {
        VideoMode.R800 -> "5:3"
        VideoMode.R1024 -> "17:10"
        VideoMode.R720, VideoMode.R1080 -> "16:9"
        VideoMode.WIDE, VideoMode.WIDE_MID, VideoMode.WIDE_HD -> "8:3"
        VideoMode.WIDE_640 -> "3:1"
        VideoMode.WIDE_2_1 -> "2:1"
        VideoMode.WIDE_976, VideoMode.WIDE_836 -> ctx.getString(R.string.set_res_ratio_wide_976)
        VideoMode.PORTRAIT_960 -> "3:4"
        VideoMode.PORTRAIT_1152 -> "5:6"
        VideoMode.SQUARE_1080 -> "1:1"
    }

    /**
     * Cars from "My car" with this mode: "Honda CR-V…, Vezel… · Volkswagen Bora…, Golf…" (brand - the first word of the name).
     * The default mode (1280×720) is set for all cars without a special screen, they are not listed. null = no cars.
     */
    private fun carsFor(m: VideoMode): String? {
        if (m == VideoMode.DEFAULT) return null
        val names = CarPreset.values().filter { it.settings.videoMode == m }.map { shortCarName(ctx.getString(it.titleRes)) }
        if (names.isEmpty()) return null
        return names.distinct().joinToString(", ")
    }

    /** Make and model without years, generations, facelifts and engine: "Honda CR-V, 6th generation, pre-facelift" -> "Honda CR-V". */
    private fun shortCarName(title: String): String =
        title.substringBefore(',').substringBefore('(')
            .split(' ').filter { it.isNotEmpty() && !CAR_NAME_NOISE.matches(it) }
            .joinToString(" ")
            .replaceFirst("Volkswagen ", "VW ")

    /** Mode label: the cars it is set for, otherwise a short description. */
    private fun subOf(m: VideoMode): String = carsFor(m) ?: ctx.getString(m.subRes)

    /** "Video resolution" field: current resolution, aspect ratio, cars; on tap - a dropdown list under the field. */
    private fun resolutionField(): View {
        val c = ctx
        val value = c.text("", 20f, 600)
        val ratio = c.text("", 12f, 600, c.clr(R.color.on2)).apply {
            background = c.shape(0, 8, c.clr(R.color.line), 1)
            pad(c, 6, 2, 6, 2)
        }
        val sub = c.text("", 14f, 400, c.clr(R.color.on2)).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val chevron = c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2))
        resValue = value
        resRatio = ratio
        resSub = sub
        resChevron = chevron
        val field = c.hbox(12).apply {
            minimumHeight = c.dp(76)
            pad(c, 16, 12, 14, 12)
            isClickable = true
            isFocusable = true
            contentDescription = c.getString(R.string.set_res_pick)
            addView(c.vbox(4).apply {
                addView(c.hbox(8).apply {
                    addView(value)
                    addView(ratio)
                }, lp(WRAP, WRAP))
                addView(sub, lp(MATCH, WRAP))
            }, lp(0, WRAP, 1f))
            addView(chevron)
            setOnClickListener { showResPopup() }
        }
        resField = field
        setResFieldOpen(false)
        return field
    }

    /** Open list: pri border and chevron up. */
    private fun setResFieldOpen(open: Boolean) = setFieldOpen(resField, resChevron, open)

    private fun setFieldOpen(field: View?, chevron: View?, open: Boolean) {
        val c = ctx
        field?.background = c.rippleBg(c.shape(c.clr(R.color.surf), 20, if (open) c.clr(R.color.pri) else 0, 1.5f), 20)
        chevron?.rotation = c.chevronRotation(open)
    }

    /** Resolution dropdown under the field, as wide as the field; scrolls if it does not fit in height. */
    private fun showResPopup() {
        val anchor = resField ?: return
        if (resPopup != null) return
        val c = ctx
        val selected = rowOf(aa.videoMode.effective(aa.transcode))
        val list = c.vbox().apply { pad(c, 0, 4, 0, 8) }
        for ((titleRes, modes) in listOf(
            R.string.set_res_group_standard to RES_STANDARD, R.string.set_res_group_wide to RES_WIDE, R.string.set_res_group_portrait to RES_PORTRAIT,
        )) {
            list.addView(c.text(c.getString(titleRes).uppercase(), 12f, 600, c.clr(R.color.acc)).apply {
                letterSpacing = 0.06f
                pad(c, 16, 12, 16, 6)
            }, lp(MATCH, WRAP))
            for (m in modes) list.addView(resRow(m, m == selected), lp(MATCH, WRAP).margins(c, 6, 0, 6, 0))
        }
        resPopup = openDropdown(anchor, resChevron, list) { resPopup = null }
    }

    /**
     * Dropdown under the field as wide as the field: pri border and chevron up while open; scrolls if it does not fit in height.
     * Shared by "Video resolution", "Music sample rate" and "Car make".
     */
    private fun openDropdown(anchor: View, chevron: View?, list: View, onClosed: () -> Unit): PopupWindow {
        val c = ctx
        val content = c.vbox().apply {
            background = c.shape(c.clr(R.color.surf2), 16)
            clipToOutline = true
            addView(ScrollView(c).apply { addView(list) }, lp(MATCH, 0, 1f))
        }
        // height: the whole list or the space under the field (at least 280 dp: then PopupWindow scrolls the screen to the field itself)
        content.measure(View.MeasureSpec.makeMeasureSpec(anchor.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val frame = Rect()
        anchor.getWindowVisibleDisplayFrame(frame)
        val gap = c.dp(6)
        val below = frame.bottom - (loc[1] + anchor.height) - gap - c.dp(8)
        val height = minOf(content.measuredHeight, maxOf(below, c.dp(280)))
        val pw = PopupWindow(content, anchor.width, height, true).apply {
            setBackgroundDrawable(c.shape(c.clr(R.color.surf2), 16))
            elevation = c.dp(8).toFloat()
            isOutsideTouchable = true
            setOnDismissListener {
                onClosed()
                setFieldOpen(anchor, chevron, false)
            }
        }
        setFieldOpen(anchor, chevron, true)
        pw.showAsDropDown(anchor, 0, gap)
        return pw
    }

    /** List row: resolution and aspect ratio on the left, cars or a description on the right; unavailable in the mode - dimmed and not tappable. */
    private fun resRow(m: VideoMode, selected: Boolean): View {
        val c = ctx
        val blocked = blocked(m)
        val fg = c.clr(if (selected) R.color.onpric else R.color.on)
        val fg2 = c.clr(if (selected) R.color.onpric else R.color.on2)
        return c.hbox(12).apply {
            minimumHeight = c.dp(56)
            pad(c, 10, 8, 10, 8)
            background = c.rippleBg(if (selected) c.shape(c.clr(R.color.pric), 12) else null, 12)
            alpha = if (blocked) 0.45f else 1f
            isClickable = true
            // screen silhouette in the mode's aspect ratio, the ratio as a number below it
            val label = rowLabel(m)
            val (w, h) = label.split('×').map { it.trim().toIntOrNull() ?: 1 }.let { it[0] to it.getOrElse(1) { 1 } }
            addView(c.vbox(3).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(View(c).apply { background = c.shape(0, 3, fg2, 1.5f) },
                    LinearLayout.LayoutParams(c.dp(36), c.dp(36f * h / w)))
                addView(c.text(ratioOf(m), 10f, 400, fg2).apply { gravity = Gravity.CENTER_HORIZONTAL }, lp(MATCH, WRAP))
            }, LinearLayout.LayoutParams(c.dp(40), WRAP).apply { gravity = Gravity.CENTER_VERTICAL })
            addView(c.vbox(2).apply {
                addView(c.text(label, 16f, 600, fg))
                addView(c.text(if (blocked) c.getString(R.string.set_needs_transcode) else subOf(m), 13f, 400, fg2).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
            }, lp(0, WRAP, 1f))
            if (selected) addView(c.icon(R.drawable.ic_check, 20, fg))
            setOnClickListener {
                if (blocked) return@setOnClickListener
                resPopup?.dismiss()
                setVideoMode(m)
            }
        }
    }

    /** The field shows the mode that will actually apply (without transcoding an unavailable one is 1280×720, the choice stays in prefs). */
    private fun refreshVideoMode() {
        val shown = aa.videoMode.effective(aa.transcode)
        val row = rowOf(shown)
        // the custom resolution from the developer section overrides the choice (without transcoding it falls to R720 by itself)
        val custom = aa.videoGeometry.effective(aa.transcode) as? CustomVideoMode
        customResNote?.apply {
            visibility = if (custom != null) View.VISIBLE else View.GONE
            if (custom != null) text = ctx.getString(R.string.set_custom_res_active, custom.outLabel, ctx.getString(R.string.dev_title))
        }
        resValue?.text = shown.outLabel
        resRatio?.text = ratioOf(row)
        resSub?.text = subOf(row)
        resField?.alpha = if (custom != null) 0.6f else 1f
    }

    private fun setDesktopFps(f: FpsSetting) {
        DexPrefs(ctx).desktopFps = f
        refreshDesktopFps()
    }

    private fun setVideoRangeMode(mode: VideoRangeMode) {
        DexPrefs(ctx).videoRangeMode = mode
        refreshVideoRange()
    }

    private fun refreshVideoRange() {
        videoRangeSeg?.setSelected(DexPrefs(ctx).videoRangeMode.ordinal)
    }

    private fun refreshDesktopFps() {
        val cur = DexPrefs(ctx).desktopFps
        val options = FpsSetting.values().filter { it != FpsSetting.FPS60 }
        desktopFpsSeg?.setSelected(options.indexOf(cur).coerceAtLeast(0))
        desktopFpsNote?.text = ctx.getString(cur.subRes)
    }

    /**
     * Dropdown field: value and chevron, on tap a list under the field as wide as the field (the selected row is marked, as in
     * video resolution). Shared by "Music sample rate" and "Car make".
     */
    internal inner class PickField(
        desc: String,
        private val labels: () -> List<String>,
        private val selected: () -> Int,
        private val onPick: (Int) -> Unit,
    ) {
        private val c = ctx
        val value = c.text("", 17f, 500)
        private val chevron = c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2))
        private var popup: PopupWindow? = null
        val view: LinearLayout = c.hbox(12).apply {
            minimumHeight = c.dp(60)
            pad(c, 16, 12, 14, 12)
            isClickable = true
            isFocusable = true
            contentDescription = desc
            addView(value, lp(0, WRAP, 1f))
            addView(chevron)
            setOnClickListener { show() }
        }

        init {
            setFieldOpen(view, chevron, false)
        }

        fun dismiss() {
            popup?.dismiss()
        }

        private fun show() {
            if (popup != null) return
            val list = c.vbox().apply { pad(c, 6, 6, 6, 6) }
            val sel = selected()
            for ((i, label) in labels().withIndex()) {
                val on = i == sel
                val fg = c.clr(if (on) R.color.onpric else R.color.on)
                list.addView(c.hbox(12).apply {
                    minimumHeight = c.dp(56)
                    pad(c, 10, 8, 10, 8)
                    background = c.rippleBg(if (on) c.shape(c.clr(R.color.pric), 12) else null, 12)
                    isClickable = true
                    addView(c.text(label, 16f, 600, fg), lp(0, WRAP, 1f))
                    if (on) addView(c.icon(R.drawable.ic_check, 20, fg))
                    setOnClickListener {
                        popup?.dismiss()
                        onPick(i)
                    }
                }, lp(MATCH, WRAP))
            }
            popup = openDropdown(view, chevron, list) { popup = null }
        }
    }


    // --- updates ---

    /**
     * Updates: checked automatically (on app open every 6 h, and on opening this section). One status line —
     * «You have the latest version», checking/downloading progress or the error — and «Download update» only when
     * GitHub has a newer release. No toggle, no manual check button.
     */
    private fun updateCard(): View {
        val c = ctx
        val card = c.vbox().apply { background = c.shape(c.clr(R.color.surf), 20) }
        val row = c.hbox(12).apply { pad(c, 16, 10, 12, 10); minimumHeight = c.dp(64) }
        val status = c.text("", 15f, 500, c.clr(R.color.on2))
        val button = c.text(c.getString(R.string.upd_btn_update_now), 15f, 600, c.clr(R.color.acc)).apply {
            gravity = Gravity.CENTER
            pad(c, 14, 0, 14, 0)
            background = c.rippleBg(null, 20)
            isClickable = true
            setOnClickListener { Updater.start(host, confirm = false) }
        }
        updStatus = status
        updButton = button
        row.addView(status, lp(0, WRAP, 1f))
        row.addView(button, c.lpDp(WRAP, 44))
        card.addView(row, lp(MATCH, WRAP))
        Updater.checkOnOpen(c)
        refreshUpdate()
        return card
    }

    private fun refreshUpdate() {
        val status = updStatus ?: return
        val button = updButton ?: return
        val c = ctx
        val (text, color) = c.updateStatus()
        if (status.text.toString() != text) status.text = text
        status.setTextColor(c.clr(color))
        button.visibility = if (Updater.step == Updater.Step.IDLE && Updater.available(c) != null) View.VISIBLE else View.GONE
    }
}
