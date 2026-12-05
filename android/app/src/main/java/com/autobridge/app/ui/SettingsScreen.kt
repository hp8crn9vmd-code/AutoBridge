package com.autobridge.app.ui

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.autobridge.app.AppLocale
import com.autobridge.app.AppLog
import com.autobridge.app.AppTheme
import com.autobridge.app.BridgeService
import com.autobridge.app.BuildConfig
import com.autobridge.app.CarLifeState
import com.autobridge.app.MainActivity
import com.autobridge.app.R
import com.autobridge.app.aa.AaDensity
import com.autobridge.app.aa.AaPrefs
import com.autobridge.app.aa.CAR_MAKES
import com.autobridge.app.aa.CallStateSource
import com.autobridge.app.aa.CarPreset
import com.autobridge.app.aa.CustomVideoMode
import com.autobridge.app.aa.EQ_BAND_MAX
import com.autobridge.app.aa.EQ_BAND_MIN
import com.autobridge.app.aa.EQ_FREQS
import com.autobridge.app.aa.EQ_PREAMP_MAX
import com.autobridge.app.aa.EQ_PREAMP_MIN
import com.autobridge.app.aa.EqPreset
import com.autobridge.app.aa.EqSettings
import com.autobridge.app.aa.FpsSetting
import com.autobridge.app.aa.MicMode
import com.autobridge.app.aa.MusicRate
import com.autobridge.app.aa.NavChannel
import com.autobridge.app.aa.VideoMode
import com.autobridge.app.desktop.DesktopAppCatalog
import com.autobridge.app.dex.DelegatedDesktopAccess
import com.autobridge.app.dex.DesktopAudioAccess
import com.autobridge.app.dex.DexPrefs
import com.autobridge.app.dex.VdmHostRestart
import com.autobridge.app.dex.VideoRangeMode
import com.autobridge.app.diag.DiagActions
import com.autobridge.app.link.bt.CarBtState
import com.autobridge.app.link.box.BoxFlasher
import com.autobridge.app.link.car.CarNetwork
import com.autobridge.app.link.car.CarPairing
import com.autobridge.app.link.car.CarProfile
import com.autobridge.app.link.car.CarWifi
import com.autobridge.app.link.car.WlDot
import com.autobridge.app.link.car.WlKind
import com.autobridge.app.link.car.WlMain
import com.autobridge.app.link.car.WlMode
import com.autobridge.app.link.car.WlModePrefs
import com.autobridge.app.link.car.WlScreen
import com.autobridge.app.link.car.WlScreenLogic
import com.autobridge.app.link.car.WlSecondary
import com.autobridge.app.link.car.WlStage
import com.autobridge.app.link.car.WlStep
import com.autobridge.app.link.car.WlStepState
import com.autobridge.app.link.car.WlTitle
import com.autobridge.app.link.diag.NetProbe
import com.autobridge.app.link.wifi.HotspotDetect
import com.autobridge.app.update.UpdatePrefs
import com.autobridge.app.update.Updater
import java.text.NumberFormat
import java.util.Locale

/** Шапка «назад + заголовок» и прокручиваемое тело. */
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

/** Разделы настроек: на главном экране по строке на каждый, внутри — свой экран (SettingsSectionScreen). */
enum class SettingsSection(val key: String, val titleRes: Int, val iconRes: Int) {
    /** Активация рабочего стола (режим один - свой лаунчер AutoBridge, выбирать нечего): ключ «mode» остался прежним. */
    MODE("mode", R.string.bm_title, R.drawable.ic_plug),

    /** Шесть приложений на экране машины: выбор и порядок (LauncherPrefs.apps, лаунчер подхватывает сразу). */
    CAR_APPS("car_apps", R.string.ca_title, R.drawable.ic_apps),
    APPEARANCE("appearance", R.string.set_sec_appearance, R.drawable.ic_palette),
    VIDEO("video", R.string.set_video, R.drawable.ic_video),
    SOUND("sound", R.string.set_sec_sound, R.drawable.ic_mic),

    /** Эквалайзер: вход из «Звук и микрофон», на главном экране своей строки нет. */
    EQ("eq", R.string.eq_title, R.drawable.ic_equalizer),

    /** Беспровод: только в сборке с BuildConfig.WIRELESS_BETA. */
    WIRELESS("wireless", R.string.wl_title, R.drawable.ic_wifi),
    UPDATES("updates", R.string.upd_title, R.drawable.ic_download);

    companion object {
        /** Разделы этой сборки: без беты беспровода его нет ни в меню, ни по ключу; без обновлений - их раздела. */
        fun shown(): List<SettingsSection> = values().filter {
            (it != WIRELESS || BuildConfig.WIRELESS_BETA) && (it != UPDATES || Updater.ENABLED)
        }

        fun byKey(key: String?): SettingsSection? = shown().firstOrNull { it.key == key }

        /** Строки главного экрана настроек: подразделы (EQ) открываются из своих разделов. */
        fun menu(): List<SettingsSection> = shown().filter { it != EQ }
    }
}

/** Два языка: английский и арабский. «Как в системе» сводится к одному из них ([shownLang]). */
private val LANGS = listOf(
    "en" to R.string.lang_en,
    "ar" to R.string.lang_ar,
)

/** Выбранный язык для отметки: явный выбор или язык системы (арабский - арабский, любой другой - английский). */
private fun shownLang(c: Context): String = AppLocale.get(c).takeIf { it != AppLocale.SYSTEM }
    ?: if (android.content.res.Resources.getSystem().configuration.locales[0].language == "ar") "ar" else "en"

private val THEMES = listOf(
    AppTheme.SYSTEM to R.string.theme_system,
    AppTheme.LIGHT to R.string.theme_light,
    AppTheme.MEDIUM to R.string.theme_medium,
    AppTheme.DARK to R.string.theme_dark,
)

private val MICS = listOf(
    Triple(MicMode.CAR, R.string.mic_car_title, R.string.mic_car_sub),
    Triple(MicMode.PHONE, R.string.mic_phone_title, R.string.mic_phone_sub),
    Triple(MicMode.AUTO, R.string.mic_auto_title, R.string.mic_auto_sub),
)

private val EQ_PRESETS = listOf(
    EqPreset.FLAT to R.string.eq_preset_flat,
    EqPreset.BASS to R.string.eq_preset_bass,
    EqPreset.VOCAL to R.string.eq_preset_vocal,
    EqPreset.ROCK to R.string.eq_preset_rock,
    EqPreset.ELECTRONIC to R.string.eq_preset_electronic,
    EqPreset.CUSTOM to R.string.eq_preset_custom,
)

