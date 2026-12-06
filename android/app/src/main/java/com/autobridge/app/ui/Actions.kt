package com.autobridge.app.ui

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.autobridge.app.MainActivity
import com.autobridge.app.AppLocale
import com.autobridge.app.AppLog
import com.autobridge.app.BridgeService
import com.autobridge.app.CarLifeState
import com.autobridge.app.R
import com.autobridge.app.aa.PhoneMicCapture
import com.autobridge.app.aa.TranscodeSelfCheck

/**
 * Actions that used to live directly in MainActivity (UI buttons and intent commands):
 * USB scan, bridge service start/stop, HU server start, diagnostics.
 */
object Actions {

    /** Scan: show and log all accessory fields; without permission - request it; with permission - start the service. */
    fun scan(ctx: Context, reason: String) {
        val usb = ctx.getSystemService(UsbManager::class.java)
        AppLog.i("сканирование ($reason)")
        val list = usb.accessoryList
        if (list == null || list.isEmpty()) {
            AppLog.i("аксессуар не найден (getAccessoryList=${if (list == null) "null" else "[]"})")
            CarLifeState.accessory = "не найден"
            CarLifeState.status = "ждём аксессуар"
            com.autobridge.app.UsbCableWatch.check(ctx, reason)
            return
        }
        for ((i, acc) in list.withIndex()) {
            AppLog.i("аксессуар[$i]: ${MainActivity.describe(acc)} hasPermission=${usb.hasPermission(acc)}")
            val isBaidu = acc.manufacturer == "Baidu" && acc.model == "CarLife"
            AppLog.i("  строки Baidu/CarLife: ${if (isBaidu) "да" else "НЕТ (другие строки, смотри выше)"}")
        }
        val acc = list[0]
        CarLifeState.accessory = MainActivity.describe(acc)
        if (usb.hasPermission(acc)) {
            startBridge(ctx)
        } else {
            AppLog.i("прошу разрешение на аксессуар")
            val pi = PendingIntent.getBroadcast(
                ctx, 0, Intent(MainActivity.ACTION_PERMISSION).setPackage(ctx.packageName),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            usb.requestPermission(acc, pi)
        }
    }

    fun startBridge(ctx: Context) {
        AppLog.i("запускаю сервис")
        ctx.startForegroundService(Intent(ctx, BridgeService::class.java))
    }

    fun stopBridge(ctx: Context) {
        AppLog.i("кнопка Стоп")
        ctx.startForegroundService(Intent(ctx, BridgeService::class.java).setAction(BridgeService.ACTION_STOP))
    }

    fun transcodeTest(ctx: Context, opts: String) = TranscodeSelfCheck.run(ctx, opts)

    /** Phone microphone check without a car: 2 s of AudioRecord, log how many bytes (around 64000 expected) and the peak. */
    fun micTest(ctx: Context) {
        val app = ctx.applicationContext
        Thread({
            val m = PhoneMicCapture(app)
            var bytes = 0L
            val ok = m.start { bytes += it.size }
            AppLog.i("mic_test: старт=$ok (RECORD_AUDIO ${if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) "есть" else "НЕТ"})")
            if (ok) {
                Thread.sleep(2000)
                m.stop()
                Thread.sleep(300)
                AppLog.i("mic_test: за 2 с получено $bytes Б (ждём около 64000)")
            }
        }, "mic-test").start()
    }
}
