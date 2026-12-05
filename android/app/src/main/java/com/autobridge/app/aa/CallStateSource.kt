package com.autobridge.app.aa

/** Phone call state (on the device - PhoneCalls over TelephonyManager; in JVM tests - a stub). */
interface CallStateSource {
    /** Subscription: [onState] gets TelephonyManager.CALL_STATE_* (0 IDLE, 1 RINGING, 2 OFFHOOK). false = failed (no permission). */
    fun start(onState: (Int) -> Unit): Boolean

    fun stop()

    object NONE : CallStateSource {
        override fun start(onState: (Int) -> Unit) = false
        override fun stop() = Unit
    }

    companion object {
        /** The API from which TelephonyCallback requires READ_PHONE_STATE; below it PhoneStateListener works without permission. */
        const val PERMISSION_SDK = 31

        /** Whether to listen to telephony: the "Tell the HU about calls" checkbox is on and (on API 31+) READ_PHONE_STATE is granted. */
        fun shouldListen(enabled: Boolean, sdk: Int, permissionGranted: Boolean) =
            enabled && (sdk < PERMISSION_SDK || permissionGranted)

        const val IDLE = 0
        const val RINGING = 1
        const val OFFHOOK = 2
    }
}