private fun Context.eqPresetName(p: EqPreset): String = getString(EQ_PRESETS.first { it.first == p }.second)

/** Состояние активации рабочего стола с ПК: подпись и цвет. Дёшево (проверка четырёх разрешений), годится для тикера. */
private fun Context.desktopActivation(): Pair<String, Int> = when (DelegatedDesktopAccess.status(this)) {
    DelegatedDesktopAccess.Status.READY -> getString(R.string.bm_act_on) to R.color.ok
    DelegatedDesktopAccess.Status.PERMISSION_LOST -> getString(R.string.bm_act_lost) to R.color.warn
    DelegatedDesktopAccess.Status.INACTIVE -> getString(R.string.bm_act_off) to R.color.warn
}

private fun Context.micMissing(aa: AaPrefs): Boolean =
    aa.micMode != MicMode.CAR && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED

/** Строка состояния обновлений и её цвет: одна и та же на главном экране и в разделе «Обновления». */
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

/** Главный экран настроек: разделы с текущими значениями, помощь, версия. */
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
        body.addView(supportButton(), LinearLayout.LayoutParams(WRAP, c.dp(44)).margins(c, 0, 12, 0, 8).apply { gravity = Gravity.CENTER_HORIZONTAL })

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

    /** Подписи под разделами: текущие значения, а при проблеме — её описание цветом предупреждения. */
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
                WlModePrefs(c).mode == WlMode.BOX -> dev      // запомненное устройство - бокс, «Машина:» тут неправда
                else -> c.getString(R.string.wl_car_line, dev)
            }
            set(SettingsSection.WIRELESS, listOfNotNull(CarLifeState.wireless ?: c.getString(R.string.wl_off), carText).joinToString(" · "))
        }
    }

    /**
     * «Поддержать Егора»: контурная пилюля под версией, открывает страницу поддержки на сайте
     * (реквизиты там, в приложении их нет). URL по языку: ru — СБП на /headswap/support/,
     * остальные — PayPal на /headswap/en/#donate (R.string.set_support_url).
     */
    private fun supportButton(): View {
        val c = ctx
        val fg = c.clr(R.color.acc)
        return c.hbox(8).apply {
            gravity = Gravity.CENTER
            pad(c, 18, 0, 18, 0)
            background = c.rippleBg(c.shape(0, 22, fg, 1.5f), 22)
            isClickable = true
            isFocusable = true
            addView(c.icon(R.drawable.ic_heart, 18, fg))
            addView(c.text(c.getString(R.string.set_support), 15f, 600, fg))
            setOnClickListener {
                try {
                    c.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(c.getString(R.string.set_support_url))))
                } catch (e: Exception) {
                    AppLog.e("поддержка: браузер не открылся: ${e.message}")
                }
            }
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

/** Переключатель из нескольких кнопок в рамке; выбранная залита pric и помечена «✓». */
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

    /** Недоступный переключатель затемнён, нажатия не проходят (клик висит на каждой кнопке, не на рамке). */
    fun setEnabled(on: Boolean) {
        view.alpha = if (on) 1f else 0.45f
        for (b in buttons) {
            b.isEnabled = on
            b.isClickable = on
        }
    }
}

/** Один раздел настроек (язык и тема, видео, звук, ГУ, обновления). */
class SettingsSectionScreen(host: MainActivity, val section: SettingsSection) : Screen(host) {
    private val aa = AaPrefs(ctx)
    private val langRows = LinkedHashMap<String, RadioRow>()
    private val themeRows = LinkedHashMap<String, RadioRow>()
    private val micRows = HashMap<MicMode, RadioRow>()
    private var musicPick: PickField? = null
    private val navChannelRows = LinkedHashMap<NavChannel, RadioRow>()
    private var makePick: PickField? = null
    private var actHost: LinearLayout? = null
    /** Приложения для просмотра видео: видны в режиме Android Auto. */
    private var aaBox: LinearLayout? = null
    /** Плашка статуса активации сверху режима «Свой лаунчер». */
    private var actBanner: View? = null
    private var actBannerIcon: ImageView? = null
    private var actBannerText: TextView? = null
    /** Строка «Звонки и контакты»: видна, если выбран AutoBridge и не всё разрешено. */
    private var phoneCardRow: View? = null
    private var ownLauncherSelected = true
    private var phoneActivation: PhoneActivationBlock? = null
    private var transcodeSeg: Segmented? = null
    private var transcodeDesc: View? = null
    private var directDesc: View? = null
    private var customResNote: TextView? = null
    private var resField: LinearLayout? = null
    private var resValue: TextView? = null
    private var resRatio: TextView? = null
    private var resSub: TextView? = null
    private var resChevron: ImageView? = null
    private var resPopup: PopupWindow? = null
    private var fpsSeg: Segmented? = null
    private var desktopFpsSeg: Segmented? = null
    private var desktopFpsNote: TextView? = null
    private var videoRangeSeg: Segmented? = null
    private var densityValue: TextView? = null
    private var densitySub: TextView? = null
    private var densityMinus: View? = null
    private var densityPlus: View? = null
    private var densityAuto: TextView? = null
    private var fpsNote: TextView? = null
    private var micNote: TextView? = null
    private val eqPresetBtns = ArrayList<Pair<TextView, EqPreset>>()
    private val eqBars = ArrayList<SeekBar>()
    private val eqValues = ArrayList<TextView>()
    private var eqPreBar: SeekBar? = null
    private var eqPreValue: TextView? = null
    private var eqUsbNote: TextView? = null
    private var eqEntrySub: TextView? = null
    private var eqEntryRow: View? = null
    /** Карточка приложений для видео: пересобирается при каждом возврате на экран (после браузера и установщика). */
    private var appsHost: LinearLayout? = null
    private var updStatus: TextView? = null
    private var updButton: TextView? = null
    private var callsRow: ToggleRow? = null
    private var callsAwaitingPermission = false
    /** Раздел «По воздуху» (этап 3 плана, ADR 0104): только у SettingsSection.WIRELESS. */
    private val wireless: WirelessSettings? = if (section == SettingsSection.WIRELESS) WirelessSettings(host) else null
    private val body: LinearLayout = ctx.vbox(6).apply { pad(ctx, 16, 4, 16, 16) }
    override val view: View

