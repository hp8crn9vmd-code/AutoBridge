package com.autobridge.app

import android.app.Activity
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import com.autobridge.app.ui.Actions
import com.autobridge.app.ui.UiPrefs

/**
 * The car plugged in (USB_ACCESSORY_ATTACHED): start the bridge in the background with no window on the phone
 * (ADR 0117). Android delivers this event only to an activity; this one has no UI and finishes in onCreate.
 * The app window opens only when it is needed: setup not done yet, or no permission for the accessory.
 */
class UsbAttachActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val usb = getSystemService(UsbManager::class.java)
        val acc = accessory(intent) ?: usb?.accessoryList?.firstOrNull()
        val setUp = UiPrefs(this).onboardingDone
        AppLog.i("== USB_ACCESSORY_ATTACHED (фон): ${acc?.let { MainActivity.describe(it) } ?: "аксессуара нет"} " +
            "permission=${acc != null && usb?.hasPermission(acc) == true} setup=$setUp")
        if (acc != null && setUp && usb?.hasPermission(acc) == true) {
            Actions.scan(applicationContext, "USB подключён (фон)")
        } else {
            // the window is needed: forward the same event, MainActivity handles it as before
            startActivity(Intent(intent).setClass(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }

    @Suppress("DEPRECATION")
    private fun accessory(i: Intent?): UsbAccessory? = when {
        i == null -> null
        Build.VERSION.SDK_INT >= 33 -> i.getParcelableExtra(UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        else -> i.getParcelableExtra(UsbManager.EXTRA_ACCESSORY)
    }
}
