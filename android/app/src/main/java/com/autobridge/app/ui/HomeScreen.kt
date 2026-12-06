package com.autobridge.app.ui

import android.animation.ObjectAnimator
import android.graphics.Typeface
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.autobridge.app.AppTheme
import com.autobridge.app.CarLifeState
import com.autobridge.app.MainActivity
import com.autobridge.app.R
import com.autobridge.app.UsbCableWatch
import com.autobridge.app.link.UsbCableVerdict
import com.autobridge.app.aa.AaPrefs
import com.autobridge.app.aa.BridgeMode
import com.autobridge.app.update.Updater

/**
 * "Ready to drive" home screen (Main.dc.html): six states, stages, buttons; an update banner at the top.
 * In "Own launcher" mode the same skeleton with other stages, texts and buttons (DesktopHomeLogic).
 */
class HomeScreen(host: MainActivity) : Screen(host) {
    private val root = ctx.vbox()
    override val view: View get() = root

    private val updBox = ctx.vbox()
    private var updKey: String? = null
    private val heroBox = ctx.vbox(14)
    /** Cable card (design canvas CableAr / CableEn, ADR 0126): what is missing on the cable; hidden when nothing is. */
    private val cableBox = ctx.vbox(12).apply { visibility = View.GONE }
    private var lastCable: UsbCableVerdict? = null
    private val stagesBox = ctx.vbox()
    private val footer = ctx.vbox(4)
    /** "Video: HU asks / applied / measured" card (VideoReport); hidden without a session. */
    private val reportCard = ctx.card(24).apply { visibility = View.GONE }
    private var lastReport: com.autobridge.app.VideoReport? = null
    private var lastDesk: DesktopHomeState? = null
    private var desktopMode = false
    /** "Own launcher" badge to the right of the title; visible only in DESKTOP mode. */
    private val modeChip: TextView = ctx.text(ctx.getString(R.string.bm_own_launcher), 12f, 600, ctx.clr(R.color.on2)).apply {
        background = ctx.shape(ctx.clr(R.color.surf2), 8)
        pad(ctx, 8, 3, 8, 3)
        visibility = View.GONE
    }
    private var activation: PhoneActivationBlock? = null
    private val rings = ArrayList<ObjectAnimator>()

    init {
        val c = ctx
        val header = c.hbox().apply {
            // the logo, "AutoBridge" and the gear are not mirrored in RTL (the owner 07.11, per the Arabic mockup)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            pad(c, 20, 8, 8, 0)
            val chip = FrameLayout(c).apply {
                background = c.shape(c.clr(R.color.pri), 10)
                addView(c.icon(R.drawable.ic_logo, 22, c.clr(R.color.onpri)), FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER))
            }
            addView(chip, lp(c.dp(32), c.dp(32)))
            addView(c.text("AutoBridge", 22f, 600).apply { letterSpacing = -0.01f }, lp(WRAP, WRAP).margins(c, 10))
            addView(modeChip, lp(WRAP, WRAP).margins(c, 8))
            addView(View(c), lp(0, 1, 1f))
            addView(c.iconButton(R.drawable.ic_settings, c.clr(R.color.on2), c.getString(R.string.home_settings)).apply {
                setOnClickListener { host.showSettings() }
            })
        }
        root.addView(header, c.lpDp(MATCH, 64))