    init {
        when (section) {
            SettingsSection.MODE -> buildMode()
            SettingsSection.CAR_APPS -> buildCarApps()
            SettingsSection.APPEARANCE -> buildAppearance()
            SettingsSection.VIDEO -> buildVideo()
            SettingsSection.SOUND -> buildSound()
            SettingsSection.EQ -> buildEq()
            SettingsSection.UPDATES -> body.addView(updateCard(), lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
            SettingsSection.WIRELESS -> body.addView(wireless!!.card(), lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
        }
        view = scaffold(ctx, ctx.getString(section.titleRes), { host.back() }, body)
    }

    override fun onShow() {
        if (section == SettingsSection.MODE) refreshMode()      // активацию могли выполнить, пока экран был закрыт
        if (section == SettingsSection.VIDEO) refreshVideoMode()      // своё разрешение могли поменять в разделе для разработчиков
        refreshMic()
        refreshEq()
        refreshEqEntry()
        refreshApps()
        refreshUpdate()
        wireless?.refresh()
        if (aaBox?.visibility == View.VISIBLE) maybeShowAppsWarning()
    }

    override fun onHide() {
        resPopup?.dismiss()
        musicPick?.dismiss()
        makePick?.dismiss()
        wireless?.onHide()
    }

    override fun tick() {
        if (section == SettingsSection.MODE) refreshMode()
        refreshUpdate()
        wireless?.refresh()
    }

    override fun onPermissionResult() {
        refreshMic()
        refreshPhoneCardPermissions()
        phoneActivation?.onPermissionResult()
        onCallsPermissionResult()
        wireless?.onPermissionResult()
    }

    override fun onActivityResultDone() { wireless?.refresh() }

    /** Раздел «По воздуху»: перестраивается, только когда меняется то, что на нём нарисовано ([WlView]), иначе поля ввода теряют фокус. */

    private companion object {
        /** READ_PHONE_STATE при включении «Сообщать ГУ о звонках»; тот же код, что MainActivity.REQ_PHONE_STATE (лог результата). */
        const val REQ_PHONE_STATE = 40
        /** Разрешения карточки «Телефон» лаунчера AutoBridge Desktop. */
        const val REQ_PHONE_CARD = 41
        val PHONE_CARD_PERMISSIONS = listOf(
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS,
        )
        /** Группы выпадающего списка разрешений; WIDE_836 отдельной строкой нет (это WIDE_976 в passthrough). */
        val RES_STANDARD = listOf(VideoMode.R800, VideoMode.R1024, VideoMode.R720, VideoMode.R1080)
        val RES_WIDE = listOf(VideoMode.WIDE, VideoMode.WIDE_MID, VideoMode.WIDE_HD, VideoMode.WIDE_640, VideoMode.WIDE_2_1, VideoMode.WIDE_976)
        val RES_PORTRAIT = listOf(VideoMode.PORTRAIT_960, VideoMode.PORTRAIT_1152)
        /** Слова названия машины, которые в списке разрешений не нужны: годы, двигатель, гибрид, рестайлинг. */
        val CAR_NAME_NOISE = Regex("""(?i)(19|20)\d\d([–-](19|20)?\d\d)?|\d\.\dT|гибрид|hybrid|дорестайл|рестайлинг|restyling|facelift|pre-facelift""")
    }

    private fun note(text: String, color: Int = R.color.on2): TextView =
        ctx.text(text, 13f, 400, ctx.clr(color)).also { body.addView(it, lp(WRAP, WRAP).margins(ctx, 8, 2, 8, 0)) }

    // --- режим моста ---

    private fun buildMode() {
        val c = ctx
        fun top() = lp(MATCH, WRAP).margins(c, 0, 10, 0, 0)
        // AutoBridge: режим один (свой рабочий стол) - только активация и «Скрыть из Недавних»
        actHost = c.vbox(16).also { body.addView(it, top()) }
        addHideFromRecents()
        refreshMode()
    }

    /** «Скрыть AutoBridge из Недавних» — в обоих режимах (Егор 30.11: для AA тоже актуально). */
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
        refreshUsbAudio()
        val box = actHost ?: return
        box.visibility = View.VISIBLE
        if (box.childCount == 0) buildActivation(box)      // токен создаётся только когда блок впервые понадобился
        refreshActBanner()
        refreshPhoneCardPermissions()      // разрешения могли выдать в системных настройках
        phoneActivation?.refresh()
    }

    /** Плашка статуса сверху «Своего лаунчера»: «доступ потерян» показываем как «не активирован». */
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

    /** Блок раздела «Режим» для своего лаунчера: статус, выбор лаунчера, разрешения звонков (только у AutoBridge), активация. */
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
        // журнал вызовов, контакты, звонок и ответ с экрана ГУ есть только у нашего лаунчера; строку создаём до списка: он зовёт колбэк сразу
        val permRow = phoneCardRow().also { phoneCardRow = it }
        // лаунчер на ГУ всегда свой (Smart Launcher и другие чужие убраны): прежний выбор стираем
        DexPrefs(c).desktopComponent = null
        ownLauncherSelected = true
        box.addView(permRow, lp(MATCH, WRAP))
        phoneActivation = PhoneActivationBlock(host).also { box.addView(it.view, lp(MATCH, WRAP)) }
        val dex = DexPrefs(c)
        box.addView(ToggleRow(c, c.getString(R.string.bm_auto_react_title), c.getString(R.string.bm_auto_react_sub), dex.autoReactivate) {
            dex.autoReactivate = it
            AppLog.i("настройка: восстанавливать активацию -> $it")
            // уже активирован: закрепить 5555 сейчас, пока есть Wi-Fi, а не ждать следующей активации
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

    /** Строка «Звонки и контакты» нужна, пока выбран AutoBridge и что-то не разрешено; иначе её нет совсем. */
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

    // --- язык и тема ---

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
        if (AppLocale.needsRecreate) host.recreate()      // на 33+ activity пересоздаёт система
    }

    private fun refreshLang() {
        val cur = shownLang(ctx)
        for ((tag, row) in langRows) row.setSelected(cur == tag)
    }

    private fun setTheme(mode: String) {
        if (AppTheme.get(ctx) == mode) return
        AppTheme.set(ctx, mode)
        refreshTheme()
        host.recreate()      // тема и цвета читаются при создании activity
    }

    private fun refreshTheme() {
        val cur = AppTheme.get(ctx)
        for ((mode, row) in themeRows) row.setSelected(cur == mode)
    }

    // --- видео ---

    /**
     * «Приложения в машине»: до [AppList.MAX] приложений на экране ГУ. Сверху выбранные по порядку (стрелки, убрать),
     * ниже установленные с переключателем. Пишем в LauncherPrefs.apps - лаунчер на ГУ меняет ряд сразу.
     */
    private fun buildCarApps() {
        val c = ctx
        val lprefs = com.autobridge.app.launcher.LauncherPrefs(c)
        val max = com.autobridge.app.launcher.AppList.MAX
        // лаунчер на ГУ слушает LauncherPrefs и переносит панель сразу
        var markSide: () -> Unit = {}
        fun setSide(right: Boolean) {
            lprefs.sidebarRight = right
            AppLog.i("настройка: панель приложений -> ${if (right) "справа" else "слева"}")
            markSide()
        }
        note(c.getString(R.string.ca_side_note))
        body.addView(c.sectionTitle(c.getString(R.string.ca_side_title)))
        val sideRows = listOf(false to R.string.ca_side_left, true to R.string.ca_side_right).map { (right, title) ->
            right to RadioRow(c, c.getString(title), "") { setSide(right) }
        }
        markSide = { for ((right, row) in sideRows) row.setSelected(lprefs.sidebarRight == right) }
        for ((_, row) in sideRows) body.addView(row.view, lp(MATCH, WRAP))
        markSide()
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
                    addView(c.text(label(ref), 16f, 500), lp(0, WRAP, 1f))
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
                .map { com.autobridge.app.launcher.AppRef(it.packageName, it.name) to (it.loadLabel(pm)?.toString() ?: it.packageName) }
                .distinctBy { it.first.key }
                .sortedBy { it.second.lowercase() }
            Handler(Looper.getMainLooper()).post {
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

        setTranscode(aa.transcode, save = false)
        refreshFps()
    }

    private fun setTranscode(on: Boolean, save: Boolean = true) {
        if (save) aa.transcode = on
        transcodeSeg?.setSelected(if (on) 0 else 1)
        transcodeDesc?.visibility = if (on) View.VISIBLE else View.INVISIBLE
        directDesc?.visibility = if (on) View.INVISIBLE else View.VISIBLE
        refreshVideoMode()
        refreshFps()
    }

    /**
     * Описание режима под переключателем: суть серым, плюс цветом ok, минус цветом warn. Оба блока лежат друг на друге,
     * невидимый INVISIBLE: высота всегда по большему, ниже ничего не прыгает при переключении.
     */
    private fun modeDescription(): View {
        val c = ctx
        fun block(desc: Int, plus: Int, minus: Int) = c.vbox(4).apply {
            for ((res, color) in listOf(desc to R.color.on2, plus to R.color.ok, minus to R.color.warn)) {
                addView(c.text(c.getString(res), 13f, 400, c.clr(color)).apply { setLineSpacing(0f, 1.4f) }, lp(MATCH, WRAP))
            }
        }
        val t = block(R.string.set_transcode_desc, R.string.set_transcode_plus, R.string.set_transcode_minus)
        val d = block(R.string.set_direct_desc, R.string.set_direct_plus, R.string.set_direct_minus)
        transcodeDesc = t
        directDesc = d
        return FrameLayout(c).apply {
            addView(t, FrameLayout.LayoutParams(MATCH, WRAP))
            addView(d, FrameLayout.LayoutParams(MATCH, WRAP))
        }
    }

    private fun setVideoMode(m: VideoMode) {
        if (blocked(m)) return      // кроп: перекодирование или SPS-кроп (h529)
        aa.videoMode = m
        refreshVideoMode()
    }

    /** Режим недоступен без перекодирования: в passthrough он схлопнулся бы в 1280×720 (кроп с масштабом SPS-кропом не сделать). */
    private fun blocked(m: VideoMode): Boolean = m != VideoMode.R720 && m.effective(aa.transcode) == VideoMode.R720

    /** Строка списка, которой показывается режим: WIDE_836 отдельно не показывается, это WIDE_976 в passthrough. */
    private fun rowOf(m: VideoMode): VideoMode = if (m == VideoMode.WIDE_836) VideoMode.WIDE_976 else m

    /** Разрешение строки: в passthrough WIDE_976 показывает 1920×836; недоступная строка - своё, а не 1280×720. */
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
    }

    /**
     * Машины из «Мой автомобиль» с этим режимом: «Honda CR-V…, Vezel… · Volkswagen Bora…, Golf…» (бренд - первое слово названия).
     * Режим по умолчанию (1280×720) стоит у всех машин без особого экрана, их не перечисляем. null = машин нет.
     */
    private fun carsFor(m: VideoMode): String? {
        if (m == VideoMode.DEFAULT) return null
        val names = CarPreset.values().filter { it.settings.videoMode == m }.map { shortCarName(ctx.getString(it.titleRes)) }
        if (names.isEmpty()) return null
        return names.distinct().joinToString(", ")
    }

    /** Марка и модель без годов, поколений, рестайлов и двигателя: «Honda CR-V, 6 поколение, дорестайл» -> «Honda CR-V». */
    private fun shortCarName(title: String): String =
        title.substringBefore(',').substringBefore('(')
            .split(' ').filter { it.isNotEmpty() && !CAR_NAME_NOISE.matches(it) }
            .joinToString(" ")
            .replaceFirst("Volkswagen ", "VW ")

    /** Подпись режима: машины, для которых он задан, иначе короткое описание. */
    private fun subOf(m: VideoMode): String = carsFor(m) ?: ctx.getString(m.subRes)

    /** Поле «Разрешение видео»: текущее разрешение, пропорция, машины; по нажатию - выпадающий список под полем. */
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

    /** Открытый список: рамка pri и шеврон вверх. */
    private fun setResFieldOpen(open: Boolean) = setFieldOpen(resField, resChevron, open)

    private fun setFieldOpen(field: View?, chevron: View?, open: Boolean) {
        val c = ctx
        field?.background = c.rippleBg(c.shape(c.clr(R.color.surf), 20, if (open) c.clr(R.color.pri) else 0, 1.5f), 20)
        chevron?.rotation = c.chevronRotation(open)
    }

    /** Выпадающий список разрешений под полем, шириной поля; не влезает по высоте - прокрутка. */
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
     * Выпадающий список под полем шириной поля: рамка pri и шеврон вверх, пока открыт; не влезает по высоте - прокрутка.
     * Общее для «Разрешения видео», «Частоты музыки» и «Марки автомобиля».
     */
    private fun openDropdown(anchor: View, chevron: View?, list: View, onClosed: () -> Unit): PopupWindow {
        val c = ctx
        val content = c.vbox().apply {
            background = c.shape(c.clr(R.color.surf2), 16)
            clipToOutline = true
            addView(ScrollView(c).apply { addView(list) }, lp(MATCH, 0, 1f))
        }
        // высота: весь список или место под полем (не меньше 280 dp: тогда PopupWindow сам прокрутит экран к полю)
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

    /** Строка списка: разрешение и пропорция слева, машины или описание справа; недоступная в режиме - затемнена и не нажимается. */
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
            // силуэт экрана в пропорции режима, под ним пропорция цифрой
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

    /** Поле показывает режим, который реально применится (без перекодирования недоступный - 1280×720, в prefs выбор остаётся). */
    private fun refreshVideoMode() {
        val shown = aa.videoMode.effective(aa.transcode)
        val row = rowOf(shown)
        // своё разрешение из раздела для разработчиков перекрывает выбор (без перекодирования оно само уходит в R720)
        val custom = aa.videoGeometry.effective(aa.transcode) as? CustomVideoMode
        customResNote?.apply {
            visibility = if (custom != null) View.VISIBLE else View.GONE
            if (custom != null) text = ctx.getString(R.string.set_custom_res_active, custom.outLabel, ctx.getString(R.string.dev_title))
        }
        resValue?.text = shown.outLabel
        resRatio?.text = ratioOf(row)
        resSub?.text = subOf(row)
        resField?.alpha = if (custom != null) 0.6f else 1f
        refreshDensity()      // «авто» зависит от режима
    }

    /** «Авто  −  значение  +»: 11 вариантов (авто и 100..280 через 20) не влезают в Segmented, поэтому степпер. */
    private fun densityCard(): View {
        val c = ctx
        fun stepButton(label: String, desc: String, up: Boolean) = c.text(label, 24f, 500, c.clr(R.color.acc)).apply {
            gravity = Gravity.CENTER
            contentDescription = desc
            background = c.rippleBg(c.shape(c.clr(R.color.pric), 24), 24)
            isClickable = true
            setOnClickListener { setDensity(AaDensity.step(aa.aaDensity, autoDensity(), up)) }
        }
        val minus = stepButton("−", c.getString(R.string.set_aa_density_smaller), false)
        val plus = stepButton("+", c.getString(R.string.set_aa_density_larger), true)
        val value = c.text("", 17f, 600).apply { gravity = Gravity.CENTER }
        val sub = c.text("", 13f, 400, c.clr(R.color.on2)).apply { gravity = Gravity.CENTER }
        val auto = c.text(c.getString(R.string.set_aa_density_reset), 15f, 600).apply {
            gravity = Gravity.CENTER
            pad(c, 14, 0, 14, 0)
            isClickable = true
            setOnClickListener { setDensity(AaDensity.AUTO) }
        }
        densityMinus = minus
        densityPlus = plus
        densityValue = value
        densitySub = sub
        densityAuto = auto
        val row = c.hbox(10).apply {
            background = c.shape(c.clr(R.color.surf), 20)
            pad(c, 12, 10, 12, 10)
            addView(auto, c.lpDp(WRAP, 44))
            // «− значение +» - числовая ось, физически слева направо и в RTL
            addView(c.hbox(10).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                addView(minus, c.lpDp(c.dp(48), 48))
                addView(c.vbox(2).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(value, lp(MATCH, WRAP))
                    addView(sub, lp(MATCH, WRAP))
                }, lp(0, WRAP, 1f))
                addView(plus, c.lpDp(c.dp(48), 48))
            }, lp(0, WRAP, 1f))
        }
        refreshDensity()
        return row
    }

    /** density режима, который реально применится (с учётом passthrough). */
    private fun autoDensity(): Int = aa.videoGeometry.effective(aa.transcode).density

    private fun setDensity(v: Int) {
        aa.aaDensity = v
        refreshDensity()
    }

    private fun refreshDensity() {
        val value = densityValue ?: return
        val c = ctx
        val cur = aa.aaDensity
        val auto = autoDensity()
        val isAuto = cur == AaDensity.AUTO
        value.text = if (isAuto) c.getString(R.string.set_aa_density_auto, auto) else c.getString(R.string.set_aa_density_manual, cur)
        densitySub?.text = if (isAuto) c.getString(R.string.set_aa_density_auto_sub) else c.getString(R.string.set_aa_density_manual_sub, auto)
        for ((b, up) in listOf(densityMinus to false, densityPlus to true)) {
            val can = AaDensity.step(cur, auto, up) != cur
            b?.isEnabled = can
            b?.alpha = if (can) 1f else 0.35f
        }
        densityAuto?.apply {
            background = c.rippleBg(if (isAuto) c.shape(c.clr(R.color.pric), 22) else c.shape(0, 22, c.clr(R.color.line), 1.5f), 22)
            setTextColor(c.clr(if (isAuto) R.color.onpric else R.color.on))
            text = if (isAuto) "✓ ${c.getString(R.string.set_aa_density_reset)}" else c.getString(R.string.set_aa_density_reset)
        }
    }

    private fun setFps(f: FpsSetting) {
        aa.fpsSetting = f
        refreshFps()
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

    /** В прямом пробросе частоту задаёт AA: переключатель затемнён и не нажимается, выбор в prefs остаётся. */
    private fun refreshFps() {
        val direct = !aa.transcode
        fpsSeg?.setSelected(FpsSetting.values().filter { it != FpsSetting.FPS60 }.indexOf(aa.fpsSetting).coerceAtLeast(0))
        fpsSeg?.setEnabled(!direct)
        fpsNote?.text = ctx.getString(if (direct) R.string.set_fps_direct else aa.fpsSetting.subRes)
    }

    // --- звук и микрофон ---

    private fun buildSound() {
        val c = ctx
        body.addView(c.sectionTitle(c.getString(R.string.set_sound)))
        usbAudioRow = ToggleRow(c, c.getString(R.string.set_usb_audio_title), c.getString(R.string.set_usb_audio_sub), aa.usbAudio) {
            aa.usbAudio = it
            refreshEqEntry()
            refreshUsbAudio()
        }
        body.addView(usbAudioRow!!.view)
        refreshUsbAudio()
        body.addView(eqEntry(), lp(MATCH, WRAP).margins(c, 0, 6, 0, 0))

        body.addView(c.sectionTitle(c.getString(R.string.set_nav_prompts)))
        for (m in NavChannel.values()) {
            val row = RadioRow(c, c.getString(m.titleRes), c.getString(m.subRes)) { setNavChannel(m) }
            navChannelRows[m] = row
            body.addView(row.view, lp(MATCH, WRAP))
        }
        refreshNavChannel()

        body.addView(c.sectionTitle(c.getString(R.string.set_music_rate)))
        body.addView(musicRateField().view, lp(MATCH, WRAP))
        note(c.getString(R.string.set_music_rate_note))
        refreshMusicRate()

        body.addView(c.sectionTitle(c.getString(R.string.set_mic)))
        for ((m, titleRes, subRes) in MICS) {
            val row = RadioRow(c, c.getString(titleRes), c.getString(subRes)) { setMic(m) }
            micRows[m] = row
            body.addView(row.view, lp(MATCH, WRAP))
        }
        micNote = note("", R.color.warn)
        refreshMic()

        callsRow = ToggleRow(c, c.getString(R.string.set_calls_title), c.getString(R.string.set_calls_sub), aa.callsToHu) { onCallsToggle(it) }
        body.addView(callsRow!!.view, lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
    }

    private var usbAudioRow: ToggleRow? = null

    /**
     * ADR 0025: один переключатель на оба режима. На рабочем столе захват звука даёт только активация с ним включённым -
     * если активировали при выключенном (или в бете 7, где звук был только по Bluetooth), подсказываем повторить.
     */
    private fun refreshUsbAudio() {
        val row = usbAudioRow ?: return
        row.setChecked(aa.usbAudio)
        val reactivate = aa.usbAudio && DelegatedDesktopAccess.isReady(ctx) && !DesktopAudioAccess.hasPermission(ctx)
        row.subView?.text = ctx.getString(if (reactivate) R.string.set_usb_audio_desktop else R.string.set_usb_audio_sub)
    }

    /** Включение просит READ_PHONE_STATE (API 31+); результат - в onPermissionResult. */
    private fun onCallsToggle(on: Boolean) {
        aa.callsToHu = on
        if (!on || callsPermissionGranted()) return
        callsAwaitingPermission = true
        host.requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), REQ_PHONE_STATE)
    }

    private fun callsPermissionGranted() =
        Build.VERSION.SDK_INT < CallStateSource.PERMISSION_SDK ||
            ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    /** Отказ в «Телефон»: флажок возвращаем в выкл. */
    private fun onCallsPermissionResult() {
        if (!callsAwaitingPermission) return
        callsAwaitingPermission = false
        if (callsPermissionGranted()) return
        AppLog.i("звонки: READ_PHONE_STATE отказано, флажок «Сообщать ГУ о звонках» выключен")
        aa.callsToHu = false
        callsRow?.setChecked(false)
    }

    /** Строка «Эквалайзер · пресет ›» под «Звук по USB»: открывает экран EQ; без звука по USB затемнена. */
    private fun eqEntry(): View {
        val c = ctx
        val sub = c.text("", 14f, 400, c.clr(R.color.on2))
        eqEntrySub = sub
        return c.hbox(12).apply {
            minimumHeight = c.dp(72)
            pad(c, 16, 12, 12, 12)
            background = c.rippleBg(c.shape(c.clr(R.color.surf), 20), 20)
            isClickable = true
            setOnClickListener { host.showSettingsSection(SettingsSection.EQ) }
            addView(c.vbox(2).apply {
                addView(c.text(c.getString(R.string.eq_title), 17f, 500))
                addView(sub)
            }, lp(0, WRAP, 1f))
            addView(c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
            eqEntryRow = this
        }.also { refreshEqEntry() }
    }

    private fun refreshEqEntry() {
        val sub = eqEntrySub ?: return
        val usb = aa.usbAudio
        sub.text = if (usb) ctx.eqPresetName(aa.eqPreset) else ctx.getString(R.string.eq_sum_usb_only)
        eqEntryRow?.alpha = if (usb) 1f else 0.45f
    }

    private fun setMusicRate(r: MusicRate) {
        aa.musicRate = r
        refreshMusicRate()
    }

    private fun refreshMusicRate() {
        musicPick?.value?.text = ctx.getString(aa.musicRate.titleRes)
    }

    /**
     * Поле-выпадашка: значение и шеврон, по нажатию список под полем шириной поля (выбранная строка отмечена, как у
     * разрешения видео). Общее для «Частоты музыки» и «Марки автомобиля».
     */
    private inner class PickField(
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

    /** Поле «Частота музыки». */
    private fun musicRateField(): PickField {
        val rates = MusicRate.values()
        return PickField(ctx.getString(R.string.set_music_rate), { rates.map { ctx.getString(it.titleRes) } }, { rates.indexOf(aa.musicRate) }) {
            setMusicRate(rates[it])
        }.also { musicPick = it }
    }

    private fun setNavChannel(m: NavChannel) {
        aa.navChannel = m
        refreshNavChannel()
    }

    private fun refreshNavChannel() {
        for ((m, row) in navChannelRows) row.setSelected(aa.navChannel == m)
    }

    private fun setMic(m: MicMode) {
        aa.micMode = m
        if (m != MicMode.CAR && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            host.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        }
        refreshMic()
    }

    private fun refreshMic() {
        val note = micNote ?: return
        for ((m, row) in micRows) row.setSelected(aa.micMode == m)
        val missing = ctx.micMissing(aa)
        note.text = if (missing) ctx.getString(R.string.mic_no_permission) else ""
        note.visibility = if (missing) View.VISIBLE else View.GONE
    }

    // --- эквалайзер ---

    private fun buildEq() {
        val c = ctx
        eqUsbNote = note(c.getString(R.string.eq_usb_only), R.color.warn)
        body.addView(c.sectionTitle(c.getString(R.string.eq_presets)))
        // каждая кнопка отдельная пилюля, по две в ряд
        val grid = c.vbox(8)
        for (row in EQ_PRESETS.chunked(2)) {
            val line = c.hbox(8)
            for ((p, titleRes) in row) {
                val b = c.text(c.getString(titleRes), 15f, 600).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    pad(c, 8, 0, 8, 0)
                    isClickable = true
                    setOnClickListener { pickEqPreset(p) }
                }
                eqPresetBtns.add(b to p)
                line.addView(b, lp(0, c.dp(48), 1f))
            }
            grid.addView(line, lp(MATCH, WRAP))
        }
        body.addView(grid, lp(MATCH, WRAP))

        body.addView(c.sectionTitle(c.getString(R.string.eq_bands)))
        val bands = c.card().apply { pad(c, 0, 6, 0, 6) }
        for ((i, f) in EQ_FREQS.withIndex()) {
            val (row, bar, value) = eqSliderRow(freqLabel(f), EQ_BAND_MIN, EQ_BAND_MAX) { setEqBand(i, it) }
            eqBars.add(bar)
            eqValues.add(value)
            bands.addView(row)
        }
        body.addView(bands, lp(MATCH, WRAP))

        body.addView(c.sectionTitle(c.getString(R.string.eq_preamp)))
        val pre = c.card().apply { pad(c, 0, 6, 0, 6) }
        val (preRow, preBar, preValue) = eqSliderRow("", EQ_PREAMP_MIN, EQ_PREAMP_MAX) { setEqPreamp(it) }
        eqPreBar = preBar
        eqPreValue = preValue
        pre.addView(preRow)
        body.addView(pre, lp(MATCH, WRAP))

        body.addView(c.tonalButton(c.getString(R.string.eq_reset)).apply { setOnClickListener { pickEqPreset(EqPreset.FLAT) } },
            c.lpDp(MATCH, 52).margins(c, 0, 12, 0, 0))
        note(c.getString(R.string.eq_note))
        refreshEq()
    }

    /** Строка «подпись | слайдер | значение в дБ»; onChange только от пальца. */
    private fun eqSliderRow(label: String, min: Int, max: Int, onChange: (Int) -> Unit): Triple<View, SeekBar, TextView> {
        val c = ctx
        val value = c.text("", 14f, 500, c.clr(R.color.on2)).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        val bar = SeekBar(c).apply {
            this.max = max - min
            progressTintList = ColorStateList.valueOf(c.clr(R.color.acc))
            thumbTintList = ColorStateList.valueOf(c.clr(R.color.acc))
            progressBackgroundTintList = ColorStateList.valueOf(c.clr(R.color.line))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) onChange(progress + min)
                }

                override fun onStartTrackingTouch(sb: SeekBar) {}

                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        val row = c.hbox(4).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR      // частоты и ползунок физически слева направо
            pad(c, 16, 0, 16, 0)
            if (label.isNotEmpty()) addView(c.text(label, 14f, 500).apply { maxLines = 1 }, c.lpDp(c.dp(64), 44))
            addView(bar, c.lpDp(0, 44, 1f))
            addView(value, c.lpDp(c.dp(64), 44))
        }
        return Triple(row, bar, value)
    }

