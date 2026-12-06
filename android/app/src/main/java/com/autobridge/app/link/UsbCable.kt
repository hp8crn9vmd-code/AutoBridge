package com.autobridge.app.link

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.BatteryManager

/**
 * What the USB cable is doing, read from user space only (ADR 0126, phase 2): no kernel gadget control, just the
 * sticky battery and USB state broadcasts and the accessory list. Root projects reset the USB gadget in the kernel;
 * AutoBridge instead tells the user which part is missing: the data lines, the head unit's CarLife switch, or the
 * accessory permission.
 */
data class UsbCableState(
    /** Phone is charging from the cable (any plug type: car ports often report AC). */
    val powered: Boolean,
    /** Charging from a USB host (SDP): the port has data lines. */
    val poweredUsb: Boolean,
    /** USB data link is up (UsbManager USB_STATE "connected"). */
    val dataConnected: Boolean,
    /** The phone's USB function is configured by the host (USB_STATE "configured"). */
    val configured: Boolean,
    /** The phone is in accessory (AOA) mode or an accessory is listed. */
    val accessory: Boolean,
    /** The listed accessory has our permission. */
    val permission: Boolean,
)

enum class UsbCableVerdict {
    /** Not plugged in: nothing to say. */
    NO_CABLE,
    /** Charging, but no data link: charge-only cable, charge-only port, or a wall charger. */
    NO_DATA,
    /** Data link up, but the head unit has not switched the phone to CarLife (AOA). */
    DATA_NO_ACCESSORY,
    /** CarLife accessory is there, but AutoBridge has no permission for it. */
    NO_PERMISSION,
    /** Accessory with permission: the normal path. */
    OK;

    companion object {
        fun of(s: UsbCableState): UsbCableVerdict = when {
            s.accessory && s.permission -> OK
            s.accessory -> NO_PERMISSION
            s.dataConnected -> DATA_NO_ACCESSORY
            s.powered -> NO_DATA
            else -> NO_CABLE
        }

        /**
         * Is it worth telling the user (a notification) rather than only logging? [NO_DATA] from an AC-type plug is
         * also what a wall charger looks like, so it counts only when the chosen car is near over Bluetooth
         * ([carNear]) or the power comes from a USB host. [DATA_NO_ACCESSORY] counts once it lasted [stableMs] ≥ 8 s
         * (the head unit needs a few seconds to switch). Never during a session or an over-the-air wait ([busy]).
         */
        fun worthNotice(v: UsbCableVerdict, s: UsbCableState, carNear: Boolean, stableMs: Long, busy: Boolean): Boolean =
            !busy && when (v) {
                NO_DATA -> carNear || s.poweredUsb
                DATA_NO_ACCESSORY -> stableMs >= 8_000L
                else -> false
            }
    }
}

object UsbCableProbe {
    /** The sticky broadcast with USB data state; hidden in the SDK but readable by any app. */
    const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"

    fun read(ctx: Context): UsbCableState {
        val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val usbState = try {
            ctx.registerReceiver(null, IntentFilter(ACTION_USB_STATE), Context.RECEIVER_NOT_EXPORTED)
        } catch (_: Exception) {
            null
        }
        val usb = ctx.getSystemService(UsbManager::class.java)
        val acc = usb?.accessoryList?.firstOrNull()
        return UsbCableState(
            powered = plugged == BatteryManager.BATTERY_PLUGGED_AC || plugged == BatteryManager.BATTERY_PLUGGED_USB,
            poweredUsb = plugged == BatteryManager.BATTERY_PLUGGED_USB,
            dataConnected = usbState?.getBooleanExtra("connected", false) == true,
            configured = usbState?.getBooleanExtra("configured", false) == true,
            accessory = acc != null || usbState?.getBooleanExtra("accessory", false) == true,
            permission = acc != null && usb.hasPermission(acc),
        )
    }

    /** One log line for the diagnostics (tools/logdiag_rules.json marker "usb_cable"); Russian like all log strings (ADR 0016). */
    fun logLine(s: UsbCableState, v: UsbCableVerdict): String =
        "USB КАБЕЛЬ: питание=${if (!s.powered) "нет" else if (s.poweredUsb) "usb" else "ac"} " +
            "данные=${yn(s.dataConnected)} настроен=${yn(s.configured)} аксессуар=${yn(s.accessory)} " +
            "разрешение=${yn(s.permission)} вывод=${v.name}"

    private fun yn(b: Boolean) = if (b) "да" else "нет"
}
