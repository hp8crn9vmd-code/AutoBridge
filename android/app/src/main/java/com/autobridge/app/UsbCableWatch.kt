package com.autobridge.app

import android.app.NotificationChannel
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
 * power / USB state change it logs the cable state ([UsbCableProbe.logLine]) and, once per plug-in, explains in a
 * notification what is missing: the data lines or the head unit's switch to CarLife. Main thread only.
 */
object UsbCableWatch {
    private val main = Handler(Looper.getMainLooper())
    private var lastVerdict: UsbCableVerdict? = null
    private var verdictSinceMs = 0L
    private var notifiedThisPlug = false
    private var app: Context? = null
    private val recheck = Runnable { app?.let { check(it, "повторная проверка") } }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // the head unit needs a moment after the plug-in; a check right away would only see "charging"
            main.removeCallbacks(recheck)
            main.postDelayed(recheck, SETTLE_MS)
        }
    }
    private var registered = false

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (registered) return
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
        main.removeCallbacks(recheck)
        if (!registered) return
        registered = false
        try { ctx.applicationContext.unregisterReceiver(receiver) } catch (_: Exception) {}
    }

    /** Read, log on change, maybe notify. [reason] goes to the log only. */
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
            notifiedThisPlug = false
            cancel(app)
            return
        }
        if (notifiedThisPlug) return
        val busy = CarLifeState.running || BridgeService.alive
        val stable = now - verdictSinceMs
        val mac = CarProfile(app).btMac
        val decide = { near: Boolean ->
            if (UsbCableVerdict.worthNotice(v, s, near, stable, busy)) {
                notifiedThisPlug = true
                notify(app, v)
            } else if (v == UsbCableVerdict.DATA_NO_ACCESSORY && !busy && stable < NO_ACCESSORY_WAIT_MS) {
                main.removeCallbacks(recheck)
                main.postDelayed(recheck, NO_ACCESSORY_WAIT_MS - stable + 500)
            }
        }
        if (v == UsbCableVerdict.NO_DATA && mac != null && !s.poweredUsb) CarBtState.check(app, mac, decide) else decide(false)
    }

    private fun notify(ctx: Context, v: UsbCableVerdict) {
        val (title, text) = when (v) {
            UsbCableVerdict.NO_DATA -> R.string.usb_no_data_title to R.string.usb_no_data_text
            UsbCableVerdict.DATA_NO_ACCESSORY -> R.string.usb_no_aoa_title to R.string.usb_no_aoa_text
            else -> return
        }
        AppLog.i("USB КАБЕЛЬ: подсказка ${v.name}")
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.usb_hint_channel), NotificationManager.IMPORTANCE_DEFAULT))
        }
        ServiceNotices(ctx, CHANNEL).usbCable(ctx.getString(title), ctx.getString(text))
    }

    private fun cancel(ctx: Context) = ServiceNotices(ctx, CHANNEL).cancelUsbCable()

    private const val CHANNEL = "usb_hint"
    private const val SETTLE_MS = 2_500L
    private const val NO_ACCESSORY_WAIT_MS = 8_000L
}