    private fun freqLabel(f: Int): String {
        if (f < 1000) return ctx.getString(R.string.eq_hz, f.toString())
        val loc = Locale.Builder().setLocale(ctx.resources.configuration.locales[0]).setUnicodeLocaleKeyword("nu", "latn").build()
        val nf = NumberFormat.getInstance(loc).apply { maximumFractionDigits = 1 }
        return ctx.getString(R.string.eq_khz, nf.format(f / 1000.0))
    }

    /** Знак и число в изоляции LTR (U+2066..U+2069): в RTL строке знак не уезжает на другую сторону числа. */
    private fun dbLabel(v: Int): String =
        ctx.getString(R.string.eq_db, "\u2066" + (if (v > 0) "+$v" else if (v < 0) "−${-v}" else "0") + "\u2069")

    /** Любое движение слайдера = «Свой»; его значения запоминаются отдельно. */
    private fun applyCustomEq(s: EqSettings) {
        aa.eq = s
        aa.eqCustom = s
        aa.eqPreset = EqPreset.CUSTOM
        refreshEq()
    }

    private fun setEqBand(i: Int, v: Int) {
        val cur = aa.eq
        applyCustomEq(cur.copy(bands = cur.bands.toMutableList().also { it[i] = v }))
    }

    private fun setEqPreamp(v: Int) = applyCustomEq(aa.eq.copy(preamp = v))

