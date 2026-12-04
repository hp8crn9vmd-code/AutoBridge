package com.autobridge.app.ui

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.autobridge.app.AppLocale
import com.autobridge.app.MainActivity
import com.autobridge.app.CarLifeState
import com.autobridge.app.R
import com.autobridge.app.dex.DexState

/**
 * Уведомление foreground-сервиса по Notification.dc.html: заголовок = состояние, текст = этапы, действие «Стоп».
 * Сервис только вызывает build(); пока он работает, тикер раз в секунду обновляет уведомление, если состояние изменилось.
 */
object HeadswapNotification {
    private val handler = Handler(Looper.getMainLooper())
    private var ticking = false
    private var lastKey = ""

    fun build(ctx: Context, channel: String, notifId: Int): Notification {
        val app = ctx.applicationContext
        val n = desktopFrom(app, channel)
        startTicker(app, channel, notifId)
        return n
    }

    /** Статус рабочего стола и действие «Стоп». */
    private fun desktopText(): String = DexState.error ?: "${DexState.status} · ${CarLifeState.status}"

    private fun desktopFrom(ctx: Context, channel: String): Notification {
        val loc = AppLocale.wrap(ctx)
        val text = desktopText()
        val stop = PendingIntent.getBroadcast(
            ctx, 2, Intent(ctx, StopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setColor(0xFFF2B33D.toInt())
            .setContentTitle(loc.getString(R.string.desk_notif_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setShowWhen(false)
            .setContentIntent(
                PendingIntent.getActivity(
                    ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .addAction(Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stop), loc.getString(R.string.action_stop), stop).build())
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    private fun startTicker(app: Context, channel: String, notifId: Int) {
        if (ticking) return
        ticking = true
        val nm = app.getSystemService(NotificationManager::class.java)
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!CarLifeState.running) {
                    ticking = false
                    lastKey = ""
                    return
                }
                val key = "desktop|${desktopText()}"
                if (key != lastKey) {
                    lastKey = key
                    nm.notify(notifId, desktopFrom(app, channel))
                }
                handler.postDelayed(this, 1000)
            }
        }, 1000)
    }
}

/** Кнопка «Стоп» в уведомлении: пометить остановку пользователем и отдать сервису ACTION_STOP. */
class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Actions.stopBridge(context)
    }
}
