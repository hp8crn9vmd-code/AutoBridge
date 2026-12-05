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
 * Раздел «Эквалайзер» (этап 3 плана, ADR 0104): перенесён из SettingsSectionScreen без изменения поведения.
 * [body] - тело экрана раздела, сюда добавляются строки, как раньше.
 */
internal class EqualizerSection(private val ctx: Context, private val aa: AaPrefs, private val body: LinearLayout) {
    private val eqPresetBtns = ArrayList<Pair<TextView, EqPreset>>()
    private val eqBars = ArrayList<SeekBar>()
    private val eqValues = ArrayList<TextView>()
    private var eqPreBar: SeekBar? = null
    private var eqPreValue: TextView? = null
    private var eqUsbNote: TextView? = null

    fun build() {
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
        refresh()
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
        refresh()
    }

    private fun setEqBand(i: Int, v: Int) {
        val cur = aa.eq
        applyCustomEq(cur.copy(bands = cur.bands.toMutableList().also { it[i] = v }))
    }

    private fun setEqPreamp(v: Int) = applyCustomEq(aa.eq.copy(preamp = v))

    private fun pickEqPreset(p: EqPreset) {
        aa.eq = p.settings ?: aa.eqCustom
        aa.eqPreset = p
        refresh()
    }

    fun refresh() {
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

    private fun note(text: String, color: Int = R.color.on2): TextView =
        ctx.text(text, 13f, 400, ctx.clr(color)).also { body.addView(it, lp(WRAP, WRAP).margins(ctx, 8, 2, 8, 0)) }
}
