package com.autobridge.app.link.car

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.autobridge.app.AppLog
import com.autobridge.app.BridgeService
import com.autobridge.app.BuildConfig
import com.autobridge.app.link.diag.WLog

/**
 * The auto-start trigger: ACL_CONNECTED/DISCONNECTED of the chosen car ([CarProfile]) start and stop the Wi-Fi wait;
 * in [WlMode.BOX] mode ACL_CONNECTED starts connecting to the box (unless muted by "Stop"), ACL_DISCONNECTED does nothing.
 * Disabled in the manifest (enabled=false), enabled by [CarProfile.enableTrigger] when a car is chosen. Other devices are ignored.
 * On Android 12+ without BLUETOOTH_CONNECT the system does not deliver these broadcasts. CDM presence
 * ([CarPresenceService], ADR 0126) feeds the same [onLink] as a second, system-held trigger.
 */
class CarAclReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != BluetoothDevice.ACTION_ACL_CONNECTED && action != BluetoothDevice.ACTION_ACL_DISCONNECTED) return
        onLink(context, action == BluetoothDevice.ACTION_ACL_CONNECTED, device(intent)?.address, SOURCE_ACL)
    }

    @Suppress("DEPRECATION")
    private fun device(intent: Intent): BluetoothDevice? =
        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)

    companion object {
        const val SOURCE_ACL = "acl"
        const val SOURCE_PRESENCE = "presence"

        /** The phone has many other devices (headphones, watch): log at most once a minute. */
        private val ignoreLog = MinInterval(60_000L) { SystemClock.elapsedRealtime() }

        /** ACL and CDM presence ([CarPresenceService]) report the same trip: the second report is dropped. */
        private val dedup = LinkDedup()

        /**
         * The shared trigger path: [connected] - the car's link came up or went down, [addr] - its Bluetooth address,
         * [source] - [SOURCE_ACL] or [SOURCE_PRESENCE] (for the log).
         */
        fun onLink(context: Context, connected: Boolean, addr: String?, source: String) {
            if (!BuildConfig.WIRELESS_BETA) return
            val mac = CarProfile(context).btMac ?: return
            AppLog.init(context)      // the broadcast may bring the process up before the activity and the service
            if (!CarMac.same(addr, mac)) {
                if (source == SOURCE_ACL && ignoreLog.tryAcquire()) WLog.ev(WLog.TRIGGER, "ignore", "up" to connected)
                return
            }
            if (!dedup.accept(connected, SystemClock.elapsedRealtime())) {
                WLog.ev(WLog.TRIGGER, "dup", "src" to source, "up" to connected)
                return
            }
            // BOX mode: the remembered device is the box; ACL starts connecting to it, not the car wait; there is no cancel by ACL
            val prefs = WlModePrefs(context)
            val cmd = WlPolicy.aclCmd(prefs.mode, connected)
            val now = System.currentTimeMillis()
            val prevSeen = prefs.boxSeenMs
            if (prefs.mode == WlMode.BOX) prefs.boxSeenMs = now
            if (connected) {
                WLog.ev(WLog.TRIGGER, "$source-connected", "dev" to WLog.maskMac(addr), "cmd" to cmd?.name)
                if (cmd == AclCmd.BOX_AUTO) {
                    if (!WlPolicy.boxAutoStart(prefs.boxMuted, prevSeen, now)) {
                        WLog.ev(WLog.TRIGGER, "box-muted", "gapMs" to now - prevSeen)
                        return
                    }
                    prefs.boxMuted = false
                } else prefs.carMuted = false      // a new trip clears "Stop"
                val svc = if (cmd == AclCmd.BOX_AUTO) BridgeService.ACTION_BOX_AUTO else BridgeService.ACTION_WIFI_B_AUTO
                CarAutoStart.send(context, svc)
            } else {
                WLog.ev(WLog.TRIGGER, "$source-disconnected", "dev" to WLog.maskMac(addr), "cmd" to cmd?.name)
                if (cmd == null) return      // box: there is no cancel by ACL
                // no service - nothing to stop; a startService of an idle service from the background is not needed
                if (!BridgeService.alive) return
                val svc = BridgeService.ACTION_WIFI_B_AUTO_OFF
                try {
                    context.startService(Intent(context, BridgeService::class.java).setAction(svc))
                } catch (e: Exception) {
                    AppLog.e("ACL: отбой сервису", e)
                    WLog.ev(WLog.TRIGGER, "fgs-fail", "err" to e.javaClass.simpleName, "action" to "off")
                }
            }
        }
    }
}