        val body = c.vbox(12).apply { pad(c, 16, 8, 16, 8) }
        body.addView(updBox, lp(MATCH, WRAP))
        body.addView(heroBox, lp(MATCH, WRAP))
        body.addView(cableBox, lp(MATCH, WRAP))
        body.addView(c.card(24).apply { pad(c, 0, 6, 0, 6); addView(stagesBox, lp(MATCH, WRAP)) }, lp(MATCH, WRAP))
        body.addView(reportCard, lp(MATCH, WRAP))
        root.addView(ScrollView(c).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(body, ViewGroup.LayoutParams(MATCH, WRAP))
        }, lp(MATCH, 0, 1f))

        footer.pad(c, 16, 16, 16, 24)
        root.addView(footer, lp(MATCH, WRAP))
    }

    override fun onShow() {
        lastDesk = null
        lastCable = null
        updKey = null
        syncMode()
        tick()
    }

    /** The mode actually applied (below Android 13 "Own launcher" is Android Auto); the header badge follows it. */
    private fun syncMode() {
        desktopMode = BridgeMode.effective(AaPrefs(ctx).bridgeMode, Build.VERSION.SDK_INT) == BridgeMode.DESKTOP
        modeChip.visibility = if (desktopMode) View.VISIBLE else View.GONE
    }

    override fun onPermissionResult() {
        activation?.onPermissionResult()
    }


    override fun onHide() {
        rings.forEach { it.cancel() }
        rings.clear()
    }

    override fun tick() {
        refreshUpdate()
        syncMode()
        tickDesktop()
        tickReport()
    }

    private fun tickReport() {
        val r = com.autobridge.app.CarLifeState.report
        if (r == lastReport) return
        lastReport = r
        renderReport(r)
    }

    /** Three columns: what the car asked for, what was applied, what is actually running; below - discrepancies in words. */
    private fun renderReport(r: com.autobridge.app.VideoReport?) {
        val c = ctx
        reportCard.removeAllViews()
        if (r == null) { reportCard.visibility = View.GONE; return }
        reportCard.visibility = View.VISIBLE
        reportCard.pad(c, 16, 14, 16, 14)
        reportCard.addView(c.text(c.getString(R.string.vr_title), 16f, 600), lp(MATCH, WRAP))
        fun row(label: String, vararg cells: String, head: Boolean = false) = c.hbox(8).apply {
            pad(c, 0, 6, 0, 0)
            addView(c.text(label, 13f, if (head) 600 else 500, c.clr(R.color.on2)), lp(0, WRAP, 1.1f))
            for (cell in cells) addView(c.text(cell, 13f, if (head) 600 else 400, c.clr(if (head) R.color.on2 else R.color.on)),
                lp(0, WRAP, 1f))
        }
        fun size(w: Int, h: Int) = if (w > 0 && h > 0) "${w}×$h" else "—"
        fun n(v: Int) = if (v > 0) "$v" else "—"
        reportCard.addView(row("", c.getString(R.string.vr_requested), c.getString(R.string.vr_applied), c.getString(R.string.vr_measured), head = true))
        reportCard.addView(row(c.getString(R.string.vr_size), size(r.reqW, r.reqH), size(r.appW, r.appH), "—"))
        reportCard.addView(row(c.getString(R.string.vr_fps), n(r.reqFps), n(r.appFps),
            if (r.measFps < 0) "—" else "%.1f".format(java.util.Locale.ROOT, r.measFps)))
        reportCard.addView(row(c.getString(R.string.vr_bitrate), "—", if (r.appKbps > 0) "${"%.1f".format(java.util.Locale.ROOT, r.appKbps / 1000.0)} Mb/s" else "—",
            if (r.measKbps < 0) "—" else "${"%.1f".format(java.util.Locale.ROOT, r.measKbps / 1000.0)} Mb/s"))
        reportCard.addView(row(c.getString(R.string.vr_encoder), "", r.encoder ?: "—", ""))
        for (note in r.notes()) {
            val text = when (note) {
                com.autobridge.app.VideoReport.Note.ERROR -> c.getString(R.string.vr_note_error, r.error ?: "")
                com.autobridge.app.VideoReport.Note.SIZE_DIFFERS -> c.getString(R.string.vr_note_size)
                com.autobridge.app.VideoReport.Note.FPS_CAPPED -> c.getString(R.string.vr_note_fps_capped)
                com.autobridge.app.VideoReport.Note.FPS_LOW -> c.getString(R.string.vr_note_fps_low)
                com.autobridge.app.VideoReport.Note.DROPS -> c.getString(R.string.vr_note_drops, r.dropped)
                com.autobridge.app.VideoReport.Note.BACKLOG -> c.getString(R.string.vr_note_backlog, r.backlogMs)
                com.autobridge.app.VideoReport.Note.LINK_SLOW -> c.getString(R.string.vr_note_link_slow, r.maxWriteMs)
                com.autobridge.app.VideoReport.Note.PLACEHOLDER -> c.getString(R.string.vr_note_placeholder)
            }
            val warn = note == com.autobridge.app.VideoReport.Note.ERROR || note == com.autobridge.app.VideoReport.Note.BACKLOG ||
                note == com.autobridge.app.VideoReport.Note.LINK_SLOW
            reportCard.addView(c.text("• $text", 13f, 400, c.clr(if (warn) R.color.warn else R.color.on2)).apply { pad(c, 0, 8, 0, 0) },
                lp(MATCH, WRAP))
        }
    }

    /** "Version X available" banner: not while connecting to the car; the cross hides it until the next version. */
    private fun refreshUpdate() {
        val c = ctx
        val rel = if (CarLifeState.running) null else Updater.banner(c)
        val key = if (rel == null) "" else "${rel.version}|${Updater.step}|${Updater.progress}"
        if (key == updKey) return
        updKey = key
        updBox.removeAllViews()
        if (rel == null) {
            updBox.visibility = View.GONE
            return
        }
        updBox.visibility = View.VISIBLE
        val sub = when (Updater.step) {
            Updater.Step.DOWNLOADING -> c.getString(R.string.upd_status_downloading, rel.version, Updater.progress)
            Updater.Step.INSTALLING -> c.getString(R.string.upd_status_installing)
            else -> c.getString(R.string.upd_banner_sub)
        }
        val row = c.hbox(14).apply {
            pad(c, 16, 10, 4, 10)
            background = c.rippleBg(c.shape(c.clr(R.color.surf), 20), 20)
            isClickable = true
            setOnClickListener { Updater.start(host) }
        }
        row.addView(c.icon(R.drawable.ic_download, 24, c.clr(R.color.acc)))
        row.addView(c.vbox(2).apply {
            addView(c.text(c.getString(R.string.upd_status_available, rel.version), 16f, 600))
            addView(c.text(sub, 14f, 400, c.clr(R.color.on2)))
        }, lp(0, WRAP, 1f))
        row.addView(c.iconButton(R.drawable.ic_close, c.clr(R.color.on2), c.getString(R.string.upd_later)).apply {
            setOnClickListener {
                Updater.dismiss(c, rel.version)
                refreshUpdate()
            }
        })
        updBox.addView(row, lp(MATCH, WRAP))
    }



    private fun tickDesktop() {
        val st = DesktopHomeStatus.current(ctx)
        val cable = UsbCableWatch.visibleHint()
        if (st == lastDesk && cable == lastCable) return
        lastDesk = st
        lastCable = cable
        renderCable(cable)
        renderDesktop(st)
    }

    /** The cable card: icon tile, title, text, ×; two numbered steps; "Check again". Warning tone, as the mockup. */
    private fun renderCable(v: UsbCableVerdict?) {
        val c = ctx
        cableBox.removeAllViews()
        val res = when (v) {
            UsbCableVerdict.NO_DATA -> intArrayOf(R.drawable.ic_cable_off, R.string.usb_no_data_title, R.string.usb_no_data_text,
                R.string.usb_no_data_s1, R.string.usb_no_data_s2)
            UsbCableVerdict.DATA_NO_ACCESSORY -> intArrayOf(R.drawable.ic_cable_wait, R.string.usb_no_aoa_title, R.string.usb_no_aoa_text,
                R.string.usb_no_aoa_s1, R.string.usb_no_aoa_s2)
            else -> null
        }
        if (res == null) {
            cableBox.visibility = View.GONE
            return
        }
        val warn = c.clr(R.color.warn)
        fun alpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)
        cableBox.visibility = View.VISIBLE
        cableBox.background = c.shape(c.clr(R.color.warnc), 22, alpha(warn, 0x47), 1)
        cableBox.pad(c, 16, 16, 16, 16)
        cableBox.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        val indent = 52
        cableBox.addView(c.hbox(12).apply {
            gravity = Gravity.TOP
            addView(FrameLayout(c).apply {
                background = c.shape(alpha(warn, 0x24), 12)
                addView(c.icon(res[0], 22, warn), FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER))
            }, lp(c.dp(40), c.dp(40)))
            addView(c.vbox(4).apply {
                addView(c.text(c.getString(res[1]), 16f, 700, c.clr(R.color.onwarnc)))
                addView(c.text(c.getString(res[2]), 13f, 400, c.clr(R.color.onwarnc)).apply { lineHeight = c.dp(20) })
            }, lp(0, WRAP, 1f))
            addView(FrameLayout(c).apply {
                background = c.rippleBg(null, 10)
                isClickable = true
                isFocusable = true
                contentDescription = c.getString(R.string.usb_hide)
                addView(c.icon(R.drawable.ic_close, 16, c.clr(R.color.on2)), FrameLayout.LayoutParams(c.dp(16), c.dp(16), Gravity.CENTER))
                setOnClickListener {
                    UsbCableWatch.dismiss()
                    lastDesk = null
                    tick()
                }
            }, lp(c.dp(32), c.dp(32)))
        }, lp(MATCH, WRAP))
        cableBox.addView(c.vbox(8).apply {
            pad(c, indent, 0, 0, 0)
            for ((i, step) in listOf(res[3], res[4]).withIndex()) {
                addView(c.hbox(8).apply {
                    gravity = Gravity.TOP
                    addView(c.text("${i + 1}", 13f, 700, warn))      // Western digits in both languages, as the rest of the app
                    addView(c.text(c.getString(step), 13f, 400, c.clr(R.color.on)).apply { lineHeight = c.dp(19) }, lp(0, WRAP, 1f))
                }, lp(MATCH, WRAP))
            }
        }, lp(MATCH, WRAP))
        cableBox.addView(c.hbox().apply {
            pad(c, indent, 0, 0, 0)
            addView(c.text(c.getString(R.string.usb_check_again), 14f, 600, c.clr(R.color.onwarnc)).apply {
                gravity = Gravity.CENTER
                pad(c, 16, 0, 16, 0)
                background = c.rippleBg(c.shape(alpha(warn, 0x2E), 12), 12)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    UsbCableWatch.recheck(c)
                    lastDesk = null
                    tick()
                }
            }, lp(WRAP, c.dp(40)))
        }, lp(MATCH, WRAP))
    }

    /** "Own launcher": the hero card and stages are the same as Android Auto, the bottom buttons are its own. */
    private fun renderDesktop(st: DesktopHomeState) {
        val c = ctx
        onHide()
        renderHero(st.tone, st.icon, st.title.get(c), st.sub.get(c), null)
        renderStages(cableStage(lastCable)?.let { listOf(it) + st.stages } ?: st.stages)
        footer.removeAllViews()
        for (b in st.buttons) {
            footer.addView(
                when (b) {
                    DesktopButton.ACTIVATE -> c.primaryButton(c.getString(R.string.home_desk_btn_activate), R.drawable.ic_key).apply { setOnClickListener { activate() } }
                    DesktopButton.STOP -> c.outlineButton(c.getString(R.string.home_desk_btn_stop), R.drawable.ic_stop).apply { setOnClickListener { Actions.stopBridge(c) } }
                    DesktopButton.DIAG -> c.tonalButton(c.getString(R.string.diag_home_btn)).apply { setOnClickListener { host.showDiag() } }
                },
            )
        }
    }

    /** The same flow as the onboarding ACTIVATE step and the block in "Mode": PhoneActivationBlock without display (embedded), the button is here. */
    private fun activate() {
        val block = activation ?: PhoneActivationBlock(host, embedded = true).also { activation = it }
        block.activateNow()
    }

    /** Hero card: tone, icon in a circle, single-line title, subtitle and an optional [note] line. */
    private fun renderHero(tone: Tone, icon: HeroIcon, title: String, sub: String, note: String?) {
        val c = ctx
        val night = c.isNight
        val (bgRes, fgRes, onFgRes, textRes) = when (tone) {
            Tone.PRI -> listOf(R.color.pric, R.color.pri, R.color.onpri, if (night) R.color.on else R.color.acc)
            Tone.OK -> listOf(R.color.okc, R.color.ok, R.color.onok, if (night) R.color.on else R.color.ok)
            Tone.WARN -> listOf(R.color.warnc, R.color.warn, R.color.warnc, if (night) R.color.on else R.color.warn)
            Tone.ERR -> listOf(R.color.errc, R.color.err, R.color.onerr, if (night) R.color.on else R.color.err)
        }
        heroBox.removeAllViews()
        heroBox.background = c.shape(c.clr(bgRes), 28)
        heroBox.pad(c, 20, 20, 20, 20)
        val iconRes = when (icon) {
            HeroIcon.POWER -> R.drawable.ic_power
            HeroIcon.PLUG -> R.drawable.ic_plug
            HeroIcon.CAR -> R.drawable.ic_car
            HeroIcon.CAR_USB -> R.drawable.ic_car_usb
            HeroIcon.CAR_WIFI -> R.drawable.ic_car_wifi
            HeroIcon.REFRESH -> R.drawable.ic_refresh
            HeroIcon.ALERT -> R.drawable.ic_alert
            HeroIcon.KEY -> R.drawable.ic_key
        }
        // icon in a circle on the left, single-line title on the right; subtitle below at full width
        heroBox.addView(c.hbox(12).apply {
            addView(FrameLayout(c).apply {
                background = c.oval(c.clr(fgRes))
                addView(c.icon(iconRes, 24, c.clr(onFgRes)), FrameLayout.LayoutParams(c.dp(24), c.dp(24), Gravity.CENTER))
            }, lp(c.dp(44), c.dp(44)))
            addView(c.text(title, 20f, 600, c.clr(textRes)).apply {
                letterSpacing = -0.015f
                lineHeight = c.dp(26)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, lp(0, WRAP, 1f))
        }, lp(MATCH, WRAP))
        heroBox.addView(c.vbox(6).apply {
            addView(c.text(sub, 16f, 400).apply { lineHeight = c.dp(22) })
            note?.let { addView(c.text(it, 14f, 400, c.clr(R.color.on2))) }
        }, lp(MATCH, WRAP))
    }

    /** The "Cable" stage mirrors the card: first in the list while the card is shown. */
    private fun cableStage(v: UsbCableVerdict?): Pair<UiText, Pair<StageState, UiText>>? {
        val meta = when (v) {
            UsbCableVerdict.NO_DATA -> R.string.usb_stage_no_data
            UsbCableVerdict.DATA_NO_ACCESSORY -> R.string.usb_stage_no_aoa
            else -> return null
        }
        return UiText.Res(R.string.usb_stage) to (StageState.PAUSE to UiText.Res(meta))
    }

    private fun renderStages(stages: List<Pair<UiText, Pair<StageState, UiText>>>) {
        val c = ctx
        stagesBox.removeAllViews()
        for ((label, sm) in stages) stagesBox.addView(stageRow(label.get(c), sm.first, sm.second.get(c)), c.lpDp(MATCH, 52))
    }


    /** Resource string with <b>: bold is drawn with the app font (Golos 700), not synthetic BOLD. */
    private fun boldText(res: Int): CharSequence {
        val c = ctx
        val out = SpannableString(c.getText(res))
        for (sp in out.getSpans(0, out.length, StyleSpan::class.java)) {
            if (sp.style == Typeface.BOLD) {
                out.setSpan(TypefaceSpan(c.sans(700)), out.getSpanStart(sp), out.getSpanEnd(sp), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.removeSpan(sp)
            }
        }
        return out
    }


    private fun stageRow(label: String, state: StageState, meta: String): View {
        val c = ctx
        val row = c.hbox(14).apply { pad(c, 20, 0, 20, 0) }
        row.addView(stageIcon(state), lp(c.dp(28), c.dp(28)))
        row.addView(c.text(label, 16f, 500, c.clr(if (state == StageState.PEND) R.color.on2 else R.color.on)), lp(0, WRAP, 1f))
        val metaColor = when (state) {
            StageState.ERR -> R.color.err
            StageState.PAUSE -> R.color.warn
            StageState.TODO, StageState.ACTIVE -> R.color.acc
            else -> R.color.on2
        }
        row.addView(c.text(meta, 14f, 500, c.clr(metaColor)))
        return row
    }

    private fun stageIcon(state: StageState): View {
        val c = ctx
        val box = FrameLayout(c)
        fun glyph(res: Int, tint: Int) = box.addView(c.icon(res, 16, tint), FrameLayout.LayoutParams(c.dp(16), c.dp(16), Gravity.CENTER))
        when (state) {
            StageState.DONE -> { box.background = c.oval(c.clr(R.color.ok)); glyph(R.drawable.ic_check, c.clr(R.color.onok)) }
            StageState.ACTIVE -> {
                val ring = ImageView(c).apply { setImageResource(AppTheme.res(R.drawable.ic_ring_active)) }
                box.addView(ring, FrameLayout.LayoutParams(c.dp(28), c.dp(28)))
                box.addView(View(c).apply { background = c.oval(c.clr(R.color.pri)) }, FrameLayout.LayoutParams(c.dp(8), c.dp(8), Gravity.CENTER))
                rings.add(ObjectAnimator.ofFloat(ring, View.ROTATION, 0f, 360f).apply {
                    duration = 1400
                    repeatCount = ObjectAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    start()
                })
            }
            StageState.PAUSE -> { box.background = c.oval(c.clr(R.color.warnc)); glyph(R.drawable.ic_pause, c.clr(R.color.warn)) }
            StageState.ERR -> { box.background = c.oval(c.clr(R.color.err)); glyph(R.drawable.ic_close, c.clr(R.color.onerr)) }
            StageState.TODO -> {
                box.background = c.oval(c.clr(R.color.pri))
                box.addView(c.text("!", 16f, 700, c.clr(R.color.onpri)).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(MATCH, MATCH))
            }
            StageState.PEND -> box.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke(c.dp(2), c.clr(R.color.line))
            }
        }
        return box
    }
}
