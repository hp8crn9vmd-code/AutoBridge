package com.autobridge.app.link.car

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import com.autobridge.app.AppLog
import com.autobridge.app.link.diag.WLog

/**
 * Choosing the car via CompanionDeviceManager: a system dialog with a list of Bluetooth devices. The association gives the app
 * exemptions for starting a foreground service from the background, and the MAC and name are the filter for the ACL receiver ([CarAclReceiver]).
 *
 * API 33+: the result comes in a callback (onAssociationCreated) and is duplicated in onActivityResult (EXTRA_ASSOCIATION);
 * API 29-32: only onActivityResult (EXTRA_DEVICE), no association id. The write is idempotent: [store] does not write twice.
 */
object CarPairing {
    /** The startIntentSenderForResult code of the CDM dialog; MainActivity.onActivityResult catches the result. */
    const val REQ_CAR_PAIR = 38

    fun available(ctx: Context): Boolean =
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP) &&
            ctx.getSystemService(CompanionDeviceManager::class.java) != null

    /** The name chosen in our list: CDM on 33+ gives displayName, but on some firmware that is the MAC. */
    @Volatile private var pickedName: String? = null

    /**
     * First our own list of paired devices with names (the CDM system dialog shows everything around, often as bare MACs),
     * then CDM confirms the one chosen device (filter by address, singleDevice).
     */
    @SuppressLint("MissingPermission")
    fun start(activity: Activity) {
        if (!available(activity)) {
            WLog.ev(WLog.TRIGGER, "pair-fail", "err" to "unavailable")
            return
        }
        val bonded = try {
            activity.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
                .map { (try { it.name } catch (_: SecurityException) { null } ?: it.address) to it.address }
                .sortedBy { it.first.lowercase() }
        } catch (e: SecurityException) {
            emptyList()
        }
        if (bonded.isEmpty()) {
            WLog.ev(WLog.TRIGGER, "pair-list", "bonded" to 0)
            associate(activity, null, null)      // no permission or no paired devices: the system dialog as is
            return
        }
        android.app.AlertDialog.Builder(activity)
            .setTitle(
                if (WlModePrefs(activity).mode == WlMode.BOX) com.autobridge.app.R.string.wl_box_pick
                else com.autobridge.app.R.string.wl_car_pick
            )
            .setItems(bonded.map { it.first }.toTypedArray()) { _, i -> associate(activity, bonded[i].second, bonded[i].first) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun associate(activity: Activity, mac: String?, name: String?) {
        val cdm = activity.getSystemService(CompanionDeviceManager::class.java) ?: return
        pickedName = name
        val filter = BluetoothDeviceFilter.Builder().apply { if (mac != null) setAddress(mac) }.build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(mac != null)
            .build()
        try {
            cdm.associate(request, activity.mainExecutor, ModernCallback(activity))
            WLog.ev(WLog.TRIGGER, "pair-start", "api" to Build.VERSION.SDK_INT)
        } catch (e: Exception) {
            AppLog.e("CDM associate", e)
            WLog.ev(WLog.TRIGGER, "pair-fail", "err" to e.javaClass.simpleName)
        }
    }

    /** The CDM dialog result from MainActivity.onActivityResult(REQ_CAR_PAIR). */
    fun onResult(ctx: Context, resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            WLog.ev(WLog.TRIGGER, "pair-cancel", "code" to resultCode)
            return
        }
        val info = data.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
        if (info != null) {
            saveFromInfo(ctx, info)
            return
        }
        val dev = device(data)
        if (dev == null) {
            WLog.ev(WLog.TRIGGER, "pair-fail", "err" to "no-device")
            return
        }
        // the name is read with BLUETOOTH_CONNECT (31+); without it SecurityException, the name is then not shown
        val name = try { dev.name } catch (_: SecurityException) { null }
        store(ctx, dev.address, name, -1)
    }

    /** Forget the car: remove the CDM association, clear the profile, disable the trigger. */
    fun forget(ctx: Context) {
        val profile = CarProfile(ctx)
        val mac = profile.btMac
        val id = profile.cdmAssociationId
        val cdm = ctx.getSystemService(CompanionDeviceManager::class.java)
        if (cdm != null) {
            @Suppress("DEPRECATION")
            try {
                if (mac != null) {
                    try { cdm.stopObservingDevicePresence(mac.uppercase()) } catch (_: Exception) {}
                }
                if (id >= 0) cdm.disassociate(id)
                else if (mac != null) cdm.disassociate(mac.uppercase())
            } catch (e: Exception) {
                WLog.ev(WLog.TRIGGER, "forget-fail", "err" to e.javaClass.simpleName)
            }
        }
        profile.clear()
        observed = false
        CarProfile.enableTrigger(ctx, false)
        WLog.ev(WLog.TRIGGER, "forgot", "dev" to WLog.maskMac(mac), "cdm" to id)
    }

    private fun saveFromInfo(ctx: Context, info: AssociationInfo) {
        val mac = info.deviceMacAddress?.toString()
        if (mac == null) {
            WLog.ev(WLog.TRIGGER, "pair-fail", "err" to "no-mac")
            return
        }
        store(ctx, mac, info.displayName?.toString(), info.id)
    }

    /** Store the car and enable the trigger. A repeat (callback and onActivityResult) is silently skipped. */
    private fun store(ctx: Context, mac: String, name: String?, id: Int) {
        val profile = CarProfile(ctx)
        val sameMac = CarMac.same(profile.btMac, mac)
        // the same MAC and either the same id or a new one without an id (the onActivityResult path after the callback): already stored
        if (sameMac && (id == -1 || id == profile.cdmAssociationId)) return
        val keepId = if (sameMac && id == -1) profile.cdmAssociationId else id
        // another car was chosen: remove the old association, otherwise orphaned associations pile up on 33+
        val oldId = profile.cdmAssociationId
        if (oldId >= 0 && oldId != keepId) {
            try {
                ctx.getSystemService(CompanionDeviceManager::class.java)?.disassociate(oldId)
            } catch (e: Exception) {
                WLog.ev(WLog.TRIGGER, "forget-fail", "err" to e.javaClass.simpleName)
            }
        }
        // the name from our list is more reliable than CDM's displayName (some firmware puts the MAC there)
        profile.save(mac, pickedName ?: name ?: if (sameMac) profile.btName else null, keepId)
        CarProfile.enableTrigger(ctx, true)
        WLog.ev(WLog.TRIGGER, "paired", "dev" to WLog.maskMac(mac), "cdm" to id)
        observe(ctx, mac)
    }

    /**
     * Existing pairings (made before CarPresenceService existed) start observing on the next app opening; the CDM call
     * is idempotent, so it is made at most once per process.
     */
    fun ensureObserving(ctx: Context) {
        if (observed) return
        val mac = CarProfile(ctx).btMac ?: return
        observed = true
        observe(ctx, mac)
    }

    @Volatile private var observed = false

    /**
     * Device presence: CDM binds [CarPresenceService] when the car appears (ADR 0126), a second trigger next to ACL.
     * REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE is declared; a firmware that still refuses gets a log line only.
     */
    @Suppress("DEPRECATION")
    private fun observe(ctx: Context, mac: String) {
        val cdm = ctx.getSystemService(CompanionDeviceManager::class.java) ?: return
        try {
            cdm.startObservingDevicePresence(mac.uppercase())
            WLog.ev(WLog.TRIGGER, "presence", "ok" to true)
        } catch (e: Exception) {
            WLog.ev(WLog.TRIGGER, "presence", "ok" to false, "err" to e.javaClass.simpleName)
        }
    }

    @Suppress("DEPRECATION")
    private fun device(data: Intent): BluetoothDevice? =
        data.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE, BluetoothDevice::class.java)

    private fun launch(activity: Activity, sender: IntentSender) {
        try {
            activity.startIntentSenderForResult(sender, REQ_CAR_PAIR, null, 0, 0, 0)
        } catch (e: IntentSender.SendIntentException) {
            WLog.ev(WLog.TRIGGER, "pair-fail", "err" to e.javaClass.simpleName)
        }
    }

    /** The dialog comes through onAssociationPending, the ready association through onAssociationCreated. */
    private class ModernCallback(private val activity: Activity) : CompanionDeviceManager.Callback() {
        override fun onAssociationPending(intentSender: IntentSender) = launch(activity, intentSender)

        override fun onAssociationCreated(associationInfo: AssociationInfo) = saveFromInfo(activity, associationInfo)

        override fun onFailure(error: CharSequence?) {
            WLog.ev(WLog.TRIGGER, "pair-fail", "err" to "callback")
        }
    }

}
