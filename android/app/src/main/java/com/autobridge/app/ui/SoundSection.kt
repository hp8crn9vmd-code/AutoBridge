package com.autobridge.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.autobridge.app.AppLog
import com.autobridge.app.MainActivity
import com.autobridge.app.R
import com.autobridge.app.aa.AaPrefs
import com.autobridge.app.aa.CallStateSource
import com.autobridge.app.aa.MicMode
import com.autobridge.app.aa.MusicRate
import com.autobridge.app.aa.NavChannel
import com.autobridge.app.dex.DelegatedDesktopAccess
import com.autobridge.app.dex.DesktopAudioAccess

/**
 * Раздел настроек «Звук» (этап 3 плана, ADR 0104): звук по USB, вход в эквалайзер, подсказки навигации, частота
 * музыки, микрофон и звонки. Перенесён из SettingsSectionScreen без изменения поведения; общие для экрана вещи
 * (подпись [note] и поле-выпадашка [pickField]) приходят от него.
 */
internal class SoundSection(
    private val host: MainActivity,
    private val aa: AaPrefs,
    private val body: LinearLayout,
    private val note: (String, Int) -> TextView,
    private val pickField: (String, () -> List<String>, () -> Int, (Int) -> Unit) -> SettingsSectionScreen.PickField,
) {
    private val ctx: Context = host
    private val micRows = HashMap<MicMode, RadioRow>()
    private var musicPick: SettingsSectionScreen.PickField? = null
    private val navChannelRows = LinkedHashMap<NavChannel, RadioRow>()
    private var micNote: TextView? = null
    private var eqEntrySub: TextView? = null
    private var eqEntryRow: View? = null
    private var callsRow: ToggleRow? = null
    private var callsAwaitingPermission = false

    fun dismiss() {
        musicPick?.dismiss()
    }

    fun build() {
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
        note(c.getString(R.string.set_music_rate_note), R.color.on2)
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
    fun refreshUsbAudio() {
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
    fun onPermissionResult() {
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

    fun refreshEqEntry() {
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
    /** Поле «Частота музыки». */
    private fun musicRateField(): SettingsSectionScreen.PickField {
        val rates = MusicRate.values()
        return pickField(ctx.getString(R.string.set_music_rate), { rates.map { ctx.getString(it.titleRes) } }, { rates.indexOf(aa.musicRate) }) {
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

    fun refreshMic() {
        val note = micNote ?: return
        for ((m, row) in micRows) row.setSelected(aa.micMode == m)
        val missing = ctx.micMissing(aa)
        note.text = if (missing) ctx.getString(R.string.mic_no_permission) else ""
        note.visibility = if (missing) View.VISIBLE else View.GONE
    }

    // --- марка автомобиля (на экране «Режим», в режиме Android Auto) ---
    private companion object {
        /** READ_PHONE_STATE при включении «Сообщать ГУ о звонках»; тот же код, что MainActivity.REQ_PHONE_STATE (лог результата). */
        const val REQ_PHONE_STATE = 40
    }
}
