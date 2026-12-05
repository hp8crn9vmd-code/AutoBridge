package com.autobridge.app

import android.app.Application
import com.autobridge.app.dex.ActivationToken
import com.autobridge.app.dex.VdmDesktop

/** Process start: the activation token from the PC must exist before the first ManualAccessLauncher command; there is no screen for it any more. */
class HeadswapApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // onCreate is called in every app process (main, :delegated); the VDM host flag is needed in each
        VdmDesktop.loadOptIn(this)
        // current() creates the token via a synchronous commit(): not on the main thread
        Thread({
            try {
                ActivationToken(this).current()
            } catch (e: Exception) {
                AppLog.e("токен активации не создан", e)
            }
        }, "activation-token").start()
    }
}