    private fun pickEqPreset(p: EqPreset) {
        aa.eq = p.settings ?: aa.eqCustom
        aa.eqPreset = p
        refreshEq()
    }

    private fun refreshEq() {
        val usbNote = eqUsbNote ?: return
        val s = aa.eq
        for ((i, bar) in eqBars.withIndex()) {
            val v = s.bands[i]
            if (bar.progress != v - EQ_BAND_MIN) bar.progress = v - EQ_BAND_MIN
            eqValues[i].text = dbLabel(v)
        }
        eqPreBar?.let { if (it.progress != s.preamp - EQ_PREAMP_MIN) it.progress = s.preamp - EQ_PREAMP_MIN }
        eqPreValue?.text = dbLabel(s.preamp)
        val preset = aa.eqPreset
        val c = ctx
        for ((b, p) in eqPresetBtns) {
            val on = p == preset
            b.background = c.rippleBg(if (on) c.shape(c.clr(R.color.pric), 24) else c.shape(0, 24, c.clr(R.color.line), 1.5f), 24)
            b.setTextColor(c.clr(if (on) R.color.onpric else R.color.on))
            val title = c.eqPresetName(p)
            b.text = if (on) "✓ $title" else title
        }
        usbNote.visibility = if (aa.usbAudio) View.GONE else View.VISIBLE
    }

