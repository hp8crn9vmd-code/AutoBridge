package com.autobridge.app.link.car

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.autobridge.app.BuildConfig

/**
 * The car chosen by the user: the head unit's Bluetooth device and the CompanionDeviceManager association. Lives in a separate
 * prefs file. The trigger (the ACL receiver, [CarAclReceiver]) is on only while a car is chosen and the build has the wireless beta.
 */
class CarProfile(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("car_profile", Context.MODE_PRIVATE)

    /** The MAC as it came from the system (case varies; compare with [CarMac.same]). */
    val btMac: String? get() = sp.getString("btMac", null)

    val btName: String? get() = sp.getString("btName", null)

    /** The CDM association id (API 33+); -1 - none (on API 29-32 no id is issued, the association is by MAC). */
    val cdmAssociationId: Int get() = sp.getInt("cdmAssociationId", -1)

    val isSet: Boolean get() = btMac != null

    /**
     * How this car connects over the air. Tied to [btMac]: another car or a reset - UNKNOWN again.
     * Not written without a chosen car.
     */
    var connMode: CarConnMode
        get() = if (!isSet) CarConnMode.UNKNOWN else CarConnMode.entries.firstOrNull { it.name == sp.getString("connMode", null) } ?: CarConnMode.UNKNOWN
        set(v) {
            if (isSet) sp.edit().putString("connMode", v.name).apply()
        }

    fun save(mac: String, name: String?, associationId: Int) {
        val ed = sp.edit()
        if (!CarMac.same(btMac, mac)) ed.remove("connMode")
        ed.putString("btMac", mac).putString("btName", name).putInt("cdmAssociationId", associationId).apply()
    }

    fun clear() {
        sp.edit().clear().apply()
    }

    companion object {
        /** Enable/disable the ACL receiver. Enabled only if a car is chosen and the build has the wireless beta. */
        fun enableTrigger(ctx: Context, on: Boolean) {
            val enable = on && BuildConfig.WIRELESS_BETA && CarProfile(ctx).isSet
            ctx.packageManager.setComponentEnabledSetting(
                component(ctx),
                if (enable) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }

        /** The receiver state for the report. DEFAULT = as in the manifest (enabled=false), i.e. off. */
        fun triggerEnabled(ctx: Context): Boolean =
            ctx.packageManager.getComponentEnabledSetting(component(ctx)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

        private fun component(ctx: Context) = ComponentName(ctx, CarAclReceiver::class.java)
    }
}
