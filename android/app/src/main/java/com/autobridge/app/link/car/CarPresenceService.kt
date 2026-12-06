package com.autobridge.app.link.car

import android.annotation.TargetApi
import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.os.Build
import com.autobridge.app.AppLog
import com.autobridge.app.link.diag.WLog

/**
 * The system-held auto-start trigger (ADR 0126): CompanionDeviceManager binds this service when the chosen car
 * ([CarProfile], associated by [CarPairing]) appears or disappears. It replaces what root projects do with privileged
 * boot services: the system itself wakes AutoBridge for the car, without root, a boot receiver or a resident process.
 * Feeds the same path as the ACL receiver ([CarAclReceiver.onLink]); duplicates are dropped there ([LinkDedup]).
 */
class CarPresenceService : CompanionDeviceService() {

    @Deprecated("Replaced by onDevicePresenceEvent on API 36")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        if (Build.VERSION.SDK_INT >= 36) return      // onDevicePresenceEvent covers it
        report(associationInfo.deviceMacAddress?.toString(), true)
    }

    @Deprecated("Replaced by onDevicePresenceEvent on API 36")
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        if (Build.VERSION.SDK_INT >= 36) return
        report(associationInfo.deviceMacAddress?.toString(), false)
    }

    @TargetApi(36)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        val up = when (event.event) {
            DevicePresenceEvent.EVENT_BT_CONNECTED, DevicePresenceEvent.EVENT_BLE_APPEARED -> true
            DevicePresenceEvent.EVENT_BT_DISCONNECTED, DevicePresenceEvent.EVENT_BLE_DISAPPEARED -> false
            else -> return
        }
        val id = event.associationId
        val mac = CarProfile(this).takeIf { it.cdmAssociationId == id }?.btMac
        if (mac == null) {
            WLog.ev(WLog.TRIGGER, "presence-other", "id" to id)
            return
        }
        report(mac, up)
    }

    private fun report(mac: String?, up: Boolean) {
        try {
            CarAclReceiver.onLink(this, up, mac, CarAclReceiver.SOURCE_PRESENCE)
        } catch (e: Exception) {
            AppLog.e("CDM presence", e)
        }
    }
}
