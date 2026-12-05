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

/**
 * Раздел настроек «По воздуху» (этап 3 плана, ADR 0104): перенесён из SettingsSectionScreen без изменения поведения.
 * Живёт только в экране раздела WIRELESS; экран зовёт [card], [refresh], [onHide], [onPermissionResult].
 */
internal class WirelessSettings(private val host: MainActivity) {
    private val ctx: Context get() = host
    /** Корень раздела «По воздуху» (только у SettingsSection.WIRELESS) и то, что в нём нарисовано сейчас. */
    private var wlRoot: LinearLayout? = null
    private var wlShown: WlView? = null
    /** «Сменить» нажато: показываем выбор способа, режим меняется только нажатием на карточку. */
    private var wlChoosing = false
    private var wlNoPermission = false
    private var wlAwaitingPermission = false
    /** Запрос разрешений был от старта бокса (BLUETOOTH_CONNECT + Wi-Fi). */
    private var wlAwaitingBox = false
    private var wlAwaitingCarPermission = false
    /** Нажато «Выбрать бокс»: когда бокс появится в CarProfile, стартуем его сами. */
    private var wlPickingBox = false
    private var wlBtNear = false
    private var wlBtBusy = false
    private var wlBtAt = 0L
    private var wlHotspotUp = false
    private var wlHotspotAt = 0L
    /** Запрос разрешений был от «Прошить бокс» / «Вернуть заводскую»; это цель прошивки. */
    private var wlAwaitingFlash: BoxFlasher.Target? = null
    private var wlKeepOn = false
    private var wlCwSsid: EditText? = null
    private var wlCwPass: EditText? = null
    /** Введённое в поля, пока экран перестраивается (смена этапа не должна стирать набранное). */
    private var wlCwDraftSsid: String? = null
    private var wlCwDraftPass: String? = null
    private var wlCwResult: TextView? = null
    private var wlCwResultText = ""
    private var wlCwResultColor = R.color.on2
    /** Запрос сети машины из «Сохранить и проверить»; null - проверки нет. */
    private var wlCwCheck: CarNetwork? = null
    private val cwHandler = Handler(Looper.getMainLooper())

    fun card(): View = wirelessCard()

    fun refresh() = refreshWireless()

    fun onHide() = keepScreenOn(false)

    fun onPermissionResult() {
        if (wlAwaitingPermission) {
            wlAwaitingPermission = false
            val lan = Build.VERSION.SDK_INT < 37 || NetProbe.localNetworkGranted(ctx) == "granted"
            if (!lan) wlNoPermission = true
            else startWireless()
        }
        if (wlAwaitingCarPermission) {
            wlAwaitingCarPermission = false
            CarPairing.start(host)      // без разрешения выбор всё равно возможен, refreshWireless предупредит
        }
        if (wlAwaitingBox) {
            wlAwaitingBox = false
            startBoxService()           // при частичном отказе всё равно пробуем — упадёт с понятным логом
        }
        wlAwaitingFlash?.let {
            wlAwaitingFlash = null
            if (flashPermissions().isEmpty()) BoxFlasher.start(ctx, it) else wlNoPermission = true
        }
        refreshWireless()
    }

    private fun wirelessCard(): View {
        val root = ctx.vbox(6)
        wlRoot = root
        refreshWireless()
        return root
    }

    /** Нарисованное: модель экрана и тексты, которых в ней нет. Равные значения - перерисовка не нужна. */
    private data class WlView(
        val s: WlScreen,
        /** Имя машины, сети (SSID) или бокса для строки «запомнено». */
        val name: String,
        val wireless: String?,
        val warn: String,
        val noPermission: Boolean,
        val result: Boolean,
        /** Имя прошитого бокса для строки «Бокс прошит · имя»; null - неизвестно. */
        val flashedName: String?,
        /** Прошивальщик идёт (или показывает итог): вместо шагов настройки рисуем его карточку. */
        val fl: FlView?,
    )

    /** Что прошивальщик показывает: смена любого поля - перерисовка. */
    private data class FlView(
        val step: BoxFlasher.Step,
        val progress: Int,
        val target: BoxFlasher.Target,
        val boxName: String?,
        val wrong: Map<String, String>?,
    )