    // --- марка автомобиля (на экране «Режим», в режиме Android Auto) ---

    /** Заголовок, поле-выпадашка «Марка автомобиля» и короткая подпись под ним. */
    private fun carMakeBlock(): View {
        val c = ctx
        // «Без марки» (null) первой, остальные по алфавиту; сохраняется ключ марки (CAR_MAKES), не подпись
        val makes = listOf<String?>(null) + CAR_MAKES.sorted()
        val pick = PickField(c.getString(R.string.set_car_make), { makes.map { it ?: c.getString(R.string.set_car_make_default) } }, { makes.indexOf(aa.carMake) }) {
            aa.carMake = makes[it]
            refreshCarMake()
        }
        makePick = pick
        refreshCarMake()
        return c.vbox(6).apply {
            addView(c.sectionTitle(c.getString(R.string.set_car_make)))
            addView(pick.view, lp(MATCH, WRAP))
            addView(c.text(c.getString(R.string.set_car_make_sub), 13f, 400, c.clr(R.color.on2)), lp(WRAP, WRAP).margins(c, 8, 0, 8, 0))
        }
    }

    private fun refreshCarMake() {
        makePick?.value?.text = aa.carMake ?: ctx.getString(R.string.set_car_make_default)
    }

    // --- приложения для просмотра видео (на экране «Режим», в режиме Android Auto) ---

