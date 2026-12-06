package com.autobridge.app

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * One-off notifications of the bridge service (not the persistent session notification): over-the-air wait hints, "trying over
 * the air" after USB and "desktop access not activated". The decision when to show stays in [BridgeService];
 * here are only the look, the tap and the removal. Moved out without changing ids, request codes or texts (ADR 0109).
 */
internal class ServiceNotices(private val ctx: Context, private val channel: String) {
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)

    /** Joining the head-unit group hit Wi-Fi being off: turn Wi-Fi on (the Wi-Fi panel). */
    fun wifiOff() {
        val text = ctx.getString(R.string.wl_wifi_off_text)
        post(WIFI_OFF_ID, 4, Intent(Settings.Panel.ACTION_WIFI), ctx.getString(R.string.wl_wifi_off_title), text, bigText = text)
    }

    /** Auto mode has waited 30 s and there is no head unit: perhaps it is not on the phone network (the Wi-Fi panel). */
    fun wifiHint() = post(HINT_ID, 2, Intent(Settings.Panel.ACTION_WIFI),
        ctx.getString(R.string.wl_hint_title), ctx.getString(R.string.wl_hint_text))

    /** The head unit did not open the `carlife` RFCOMM: reconnect Bluetooth (Bluetooth settings). */
    fun btHint() = post(BT_HINT_ID, 3, Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
        ctx.getString(R.string.wl_bt_hint_title), ctx.getString(R.string.wl_bt_hint_text))

    /** The cable is unplugged and the car is near over Bluetooth: we wait for it over the air (opens the app, goes away by itself). */
    fun usbToAir(timeoutMs: Long) = post(USB_TO_AIR_ID, 5, Intent(ctx, MainActivity::class.java),
        ctx.getString(R.string.wl_usb_to_air_title), ctx.getString(R.string.wl_usb_to_air_text), timeoutMs = timeoutMs)

    /** The desktop session does not start: access is not activated ([msg] - the reason, opens the app). */
    fun desktopNotActivated(msg: String) = post(DESKTOP_NOT_ACTIVATED_ID, 6,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        ctx.getString(R.string.desk_notif_title), msg, bigText = msg)

    /** Cable diagnostics ([UsbCableWatch]): what is missing on the cable (opens the app). */
    fun usbCable(title: String, text: String) = post(USB_CABLE_ID, 7,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), title, text, bigText = text)

    fun cancelUsbCable() = nm.cancel(USB_CABLE_ID)
    fun cancelWifiHint() = nm.cancel(HINT_ID)
    fun cancelBtHint() = nm.cancel(BT_HINT_ID)
    fun cancelWifiOff() = nm.cancel(WIFI_OFF_ID)
    fun cancelUsbToAir() = nm.cancel(USB_TO_AIR_ID)
    fun cancelDesktopNotActivated() = nm.cancel(DESKTOP_NOT_ACTIVATED_ID)

    private fun post(id: Int, requestCode: Int, intent: Intent, title: String, text: String,
                     bigText: String? = null, timeoutMs: Long? = null) {
        val open = PendingIntent.getActivity(
            ctx, requestCode, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(title)
            .setContentText(text)
        if (bigText != null) b.setStyle(Notification.BigTextStyle().bigText(bigText))
        b.setContentIntent(open).setAutoCancel(true)
        if (timeoutMs != null) b.setTimeoutAfter(timeoutMs)
        nm.notify(id, b.build())
    }

    private companion object {
        const val HINT_ID = 2
        const val BT_HINT_ID = 3
        const val WIFI_OFF_ID = 4
        const val USB_TO_AIR_ID = 5
        const val DESKTOP_NOT_ACTIVATED_ID = 6
        const val USB_CABLE_ID = 7
    }
}