    private fun refreshWireless() {
        val root = wlRoot ?: return
        val c = ctx
        val mode = WlModePrefs(c).mode
        val stage = CarLifeState.wlStage
        val car = CarProfile(c)
        val cw = CarWifi(c)
        if (wlPickingBox && mode == WlMode.BOX && car.isSet) {
            wlPickingBox = false
            onBoxStart()
        }
        val now = SystemClock.elapsedRealtime()
        if (WlScreenLogic.needsBt(mode, car.isSet, stage)) {
            if (!wlBtBusy && now - wlBtAt >= WL_POLL_MS) {
                wlBtBusy = true
                wlBtAt = now
                CarBtState.check(c, car.btMac) { near ->
                    wlBtBusy = false
                    wlBtNear = near
                    refreshWireless()
                }
            }
        } else {
            wlBtNear = false
        }
        if (mode == WlMode.HOTSPOT && stage != WlStage.OFF) {
            if (now - wlHotspotAt >= WL_POLL_MS) {
                wlHotspotAt = now
                wlHotspotUp = HotspotDetect.isUp(c)
            }
        }
        if (BoxFlasher.step == BoxFlasher.Step.DONE) BoxFlasher.reset()      // итог - сам экран: ряд «прошит» (после отката - «не прошит»)
        val prefs = WlModePrefs(c)
        val fl = if (mode == WlMode.BOX && BoxFlasher.step != BoxFlasher.Step.IDLE) {
            FlView(BoxFlasher.step, BoxFlasher.progress, BoxFlasher.target, BoxFlasher.boxName, BoxFlasher.wrong)
        } else null
        keepScreenOn(BoxFlasher.busy)
        val flashed = mode == WlMode.BOX && prefs.flashed()
        val s = WlScreenLogic.screen(mode, wlChoosing, stage, car.isSet, cw.isSet, wlBtNear, wlHotspotUp, flashed)
        val warn = when {
            (mode != WlMode.P2P && mode != WlMode.BOX) || s.kind == WlKind.CHOOSE || s.kind == WlKind.STATE -> ""
            !CarPairing.available(c) -> c.getString(R.string.wl_car_unavailable)
            // без BLUETOOTH_CONNECT (31+) система не доставляет ACL выбранной машины: триггер молчит
            car.isSet && !carBtGranted() -> c.getString(R.string.wl_car_no_permission)
            else -> ""
        }
        val name = when (mode) {
            WlMode.CAR_WIFI -> cw.ssid.orEmpty()      // SSID на экране показываем, в логи и отчёт он не уходит
            else -> if (car.isSet) car.btName ?: car.btMac.orEmpty() else ""
        }
        val v = WlView(
            s, name, if (s.kind == WlKind.STATE) CarLifeState.wireless else null, warn, wlNoPermission,
            wlCwResultText.isNotEmpty() && s.kind != WlKind.SETUP,
            prefs.boxFlashedName.takeIf { s.flashedRow }, fl,
        )
        if (v == wlShown) return
        wlShown = v
        rebuildWireless(root, v)
    }

