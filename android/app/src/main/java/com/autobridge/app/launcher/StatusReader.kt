package com.autobridge.app.launcher

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.telephony.TelephonyManager
import com.autobridge.app.AppLocale
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Rail and status line: time, network, Bluetooth, Wi-Fi and the phone's media volume. Nothing is tappable. */
data class StatusInfo(
    val time: String = "--:--", val date: String = "", val net: String = NetLabel.NONE,
    /** Afternoon: "PM" in the "Medium" rail at 12 h ([LauncherSpec.clockAmPm]). */
    val pm: Boolean = false,
    /** Cellular signal level 0..4 for the bars in the rail; -1 - not a cellular network or level unknown. */
    val signal: Int = -1,
    val bluetooth: Boolean = false, val wifi: Boolean = false, val volume: Int = 0,
    /** The phone's own charge 0..100; -1 - unknown (the icon is not drawn). */
    val battery: Int = -1, val charging: Boolean = false,
)

internal object StatusReader {
    // digits are always Latin (also with Arabic): Locale.ROOT, day names in the app language
    private val dateDm = DateTimeFormatter.ofPattern("dd.MM", Locale.ROOT)
    private val dateMd = DateTimeFormatter.ofPattern("MM.dd", Locale.ROOT)

    /** "16.11" or "11.16" ([LauncherPrefs.dateMdy]); the weekday is added by [read]. */
    fun formatDate(now: LocalDateTime, mdy: Boolean): String = now.format(if (mdy) dateMd else dateDm)

    fun read(ctx: Context, twelveHour: Boolean = false, dateMdy: Boolean = false, now: LocalDateTime = LocalDateTime.now()): StatusInfo {
        val battery = BatteryLogic.read(ctx)
        return StatusInfo(
            time = ClockFormat.format(now, twelveHour),
            pm = now.hour >= 12,
            date = weekday(now.dayOfWeek, appLocale(ctx)) + " " + formatDate(now, dateMdy),
            net = network(ctx),
            signal = signal(ctx),
            bluetooth = runCatching { ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true }
                .getOrDefault(false),
            wifi = runCatching { ctx.getSystemService(WifiManager::class.java)?.isWifiEnabled == true }.getOrDefault(false),
            volume = runCatching { ctx.getSystemService(AudioManager::class.java)?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0 }
                .getOrDefault(0),
            battery = battery.percent,
            charging = battery.charging,
        )
    }

    /** App language: ctx here is applicationContext, on Android 10-12 it knows the chosen language only via [AppLocale.wrap]. */
    private fun appLocale(ctx: Context): Locale = AppLocale.wrap(ctx).resources.configuration.locales[0]

    private fun weekday(d: DayOfWeek, locale: Locale): String =
        d.getDisplayName(TextStyle.SHORT, locale).replaceFirstChar { it.uppercase() }

    /** Mobile network in the status (Wi-Fi has its own icon): the network type even with Wi-Fi active, as on head units. */
    private fun network(ctx: Context): String = NetLabel.cellular(cellularType(ctx))

    /** Mobile signal level 0..4; -1 - no network (no SIM, airplane mode): then the icon is not drawn. */
    private fun signal(ctx: Context): Int {
        val level = runCatching { ctx.getSystemService(TelephonyManager::class.java)?.signalStrength?.level }.getOrNull()
        return level?.coerceIn(0, 4) ?: -1
    }

    /** The network type needs READ_PHONE_STATE; without it the label defaults to "4G". */
    private fun cellularType(ctx: Context): Int? {
        if (ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching { ctx.getSystemService(TelephonyManager::class.java)?.dataNetworkType }.getOrNull()
    }
}
