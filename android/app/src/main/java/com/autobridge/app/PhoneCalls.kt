package com.autobridge.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import com.autobridge.app.aa.CallStateSource
import java.util.concurrent.Executors

/**
 * Call state from TelephonyManager, as Baidu PhoneManager.MyPhoneStateListener: TelephonyCallback (needs
 * READ_PHONE_STATE). The number is not read (that is READ_CALL_LOG).
 */
class PhoneCalls(private val ctx: Context, private val enabled: Boolean) : CallStateSource {
    private val tm = ctx.getSystemService(TelephonyManager::class.java)
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "phone-calls").also { it.isDaemon = true } }
    private var callback: TelephonyCallback? = null

    override fun start(onState: (Int) -> Unit): Boolean {
        val granted = ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        AppLog.i("звонки: флажок ${if (enabled) "вкл" else "выкл"}, разрешение ${if (granted) "есть" else "нет"}")
        if (tm == null || !CallStateSource.shouldListen(enabled, Build.VERSION.SDK_INT, granted)) return false
        return try {
            val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) = onState(state)
            }
            tm.registerTelephonyCallback(exec, cb)
            callback = cb
            true
        } catch (e: Exception) {
            AppLog.e("звонки: подписка", e)
            false
        }
    }

    override fun stop() {
        val cb = callback ?: return
        callback = null
        try {
            tm?.unregisterTelephonyCallback(cb)
        } catch (e: Exception) {
            AppLog.e("звонки: отписка", e)
        }
        exec.shutdown()
    }
}
