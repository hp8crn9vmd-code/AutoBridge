package com.autobridge.app.link.car

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.autobridge.app.AppLog
import com.autobridge.app.BridgeService
import com.autobridge.app.BuildConfig
import com.autobridge.app.link.bt.CarBtState
import com.autobridge.app.link.diag.WLog

/**
 * Wireless auto-start by the service: the shared path of the ACL receiver ([CarAclReceiver]) and the app opening ([onOpen]; in all
 * modes: the box at once, the others if the car is connected over Bluetooth).
 */
object CarAutoStart {
    /** [action] - [BridgeService.ACTION_BOX_AUTO] or [BridgeService.ACTION_WIFI_B_AUTO]. */
    fun send(context: Context, action: String) {
        try {
            context.startForegroundService(Intent(context, BridgeService::class.java).setAction(action))
        } catch (e: Exception) {      // ForegroundServiceStartNotAllowedException etc.: a start from the background without exemptions is forbidden
            AppLog.e("автостарт: старт сервиса", e)
            WLog.ev(WLog.TRIGGER, "fgs-fail", "err" to e.javaClass.simpleName)
        }
    }

    /**
     * From MainActivity.onResume (in the foreground). After a force stop the ACL does not come a second time. The box drops Bluetooth
     * right after Wi-Fi comes up, so [BridgeService.ACTION_BOX_AUTO] is sent at once. "Not running" = no service
     * ([BridgeService.alive]): [BridgeService.onBoxAuto] breaks nothing during a running connect or session anyway, but with
     * a live service in the re-arm pause it would reset the failure counter. Other modes: the car is connected over Bluetooth
     * ([CarBtState.check]) - send [BridgeService.ACTION_WIFI_B_AUTO], as on ACL_CONNECTED; otherwise nothing.
     */
    fun onOpen(context: Context) {
        if (!BuildConfig.WIRELESS_BETA) return
        val prefs = WlModePrefs(context)
        val car = CarProfile(context)
        if (WlPolicy.boxOpenStart(prefs.mode, car.isSet, BridgeService.alive, prefs.boxMuted)) {
            if (!permissionsGranted(context)) return
            WLog.ev(WLog.TRIGGER, "box-auto-open")
            send(context, BridgeService.ACTION_BOX_AUTO)
        } else if (WlPolicy.carOpenCheck(prefs.mode, car.isSet, BridgeService.alive, prefs.carMuted)) {
            // CarBtState checks BLUETOOTH_CONNECT itself (without it near=false); joining the car Wi-Fi is not needed to start the wait
            val app = context.applicationContext
            CarBtState.check(app, car.btMac) { near ->
                WLog.ev(WLog.TRIGGER, "car-auto-open", "near" to near)
                // an ACL or the cable may have come while we checked: a live service is left alone
                if (near && !BridgeService.alive) send(app, BridgeService.ACTION_WIFI_B_AUTO)
            }
        }
    }

    /** The same ones the "Connect" button asks for: BLUETOOTH_CONNECT (31+) and joining the box Wi-Fi. */
    private fun permissionsGranted(ctx: Context): Boolean {
        fun ok(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val wifi = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
        return (Build.VERSION.SDK_INT < 31 || ok(Manifest.permission.BLUETOOTH_CONNECT)) && ok(wifi)
    }
}