    /** Заголовок, предупреждение про стоянку, карточка приложений и подсказка «не отображается в АА». */
    private fun buildAppsBox(): LinearLayout {
        val c = ctx
        val box = c.vbox(16)
        box.addView(carMakeBlock())
        box.addView(c.sectionTitle(c.getString(R.string.apps_title)))
        box.addView(c.hbox(8).apply {
            addView(c.icon(R.drawable.ic_alert, 18, c.clr(R.color.warn)))
            addView(c.text(c.getString(R.string.apps_warn_banner), 14f, 400, c.clr(R.color.warn)).apply { lineHeight = c.dp(20) }, lp(0, WRAP, 1f))
        }, lp(MATCH, WRAP).margins(c, 4, 0, 4, 0))
        appsHost = c.card().also { box.addView(it, lp(MATCH, WRAP)) }
        box.addView(c.vbox(10).apply {
            addView(c.text(c.getString(R.string.apps_hint_title), 15f, 600))
            for ((i, res) in listOf(R.string.apps_hint_step1, R.string.apps_hint_step2).withIndex()) {
                addView(c.hbox(12).apply {
                    addView(FrameLayout(c).apply {
                        background = c.oval(c.clr(R.color.surf2))
                        addView(c.text("${i + 1}", 13f, 600, c.clr(R.color.acc)), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                    }, c.lpDp(c.dp(24), 24))
                    addView(c.text(c.getString(res), 14f, 400, c.clr(R.color.on2)), lp(0, WRAP, 1f))
                }, lp(MATCH, WRAP))
            }
        }, lp(MATCH, WRAP).margins(c, 4, 0, 4, 0))
        refreshApps()
        return box
    }

    /**
     * Строка списка: плитка с буквой, имя, описание (у каталожных, с требованием к Android; у чужих второй строки нет),
     * справа «Открыть» (установлено) или «Скачать».
     */
    private fun appRow(name: CharSequence, pkg: String, app: HuApp?, installed: Boolean): View {
        val c = ctx
        val unsupported = !installed && app != null && HuApps.status(c, app).unsupported
        val desc = app?.let { listOfNotNull(c.getString(it.descRes), it.reqRes?.let { r -> c.getString(r) }).joinToString(" · ") }
        return c.hbox(16).apply {
            minimumHeight = c.dp(72)
            pad(c, 20, 0, 12, 0)
            addView(FrameLayout(c).apply {
                background = c.shape(c.clr(R.color.surf2), 12)
                addView(c.text(name.take(1), 16f, 700, c.clr(R.color.acc)), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
            }, c.lpDp(c.dp(40), 40))
            addView(c.vbox(2).apply {
                pad(c, 0, 12, 0, 12)
                addView(c.text(name, 16f, 500))
                if (desc != null) addView(c.text(desc, 13f, 400, c.clr(R.color.on2)).apply { lineHeight = c.dp(17) })
                if (unsupported) addView(c.text(c.getString(R.string.apps_unsupported), 13f, 400, c.clr(R.color.warn)))
            }, lp(0, WRAP, 1f))
            when {
                installed -> if (HuApps.launchIntent(c, pkg) != null) {
                    addView(c.containerButton(c.getString(R.string.apps_open), heightDp = 40, sp = 15f).apply {
                        setOnClickListener { HuApps.open(c, pkg) }
                    }, c.lpDp(WRAP, 40))
                }
                !unsupported && app != null -> addView(c.outlineButton(c.getString(R.string.apps_download), heightDp = 40, sp = 15f).apply {
                    setOnClickListener { HuApps.download(c, app) }
                }, c.lpDp(WRAP, 40))
            }
        }
    }

    /** Поиск по PackageManager: зовётся при каждом возврате на экран (после браузера и установщика). Сначала установленные, потом каталог. */
    private fun refreshApps() {
        val host = appsHost ?: return
        val c = ctx
        val pm = c.packageManager
        val sel = HuApps.detect(c)
        host.removeAllViews()
        val rows = ArrayList<View>()
        sel.installed.mapNotNull { pkg ->
            try {
                pkg to pm.getApplicationInfo(pkg, 0).loadLabel(pm)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }.sortedBy { it.second.toString().lowercase() }
            .forEach { (pkg, label) -> rows.add(appRow(label, pkg, HuApps.CATALOG.firstOrNull { it.pkg == pkg }, true)) }
        sel.recommended.forEach { rows.add(appRow(it.name, it.pkg, it, false)) }
        for ((i, row) in rows.withIndex()) {
            if (i > 0) host.addView(c.divider().apply { layoutParams = lp(MATCH, c.dp(1)).margins(c, 76) })
            host.addView(row, lp(MATCH, WRAP))
        }
    }

    /** Один раз за установку: видео на ходу не блокируем, ответственность на водителе. */
    private fun maybeShowAppsWarning() {
        if (aa.appsWarningShown) return
        aa.appsWarningShown = true
        AlertDialog.Builder(ctx, R.style.Theme_Headswap_Dialog)
            .setTitle(R.string.apps_warn_title)
            .setMessage(R.string.apps_warn_text)
            .setPositiveButton(R.string.apps_warn_ok, null)
            .show()
    }

    // --- обновления ---

    /** Переключатель проверки + строка состояния с кнопкой «Проверить и обновить» / «Обновить сейчас» (как карточка автозапуска). */
    private fun updateCard(): View {
        val c = ctx
        val prefs = UpdatePrefs(c)
        val card = c.vbox().apply { background = c.shape(c.clr(R.color.surf), 20) }
        card.addView(
            ToggleRow(c, c.getString(R.string.upd_check_title), c.getString(R.string.upd_check_sub), prefs.enabled, 72, false, 17f, 14f) {
                prefs.enabled = it
                if (it) Updater.maybeCheck(c)
            }.view,
            lp(MATCH, WRAP),
        )
        card.addView(c.divider())
        val row = c.hbox(12).apply { pad(c, 16, 10, 12, 10); minimumHeight = c.dp(64) }
        val status = c.text("", 14f, 400, c.clr(R.color.on2))
        val button = c.text("", 15f, 600, c.clr(R.color.acc)).apply {
            gravity = Gravity.CENTER
            pad(c, 14, 0, 14, 0)
            background = c.rippleBg(null, 20)
            isClickable = true
            setOnClickListener { Updater.checkAndUpdate(host) }
        }
        updStatus = status
        updButton = button
        row.addView(status, lp(0, WRAP, 1f))
        row.addView(button, c.lpDp(WRAP, 44))
        card.addView(row, lp(MATCH, WRAP))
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
        val label = c.getString(if (Updater.available(c) != null) R.string.upd_btn_update_now else R.string.upd_btn_check)
        if (button.text.toString() != label) button.text = label
        button.visibility = if (Updater.step != Updater.Step.IDLE) View.GONE else View.VISIBLE
    }
}