    private fun rebuildWireless(root: LinearLayout, v: WlView) {
        val c = ctx
        wlCwSsid?.let { wlCwDraftSsid = it.text.toString() }
        wlCwPass?.let { wlCwDraftPass = it.text.toString() }
        wlCwSsid = null
        wlCwPass = null
        wlCwResult = null
        root.removeAllViews()
        val s = v.s
        if (s.kind == WlKind.CHOOSE) {
            buildChoose(root, s.mode)
            return
        }
        val fl = v.fl
        root.addView(modeRow(s.mode, locked = BoxFlasher.busy), lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        if (fl != null) {
            buildFlasher(root, fl)
            return
        }
        if (s.flashedRow) {
            root.addView(okRow(v.flashedName?.let { c.getString(R.string.wl_row_flashed, it) } ?: c.getString(R.string.wl_row_flashed_noname)), lp(MATCH, WRAP))
        }
        if (s.kind == WlKind.SETUP) root.addView(setupCard(s.mode, s.flashedRow), lp(MATCH, WRAP))
        if (s.deviceRow) root.addView(deviceRow(s.mode, v.name), lp(MATCH, WRAP))
        if (s.mode == WlMode.CAR_WIFI && (s.kind == WlKind.SETUP || v.result)) {
            root.addView(c.text(wlCwResultText, 13f, 400, c.clr(wlCwResultColor)).apply {
                visibility = if (wlCwResultText.isEmpty()) View.GONE else View.VISIBLE
                wlCwResult = this
            }, lp(MATCH, WRAP).margins(c, 8, 0, 8, 0))
        }
        when (s.kind) {
            WlKind.STATE -> root.addView(statusCard(s, v), lp(MATCH, WRAP))
            WlKind.BOX_WAIT -> root.addView(boxWaitCard(), lp(MATCH, WRAP))
            else -> {}
        }
        val label = when (s.main) {
            WlMain.NONE -> null
            WlMain.PICK_CAR -> R.string.wl_car_pick
            WlMain.PICK_BOX -> R.string.wl_box_pick
            WlMain.FLASH_BOX -> R.string.wl_box_flash
            WlMain.SAVE_NET -> R.string.wl_cw_save
            WlMain.WAIT_WIFI -> R.string.wl_start
            WlMain.CONNECT_BOX -> R.string.wl_btn_connect
            WlMain.HOTSPOT_ON -> R.string.wl_btn_hotspot_on
            WlMain.OPEN_WIFI -> R.string.wl_btn_open_wifi
        }
        // высота кнопок задаётся явно: pill с WRAP сжимается до высоты текста
        if (label != null) {
            root.addView(c.primaryButton(c.getString(label), heightDp = 60, sp = 17f).apply { setOnClickListener { onWlMain(s.main) } },
                lp(MATCH, c.dp(60)))
        }
        val secondary = when (s.secondary) {
            WlSecondary.NONE -> null
            WlSecondary.ALREADY_FLASHED -> R.string.wl_box_already
            WlSecondary.RESTORE_STOCK -> R.string.wl_box_restore
        }
        if (secondary != null) {
            root.addView(c.outlineButton(c.getString(secondary), heightDp = 60, sp = 17f).apply { setOnClickListener { onWlSecondary(s.secondary) } },
                lp(MATCH, c.dp(60)))
        }
        if (v.warn.isNotEmpty()) root.addView(c.text(v.warn, 13f, 400, c.clr(R.color.warn)), lp(MATCH, WRAP).margins(c, 8, 0, 8, 0))
        if (v.noPermission && (s.main == WlMain.FLASH_BOX || s.secondary == WlSecondary.RESTORE_STOCK)) {
            root.addView(c.text(c.getString(R.string.fl_no_permission), 13f, 400, c.clr(R.color.warn)), lp(MATCH, WRAP).margins(c, 8, 0, 8, 0))
        }
        if (v.noPermission && s.main == WlMain.WAIT_WIFI) {
            root.addView(c.text(c.getString(R.string.wl_no_permission), 13f, 400, c.clr(R.color.warn)), lp(MATCH, WRAP).margins(c, 8, 0, 8, 0))
        }
        if (s.stop) {
            root.addView(c.outlineButton(c.getString(R.string.wl_btn_stop), heightDp = 60, sp = 17f).apply {
                setOnClickListener { stopIfRunning() }
            }, lp(MATCH, c.dp(60)))
        }
        if (s.mode == WlMode.BOX) {
            root.addView(c.hbox(14).apply {
                background = c.rippleBg(wlCard(), 20)
                pad(c, 16, 12, 16, 12)
                isClickable = true
                addView(c.icon(R.drawable.ic_car_usb, 28, c.clr(R.color.on2)))
                addView(c.vbox(2).apply {
                    addView(c.text(c.getString(R.string.wl_box_buy), 16f, 600))
                    addView(c.text(c.getString(R.string.wl_box_supported), 13f, 400, c.clr(R.color.on2)))
                }, lp(0, WRAP, 1f))
                addView(c.icon(R.drawable.ic_open, 20, c.clr(R.color.on2)))
                setOnClickListener {
                    try {
                        c.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(BOX_BUY_URL)))
                    } catch (e: Exception) {
                        AppLog.e("бокс: браузер не открылся: ${e.message}")
                    }
                }
            }, lp(MATCH, WRAP).margins(c, 0, 16, 0, 0))
        }
    }

    private fun wlCard(radius: Int = 20, fill: Int = R.color.surf): GradientDrawable = ctx.shape(ctx.clr(fill), radius)

    private fun wlModeName(m: WlMode): Int = WL_MODES.first { it.mode == m }.title

    /** Выбор способа: четыре карточки, текущая подсвечена, внизу плашка про кабель. */
    private fun buildChoose(root: LinearLayout, current: WlMode) {
        val c = ctx
        root.addView(c.text(c.getString(R.string.wl_choose_title), 20f, 600), lp(MATCH, WRAP).margins(c, 8, 8, 8, 6))
        for (m in WL_MODES) {
            val cur = m.mode == current
            val main = if (cur) R.color.onpric else R.color.on
            val sub = if (cur) R.color.onpric else R.color.on2
            root.addView(c.hbox(14).apply {
                background = c.rippleBg(wlCard(20, if (cur) R.color.pric else R.color.surf), 20)
                minimumHeight = c.dp(88)
                pad(c, 16, 12, 16, 12)
                isClickable = true
                setOnClickListener { onWlModePick(m.mode) }
                addView(c.icon(m.icon, 28, c.clr(sub)))
                addView(c.vbox(2).apply {
                    addView(c.text(c.getString(m.title), 17f, 600, c.clr(main)))
                    addView(c.text(c.getString(m.sub), 14f, 400, c.clr(sub)))
                }, lp(0, WRAP, 1f))
                addView(if (cur) c.icon(R.drawable.ic_check, 22, c.clr(main)) else c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
            }, lp(MATCH, WRAP))
        }
        root.addView(c.hbox(14).apply {
            background = wlCard(20, R.color.surf2)
            pad(c, 16, 14, 16, 14)
            addView(c.icon(R.drawable.ic_plug, 28, c.clr(R.color.acc)))
            addView(c.vbox(2).apply {
                addView(c.text(c.getString(R.string.wl_cable_title), 16f, 600))
                addView(c.text(c.getString(R.string.wl_cable_sub), 14f, 400, c.clr(R.color.on2)))
            }, lp(0, WRAP, 1f))
        }, lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
    }

    /** Верхняя строка «Способ подключения · название · Сменить». */
    private fun modeRow(mode: WlMode, locked: Boolean = false): View {
        val c = ctx
        return c.hbox(14).apply {
            background = c.rippleBg(wlCard(), 20)
            minimumHeight = c.dp(68)
            pad(c, 16, 10, 16, 10)
            if (!locked) {
                isClickable = true
                setOnClickListener {
                    wlChoosing = true
                    refreshWireless()
                }
            }
            addView(c.vbox(2).apply {
                addView(c.text(c.getString(R.string.wl_mode_label), 13f, 400, c.clr(R.color.on2)))
                addView(c.text(c.getString(wlModeName(mode)), 17f, 600))
            }, lp(0, WRAP, 1f))
            if (!locked) addView(c.text(c.getString(R.string.wl_change), 14f, 600, c.clr(R.color.acc)))
        }
    }

    /** «Настройте один раз»: шаги по способам, для Wi-Fi машины - два поля. */
    private fun setupCard(mode: WlMode, flashed: Boolean = false): View {
        val c = ctx
        val card = c.vbox(16).apply {
            background = wlCard()
            pad(c, 16, 16, 16, 16)
        }
        card.addView(c.text(c.getString(R.string.wl_setup_title), 20f, 600))
        if (mode == WlMode.CAR_WIFI) {
            val cw = CarWifi(c)
            wlCwSsid = wifiField(c.getString(R.string.wl_cw_ssid_hint), password = false).apply { setText(wlCwDraftSsid ?: cw.ssid.orEmpty()) }
            wlCwPass = wifiField(c.getString(R.string.wl_cw_pass_hint), password = true).apply { setText(wlCwDraftPass ?: cw.pass) }
            for ((label, field) in listOf(R.string.wl_cw_ssid_label to wlCwSsid!!, R.string.wl_cw_pass_label to wlCwPass!!)) {
                card.addView(c.vbox(6).apply {
                    addView(c.text(c.getString(label), 14f, 500, c.clr(R.color.on2)))
                    addView(field, lp(MATCH, c.dp(52)))
                })
            }
            return card
        }
        val steps = when (mode) {
            WlMode.P2P -> listOf(R.string.wl_p2p_s1, R.string.wl_p2p_s2, R.string.wl_p2p_s3)
            WlMode.HOTSPOT -> listOf(R.string.wl_hs_s1, R.string.wl_hs_s2)
            // в Wi-Fi бокса приложение входит само; у прошитого бокс уже вставлен, «Прошейте» не нужно
            else -> if (flashed) listOf(R.string.wl_box_s2, R.string.wl_box_s4)
            else listOf(R.string.wl_box_s1, R.string.wl_box_sflash, R.string.wl_box_s2, R.string.wl_box_s4)
        }
        card.addView(c.vbox(14).apply {
            steps.forEachIndexed { i, res ->
                addView(c.hbox(12).apply {
                    gravity = Gravity.TOP
                    val num = FrameLayout(c).apply {
                        background = c.oval(c.clr(R.color.pric))
                        addView(c.text((i + 1).toString(), 14f, 700, c.clr(R.color.onpric)), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                    }
                    addView(num, LinearLayout.LayoutParams(c.dp(28), c.dp(28)))
                    addView(c.text(c.getString(res), 16f, 500).apply { pad(c, 0, 3, 0, 0) }, lp(0, WRAP, 1f))
                })
            }
        })
        return card
    }

    /** Строка с зелёной галкой и текстом, без действий. */
    private fun okRow(text: String): View {
        val c = ctx
        return c.hbox(12).apply {
            background = wlCard()
            minimumHeight = c.dp(56)
            pad(c, 16, 10, 16, 10)
            addView(wlCircle(28, R.color.okc, R.drawable.ic_check, 16, R.color.ok))
            addView(c.text(text, 17f, 600).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, lp(0, WRAP, 1f))
        }
    }

    /** «Машина/Сеть/Бокс запомнены · имя · Забыть». */
    private fun deviceRow(mode: WlMode, name: String): View {
        val c = ctx
        val label = when (mode) {
            WlMode.CAR_WIFI -> R.string.wl_row_net
            WlMode.BOX -> R.string.wl_row_box
            else -> R.string.wl_row_car
        }
        return c.hbox(12).apply {
            background = wlCard()
            minimumHeight = c.dp(68)
            pad(c, 16, 10, 8, 10)
            addView(wlCircle(28, R.color.okc, R.drawable.ic_check, 16, R.color.ok))
            addView(c.vbox(2).apply {
                addView(c.text(c.getString(label), 13f, 400, c.clr(R.color.on2)))
                addView(c.text(name, 17f, 600).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }, lp(0, WRAP, 1f))
            addView(c.text(c.getString(R.string.wl_forget), 14f, 600, c.clr(R.color.acc)).apply {
                pad(c, 8, 12, 8, 12)
                isClickable = true
                setOnClickListener { onWlForget(mode) }
            })
        }
    }

    private fun wlCircle(sizeDp: Int, fill: Int, icon: Int, iconDp: Int, tint: Int): FrameLayout = FrameLayout(ctx).apply {
        background = ctx.oval(ctx.clr(fill))
        addView(ctx.icon(icon, iconDp, ctx.clr(tint)), FrameLayout.LayoutParams(ctx.dp(iconDp), ctx.dp(iconDp), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(ctx.dp(sizeDp), ctx.dp(sizeDp))
    }

    /** Карточка состояния: точка и заголовок, подсказка движка, ступеньки. */
    private fun statusCard(s: WlScreen, v: WlView): View {
        val c = ctx
        val card = c.vbox(14).apply {
            background = wlCard()
            pad(c, 16, 16, 16, 16)
        }
        val title = when (s.title) {
            WlTitle.CONNECTED -> R.string.wl_t_connected
            WlTitle.CONNECTING -> R.string.wl_t_connecting
            WlTitle.HOTSPOT_OFF -> R.string.wl_t_hotspot_off
            WlTitle.NO_BOX_WIFI -> R.string.wl_t_no_box_wifi
            else -> R.string.wl_t_waiting
        }
        val dot = when (s.dot) {
            WlDot.OK -> R.color.ok
            WlDot.WARN -> R.color.warn
            WlDot.PRI -> R.color.pri
        }
        card.addView(c.vbox(4).apply {
            addView(c.hbox(12).apply {
                addView(View(c).apply { background = c.oval(c.clr(dot)) }, LinearLayout.LayoutParams(c.dp(12), c.dp(12)))
                addView(c.text(c.getString(title), 20f, 600))
            })
            v.wireless?.let { addView(c.text(it, 13f, 400, c.clr(R.color.on2))) }
        })
        card.addView(c.vbox(4).apply {
            for ((step, state) in s.steps) addView(stepRow(step, state, v.name))
        })
        return card
    }

    private fun stepRow(step: WlStep, state: WlStepState, deviceName: String): View {
        val c = ctx
        val label = when (step) {
            WlStep.BT_CAR -> R.string.wl_st_bt_car
            WlStep.WIFI_DIRECT -> R.string.wl_st_wifi_direct
            WlStep.JOIN_CAR_WIFI -> R.string.wl_st_join_cw
            WlStep.HOTSPOT -> if (state == WlStepState.ERROR) R.string.wl_st_hotspot else R.string.wl_st_hotspot_on
            WlStep.CAR_IN_NET -> R.string.wl_st_car_in_net
            WlStep.BT_BOX -> R.string.wl_st_bt_box
            WlStep.WIFI_BOX -> R.string.wl_st_wifi_box
            WlStep.CAR_LIVE -> R.string.wl_st_car_live
        }
        val right = when {
            state != WlStepState.ERROR -> null
            step == WlStep.HOTSPOT -> c.getString(R.string.wl_st_off)
            step == WlStep.WIFI_BOX -> deviceName
            else -> null
        }
        return stepRowOf(c.getString(label), state, right)
    }

    /** Ступенька с готовым текстом: кружок состояния, подпись, справа (по желанию) предупреждение. */
    private fun stepRowOf(label: String, state: WlStepState, right: String?): View {
        val c = ctx
        val icon: View = when (state) {
            WlStepState.DONE -> wlCircle(24, R.color.okc, R.drawable.ic_check, 14, R.color.ok)
            WlStepState.ACTIVE -> WlRing(c).apply { layoutParams = LinearLayout.LayoutParams(c.dp(24), c.dp(24)) }
            WlStepState.WAIT -> View(c).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(c.dp(2), c.clr(R.color.line))
                }
                layoutParams = LinearLayout.LayoutParams(c.dp(24), c.dp(24))
            }
            WlStepState.ERROR -> FrameLayout(c).apply {
                background = c.oval(c.clr(R.color.warnc))
                addView(c.text("!", 14f, 700, c.clr(R.color.warn)), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                layoutParams = LinearLayout.LayoutParams(c.dp(24), c.dp(24))
            }
        }
        val color = when (state) {
            WlStepState.WAIT -> R.color.on2
            WlStepState.ERROR -> R.color.warn
            else -> R.color.on
        }
        return c.hbox(12).apply {
            minimumHeight = c.dp(36)
            addView(icon)
            addView(c.text(label, 15f, if (state == WlStepState.ACTIVE || state == WlStepState.ERROR) 600 else 500, c.clr(color)), lp(0, WRAP, 1f))
            if (right != null) addView(c.text(right, 13f, 400, c.clr(R.color.warn)).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
    }

    /** Бокс выбран и ждёт: компактная карточка, подключение идёт само. */
    private fun boxWaitCard(): View {
        val c = ctx
        return c.hbox(14).apply {
            background = wlCard()
            pad(c, 16, 16, 16, 16)
            addView(WlRing(c).apply { layoutParams = LinearLayout.LayoutParams(c.dp(24), c.dp(24)) })
            addView(c.vbox(2).apply {
                addView(c.text(c.getString(R.string.wl_t_box_wait), 20f, 600))
                addView(c.text(c.getString(R.string.wl_t_box_auto), 14f, 400, c.clr(R.color.on2)))
            }, lp(0, WRAP, 1f))
        }
    }

    private fun onWlMain(m: WlMain) {
        when (m) {
            WlMain.PICK_CAR -> onCarPick()
            WlMain.PICK_BOX -> {
                wlPickingBox = true
                onCarPick()
            }
            WlMain.FLASH_BOX -> onFlashStart(BoxFlasher.Target.HEADSWAP)
            WlMain.SAVE_NET -> onCarWifiSave()
            WlMain.WAIT_WIFI -> onWirelessStart()
            WlMain.CONNECT_BOX -> onBoxStart()
            WlMain.HOTSPOT_ON -> DiagActions.run(host, "hotspot")
            WlMain.OPEN_WIFI -> DiagActions.run(host, "wifi")
            WlMain.NONE -> {}
        }
    }

    private fun onWlSecondary(m: WlSecondary) {
        when (m) {
            WlSecondary.ALREADY_FLASHED -> {
                WlModePrefs(ctx).boxFlashed = true      // через веб прошитость не узнать: верим человеку
                refreshWireless()
            }
            WlSecondary.RESTORE_STOCK -> onFlashStart(BoxFlasher.Target.STOCK)
            WlSecondary.NONE -> {}
        }
    }

    /** Остановить сервис, если он что-то ждёт или держит: смена способа и забытое устройство не должны оставлять его работать вхолостую. */
    private fun stopIfRunning() {
        if (CarLifeState.wlStage != WlStage.OFF) Actions.stopBridge(ctx)
    }

    private fun onWlModePick(m: WlMode) {
        val prefs = WlModePrefs(ctx)
        if (m != prefs.mode) {
            stopIfRunning()
            BoxFlasher.cancel()
            prefs.set(m)
            wlPickingBox = false
            wlCwResultText = ""
        }
        wlChoosing = false
        refreshWireless()
    }

    /** «Забыть» в строке: машина и бокс лежат в CarProfile, сеть машины - в CarWifi. */
    private fun onWlForget(mode: WlMode) {
        if (mode == WlMode.CAR_WIFI) {
            onCarWifiForget()
            return
        }
        stopIfRunning()
        CarPairing.forget(ctx)
        wlPickingBox = false
        refreshWireless()
    }

    private fun wifiField(hint: String, password: Boolean): EditText = EditText(ctx).apply {
        this.hint = hint
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(ctx.clr(R.color.on))
        setHintTextColor(ctx.clr(R.color.on2))
        typeface = ctx.sans(400)
        background = ctx.shape(ctx.clr(R.color.surf2), 14)
        pad(ctx, 16, 0, 16, 0)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or
            if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        typeface = ctx.sans(400)      // setInputType для пароля сам ставит моноширинный
    }

    private fun showCwResult(text: String, color: Int = R.color.on2) {
        wlCwResultText = text
        wlCwResultColor = color
        wlCwResult?.apply {
            this.text = text
            setTextColor(ctx.clr(color))
            visibility = View.VISIBLE
        }
        refreshWireless()      // в вариантах «сеть запомнена» строка результата появляется перерисовкой
    }

    /**
     * «Сохранить и проверить»: запрос сети машины с переднего плана, чтобы человек увидел и одобрил системный диалог (из фона
     * его не показать). Это только одобрение/проверка: через 5 с после входа запрос снимаем, дальше его держит сервис.
     */
    private fun onCarWifiSave() {
        val ssid = wlCwSsid?.text?.toString().orEmpty()
        val pass = wlCwPass?.text?.toString().orEmpty()
        if (ssid.isEmpty()) {
            showCwResult(ctx.getString(R.string.wl_cw_need_ssid), R.color.warn)
            return
        }
        CarWifi(ctx).save(ssid, pass)
        wlCwDraftSsid = null
        wlCwDraftPass = null
        wlCwCheck?.release("recheck")
        val net = CarNetwork(ctx)
        wlCwCheck = net
        showCwResult(ctx.getString(R.string.wl_cw_checking))
        val fail = {
            if (wlCwCheck === net) {
                showCwResult(ctx.getString(R.string.wl_cw_fail), R.color.warn)
                wlCwCheck = null
            }
        }
        net.request(
            ssid, pass, CW_CHECK_TIMEOUT_MS,
            onAvailable = {
                if (wlCwCheck === net) {
                    showCwResult(ctx.getString(R.string.wl_cw_ok), R.color.ok)
                    cwHandler.postDelayed({
                        if (wlCwCheck === net) {
                            net.release("check")
                            wlCwCheck = null
                        }
                    }, CW_CHECK_HOLD_MS)
                }
            },
            onUnavailable = { fail() },
            onLost = { fail() },
        )
        refreshWireless()
    }

    private fun onCarWifiForget() {
        stopIfRunning()
        CarWifi(ctx).clear()
        wlCwCheck?.release("forget")
        wlCwCheck = null
        wlCwDraftSsid = null
        wlCwDraftPass = null
        wlCwResultText = ""
        refreshWireless()
    }

    private fun carBtGranted() =
        Build.VERSION.SDK_INT < 31 || ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** На Android 12+ перед выбором просим BLUETOOTH_CONNECT (имя устройства, доставка ACL); отказ выбор не блокирует. */
    private fun onCarPick() {
        if (!carBtGranted()) {
            wlAwaitingCarPermission = true
            host.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_CAR_BT)
            return
        }
        CarPairing.start(host)
    }

    /**
     * На Android 17+ без ACCESS_LOCAL_NETWORK LAN режется молча: сначала спрашиваем, старт - в onPermissionResult.
     * BLUETOOTH_CONNECT (Android 12+) и «Устройства поблизости» (Wi-Fi Direct) - для ветки A, без них беспровод всё равно стартует.
     */
    private fun onWirelessStart() {
        wlNoPermission = false
        val ask = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 37 && NetProbe.localNetworkGranted(ctx) != "granted") ask += Manifest.permission.ACCESS_LOCAL_NETWORK
        if (!carBtGranted()) ask += Manifest.permission.BLUETOOTH_CONNECT
        // ветка A: вход в Wi-Fi Direct-группу ГУ; без него беспровод стартует, но только веткой B
        val p2p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
        if (ctx.checkSelfPermission(p2p) != PackageManager.PERMISSION_GRANTED) {
            ask += p2p
            // Android 12 молча отклоняет FINE без COARSE в том же запросе
            if (p2p == Manifest.permission.ACCESS_FINE_LOCATION) ask += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (ask.isNotEmpty()) {
            wlAwaitingPermission = true
            host.requestPermissions(ask.toTypedArray(), REQ_LOCAL_NETWORK)
            return
        }
        startWireless()
    }

    private fun startWireless() {
        AppLog.i("кнопка «Ждать машину по Wi-Fi»")
        ctx.startForegroundService(Intent(ctx, BridgeService::class.java).setAction(BridgeService.ACTION_WIFI_B))
    }

    /** Старт бокса: после выбора бокса (само) и кнопкой «Подключить». */
    private fun onBoxStart() {
        AppLog.i("старт бокса из настроек")
        // BLUETOOTH_CONNECT (RFCOMM к боксу) + «Устройства поблизости» (вход в Wi-Fi бокса)
        val ask = ArrayList<String>()
        if (!carBtGranted()) ask += Manifest.permission.BLUETOOTH_CONNECT
        val wifi = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
        if (ctx.checkSelfPermission(wifi) != PackageManager.PERMISSION_GRANTED) {
            ask += wifi
            if (wifi == Manifest.permission.ACCESS_FINE_LOCATION) ask += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (ask.isNotEmpty()) {
            wlAwaitingBox = true
            host.requestPermissions(ask.toTypedArray(), REQ_LOCAL_NETWORK)
            return
        }
        startBoxService()
    }

    /** Разрешения прошивки: вход в Wi-Fi бокса и локальная сеть (панель на 192.168.1.101); Bluetooth не нужен. */
    private fun flashPermissions(): List<String> {
        val ask = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 37 && NetProbe.localNetworkGranted(ctx) != "granted") ask += Manifest.permission.ACCESS_LOCAL_NETWORK
        val wifi = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
        if (ctx.checkSelfPermission(wifi) != PackageManager.PERMISSION_GRANTED) {
            ask += wifi
            if (wifi == Manifest.permission.ACCESS_FINE_LOCATION) ask += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        return ask
    }

    private fun onFlashStart(target: BoxFlasher.Target) {
        AppLog.i("прошивка бокса из настроек: $target")
        wlNoPermission = false
        stopIfRunning()      // мост бокса дерётся за ту же сеть
        val ask = flashPermissions()
        if (ask.isNotEmpty()) {
            wlAwaitingFlash = target
            host.requestPermissions(ask.toTypedArray(), REQ_LOCAL_NETWORK)
            return
        }
        BoxFlasher.start(ctx, target)
        refreshWireless()
    }

    private fun keepScreenOn(on: Boolean) {
        if (on == wlKeepOn) return
        wlKeepOn = on
        val w = host.window
        if (on) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // --- карточка прошивальщика ---

    private fun buildFlasher(root: LinearLayout, fl: FlView) {
        val c = ctx
        val stock = fl.target == BoxFlasher.Target.STOCK
        val found = fl.boxName?.let { c.getString(R.string.fl_found, it) } ?: c.getString(R.string.fl_found_noname)
        fun button(label: Int, main: Boolean, action: () -> Unit) {
            val b = if (main) c.primaryButton(c.getString(label), heightDp = 60, sp = 17f) else c.outlineButton(c.getString(label), heightDp = 60, sp = 17f)
            root.addView(b.apply { setOnClickListener { action(); refreshWireless() } }, lp(MATCH, c.dp(60)))
        }
        fun cancel() = button(R.string.act_cancel, false) { BoxFlasher.cancel() }
        fun failCard(title: Int, sub: Int) = root.addView(flCard(R.color.warn, c.getString(title), c.getString(sub)), lp(MATCH, WRAP))
        when (fl.step) {
            BoxFlasher.Step.DOWNLOAD, BoxFlasher.Step.JOIN -> {
                val dl = fl.step == BoxFlasher.Step.DOWNLOAD
                root.addView(flCard(R.color.pri, c.getString(R.string.fl_t_search), c.getString(R.string.fl_t_search_sub)).apply {
                    addView(c.vbox(4).apply {
                        addView(stepRowOf(c.getString(R.string.fl_st_downloaded), if (dl) WlStepState.ACTIVE else WlStepState.DONE, null))
                        addView(stepRowOf(c.getString(R.string.fl_st_join), if (dl) WlStepState.WAIT else WlStepState.ACTIVE, null))
                    })
                }, lp(MATCH, WRAP))
                cancel()
            }
            BoxFlasher.Step.CONFIRM -> {
                root.addView(okRow(found), lp(MATCH, WRAP))
                root.addView(
                    flCard(
                        R.color.pri,
                        c.getString(if (stock) R.string.fl_t_confirm_stock else R.string.fl_t_confirm),
                        c.getString(if (stock) R.string.fl_confirm_stock_sub else R.string.fl_confirm_sub),
                    ),
                    lp(MATCH, WRAP),
                )
                button(if (stock) R.string.fl_btn_restore else R.string.fl_btn_flash, true) { BoxFlasher.confirm() }
                cancel()
            }
            BoxFlasher.Step.UPLOAD, BoxFlasher.Step.INSTALL, BoxFlasher.Step.REBOOT -> {
                val up = fl.step == BoxFlasher.Step.UPLOAD
                val inst = fl.step == BoxFlasher.Step.INSTALL
                root.addView(okRow(found), lp(MATCH, WRAP))
                root.addView(flCard(R.color.pri, c.getString(R.string.fl_t_flashing), c.getString(R.string.fl_flashing_sub)).apply {
                    addView(c.hbox().apply {
                        background = c.shape(c.clr(R.color.surf2), 4)
                        weightSum = 100f
                        addView(View(c).apply { background = c.shape(c.clr(R.color.pri), 4) }, lp(0, c.dp(8), fl.progress.toFloat()))
                        addView(View(c), lp(0, c.dp(8), (100 - fl.progress).toFloat()))
                    }, lp(MATCH, c.dp(8)))
                    addView(c.vbox(4).apply {
                        addView(stepRowOf(c.getString(R.string.fl_st_downloaded), WlStepState.DONE, null))
                        addView(stepRowOf(c.getString(R.string.fl_st_upload, fl.progress), if (up) WlStepState.ACTIVE else WlStepState.DONE, null))
                        addView(stepRowOf(c.getString(R.string.fl_st_install), if (up) WlStepState.WAIT else if (inst) WlStepState.ACTIVE else WlStepState.DONE, null))
                        addView(stepRowOf(c.getString(R.string.fl_st_reboot), if (up || inst) WlStepState.WAIT else WlStepState.ACTIVE, null))
                    })
                }, lp(MATCH, WRAP))
            }
            BoxFlasher.Step.FAIL_UPLOAD -> {
                failCard(R.string.fl_t_fail_upload, R.string.fl_fail_upload_sub)
                button(R.string.fl_btn_retry, true) { BoxFlasher.retry() }
                cancel()
            }
            BoxFlasher.Step.FAIL_NET -> {
                failCard(R.string.fl_t_fail_net, R.string.fl_fail_net_sub)
                button(R.string.fl_btn_retry, true) { BoxFlasher.retry() }
                cancel()
            }
            BoxFlasher.Step.WRONG -> {
                root.addView(flCard(R.color.warn, c.getString(R.string.fl_t_wrong), c.getString(R.string.fl_wrong_sub)).apply {
                    addView(wrongTable(fl))
                }, lp(MATCH, WRAP))
                button(R.string.fl_btn_close, false) { BoxFlasher.reset() }
            }
            BoxFlasher.Step.LOST -> {
                failCard(R.string.fl_t_lost, R.string.fl_lost_sub)
                button(R.string.fl_btn_recheck, true) { BoxFlasher.recheck() }
                cancel()
            }
            BoxFlasher.Step.IDLE, BoxFlasher.Step.DONE -> {}
        }
    }

    /** Карточка прошивальщика: точка и заголовок, подсказка; ступеньки и прочее дописывает вызывающий. */
    private fun flCard(dot: Int, title: String, sub: String): LinearLayout {
        val c = ctx
        return c.vbox(14).apply {
            background = wlCard()
            pad(c, 16, 16, 16, 16)
            addView(c.vbox(4).apply {
                addView(c.hbox(12).apply {
                    addView(View(c).apply { background = c.oval(c.clr(dot)) }, LinearLayout.LayoutParams(c.dp(12), c.dp(12)))
                    addView(c.text(title, 20f, 600))
                })
                addView(c.text(sub, 14f, 400, c.clr(R.color.on2)))
            })
        }
    }

    /** «Нужен / Этот бокс» по строкам Чип, Прошивка, Версия, Wi-Fi. Пустое - «не отвечает». */
    private fun wrongTable(fl: FlView): View {
        val c = ctx
        val w = fl.wrong.orEmpty()
        val none = c.getString(R.string.fl_no_answer)
        fun row(label: String, need: String, have: String?, check: Boolean, header: Boolean = false) = c.hbox(8).apply {
            minimumHeight = c.dp(32)
            val bad = check && !need.equals(have, true)
            val col = if (header) R.color.on2 else R.color.on
            addView(c.text(label, 14f, 500, c.clr(R.color.on2)), lp(0, WRAP, 0.8f))
            addView(c.text(need, 14f, if (header) 500 else 600, c.clr(col)), lp(0, WRAP, 1f))
            addView(c.text(if (header) have.orEmpty() else have?.takeIf { it.isNotEmpty() } ?: none, 14f, if (header) 500 else 600, c.clr(if (bad || (!header && have.isNullOrEmpty())) R.color.warn else col)), lp(0, WRAP, 1.2f))
        }
        return c.vbox(2).apply {
            addView(row("", c.getString(R.string.fl_col_need), c.getString(R.string.fl_col_this), false, header = true))
            addView(row(c.getString(R.string.fl_row_chip), "AK3918AN", w["platform"], true))
            addView(row(c.getString(R.string.fl_row_fw), "Suding", w["custom"], true))
            addView(row(c.getString(R.string.fl_row_ver), "—", w["system_version"], false))
            addView(row(c.getString(R.string.fl_row_wifi), "—", fl.boxName, false))
        }
    }

    private fun startBoxService() {
        ctx.startForegroundService(Intent(ctx, BridgeService::class.java).setAction(BridgeService.ACTION_BOX))
    }

    private companion object {
        /** Лот бокса на AliExpress, проверенный в Vezel (AK3918AN, прошивка suding). */
        const val BOX_BUY_URL = "https://ali.click/49vws1a"
        /** Тот же код, что MainActivity.REQ_LOCAL_NETWORK: результат попадает в её лог. */
        const val REQ_LOCAL_NETWORK = 37
        /** BLUETOOTH_CONNECT перед выбором машины (38 занят диалогом CDM, CarPairing.REQ_CAR_PAIR). */
        const val REQ_CAR_BT = 39
        /** Проверка Wi-Fi машины из настроек: сколько ждём одобрения и входа, и сколько держим сеть после входа. */
        const val CW_CHECK_TIMEOUT_MS = 60_000L
        const val CW_CHECK_HOLD_MS = 5_000L
        /** Как часто спрашиваем Bluetooth запомненного устройства и состояние точки доступа: тик экрана 500 мс для этого часто. */
        const val WL_POLL_MS = 3_000L
        class WlModeInfo(val mode: WlMode, val title: Int, val sub: Int, val icon: Int)
        val WL_MODES = listOf(
            WlModeInfo(WlMode.P2P, R.string.wl_mode_p2p, R.string.wl_mode_p2p_sub, R.drawable.ic_car_wifi),
            WlModeInfo(WlMode.CAR_WIFI, R.string.wl_mode_cw, R.string.wl_mode_cw_sub, R.drawable.ic_wifi),
            WlModeInfo(WlMode.HOTSPOT, R.string.wl_mode_hotspot, R.string.wl_mode_hotspot_sub, R.drawable.ic_status_wifi),
            WlModeInfo(WlMode.BOX, R.string.wl_mode_box, R.string.wl_mode_box_sub, R.drawable.ic_car_usb),
        )
    }
}
