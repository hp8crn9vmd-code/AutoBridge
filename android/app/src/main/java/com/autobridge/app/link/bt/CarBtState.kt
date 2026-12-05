package com.autobridge.app.link.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.autobridge.app.link.car.CarMac

/**
 * Whether the phone is connected to the car over Bluetooth (A2DP or HEADSET), via public API: the hidden `BluetoothDevice.isConnected`
 * is not used. Needed by the "reconnect Bluetooth" check: the car ACL may have come before we started listening for carlife.
 */
object CarBtState {
    private const val PROXY_TIMEOUT_MS = 2_000L
    private val PROFILES = intArrayOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)

    /**
     * The [done] answer comes on the main thread, exactly once. [mac] - the chosen car's address; null (no car chosen) -
     * any device connected over A2DP or HEADSET will do. No BLUETOOTH_CONNECT permission or Bluetooth off - false.
     */
    @SuppressLint("MissingPermission")
    fun check(ctx: Context, mac: String?, done: (Boolean) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        val granted = Build.VERSION.SDK_INT < 31 || ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (adapter == null || !granted || !adapter.isEnabled) return done(false)
        try {
            if (mac == null) {      // no address needed: no proxy is brought up
                return done(PROFILES.any { adapter.getProfileConnectionState(it) == BluetoothAdapter.STATE_CONNECTED })
            }
        } catch (_: SecurityException) {
            return done(false)
        }

        // everything below is mutated only by the main thread: proxy callbacks are moved over via main.post
        var left = PROFILES.size
        var found = false
        var finished = false
        fun finish() {
            if (finished) return
            finished = true
            done(found)
        }
        fun oneDone(ok: Boolean) {
            if (ok) found = true
            if (--left == 0) finish()
        }
        main.postDelayed({ finish() }, PROXY_TIMEOUT_MS)      // the proxy may never connect
        for (profile in PROFILES) {
            val listener = object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                    val ok = try {
                        proxy.connectedDevices.any { CarMac.same(it.address, mac) }
                    } catch (_: SecurityException) {
                        false
                    }
                    try {
                        adapter.closeProfileProxy(p, proxy)
                    } catch (_: Exception) {
                    }
                    main.post { oneDone(ok) }
                }

                override fun onServiceDisconnected(p: Int) {}
            }
            val asked = try {
                adapter.getProfileProxy(ctx.applicationContext, listener, profile)
            } catch (_: SecurityException) {
                false
            }
            if (!asked) oneDone(false)
        }
    }
}
