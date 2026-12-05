package com.autobridge.app

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Разовые уведомления сервиса моста (не постоянное уведомление сессии): подсказки ожидания по воздуху, «пробую по
 * воздуху» после USB и «доступ к рабочему столу не активирован». Решение, когда показывать, остаётся в [BridgeService];
 * здесь только вид, нажатие и снятие. Вынесено без изменения id, кодов запроса и текстов (ADR 0109).
 */
internal class ServiceNotices(private val ctx: Context, private val channel: String) {
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)

    /** Вход в группу ГУ упёрся в выключенный Wi-Fi: включить Wi-Fi (панель Wi-Fi). */
    fun wifiOff() {
        val text = ctx.getString(R.string.wl_wifi_off_text)
        post(WIFI_OFF_ID, 4, Intent(Settings.Panel.ACTION_WIFI), ctx.getString(R.string.wl_wifi_off_title), text, bigText = text)
    }

    /** Авторежим ждёт 30 с, а ГУ нет: возможно, не в сети телефона (панель Wi-Fi). */
    fun wifiHint() = post(HINT_ID, 2, Intent(Settings.Panel.ACTION_WIFI),
        ctx.getString(R.string.wl_hint_title), ctx.getString(R.string.wl_hint_text))

    /** ГУ не открыла RFCOMM `carlife`: переподключить Bluetooth (настройки Bluetooth). */
    fun btHint() = post(BT_HINT_ID, 3, Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
        ctx.getString(R.string.wl_bt_hint_title), ctx.getString(R.string.wl_bt_hint_text))

    /** Кабель отключён, машина рядом по Bluetooth: ждём её по воздуху (открывает приложение, гаснет сама). */
    fun usbToAir(timeoutMs: Long) = post(USB_TO_AIR_ID, 5, Intent(ctx, MainActivity::class.java),
        ctx.getString(R.string.wl_usb_to_air_title), ctx.getString(R.string.wl_usb_to_air_text), timeoutMs = timeoutMs)

    /** Сессия рабочего стола не стартует: доступ не активирован ([msg] - причина, открывает приложение). */
    fun desktopNotActivated(msg: String) = post(DESKTOP_NOT_ACTIVATED_ID, 6,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        ctx.getString(R.string.desk_notif_title), msg, bigText = msg)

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
    }
}
