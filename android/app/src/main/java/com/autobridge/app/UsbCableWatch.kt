package com.autobridge.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.autobridge.app.link.UsbCableProbe
import com.autobridge.app.link.UsbCableVerdict
import com.autobridge.app.link.bt.CarBtState
import com.autobridge.app.link.car.CarProfile

/**
 * Cable diagnostics while the app is open (ADR 0126, phase 2): on every scan without an accessory and on every
 * power / USB state change it logs the cable state ([UsbCableProbe.logLine]) and sets [hint], which the Home card shows
 * (design canvas CableAr / CableEn): what is missing, the data lines or the head unit's switch to CarLife.
 * [dismiss] hides it until the cable is unplugged; [recheck] reads the cable again at once. Main thread only.
 */
object UsbCableWatch {
    private val main = Handler(Looper.getMainLooper())
    private var lastVerdict: UsbCableVerdict? = null
    private var verdictSinceMs = 0L
    private var dismissedThisPlug = false

    /** What the Home card shows; null - nothing to say. Read through [visibleHint]. */
    @Volatile private var hint: UsbCableVerdict? = null

    /** The card's verdict, hidden while a session or an over-the-air wait runs. */
    fun visibleHint(): UsbCableVerdict? = if (CarLifeState.running || BridgeService.alive) null else hint

    /** The card's ×: hidden until the cable is unplugged. */
    fun dismiss() {
        dismissedThisPlug = true
        hint = null
        AppLog.i("USB КАБЕЛЬ: подсказка скрыта")
    }

    /** The card's "Check again". */
    fun recheck(ctx: Context) = check(ctx, "кнопка «проверить снова»")

    private var app: Context? = null
    private val recheckTick = Runnable { app?.let { check(it, "повторная проверка") } }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // the head unit needs a moment after the plug-in; a check right away would only see "charging"
            main.removeCallbacks(recheckTick)
            main.postDelayed(recheckTick, SETTLE_MS)
        }
    }
    private var registered = false

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (registered) return
        // 6.2.0 told about the cable in a notification on its own channel; the card replaced it
        try { ctx.getSystemService(NotificationManager::class.java).deleteNotificationChannel(OLD_CHANNEL) } catch (_: Exception) {}
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(UsbCableProbe.ACTION_USB_STATE)
        }
        try {
            ctx.applicationContext.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            registered = true
        } catch (e: Exception) {
            AppLog.e("USB кабель: подписка", e)
        }
    }

    fun stop(ctx: Context) {
        main.removeCallbacks(recheckTick)
        if (!registered) return
        registered = false
        try { ctx.applicationContext.unregisterReceiver(receiver) } catch (_: Exception) {}
    }

    /** Read, log on change, set [hint]. [reason] goes to the log only. */
    fun check(ctx: Context, reason: String) {
        val app = ctx.applicationContext
        val s = UsbCableProbe.read(app)
        val v = UsbCableVerdict.of(s)
        val now = SystemClock.elapsedRealtime()
        if (v != lastVerdict) {
            lastVerdict = v
            verdictSinceMs = now
            AppLog.i("${UsbCableProbe.logLine(s, v)} ($reason)")
        }
        if (v == UsbCableVerdict.NO_CABLE || v == UsbCableVerdict.OK) {
            dismissedThisPlug = false
            hint = null
            return
        }
        if (dismissedThisPlug) return
        val busy = CarLifeState.running || BridgeService.alive
        val stable = now - verdictSinceMs
        val mac = CarProfile(app).btMac
        val decide = { near: Boolean ->
            if (UsbCableVerdict.worthNotice(v, s, near, stable, busy)) {
                if (hint != v) AppLog.i("USB КАБЕЛЬ: подсказка ${v.name}")
                hint = v
            } else {
                hint = null
                if (v == UsbCableVerdict.DATA_NO_ACCESSORY && !busy && stable < NO_ACCESSORY_WAIT_MS) {
                    main.removeCallbacks(recheckTick)
                    main.postDelayed(recheckTick, NO_ACCESSORY_WAIT_MS - stable + 500)
                }
            }
        }
        if (v == UsbCableVerdict.NO_DATA && mac != null && !s.poweredUsb) CarBtState.check(app, mac, decide) else decide(false)
    }

    private const val OLD_CHANNEL = "usb_hint"
    private const val SETTLE_MS = 2_500L
    private const val NO_ACCESSORY_WAIT_MS = 8_000L
}
