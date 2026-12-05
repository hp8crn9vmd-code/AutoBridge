package com.autobridge.app.ui

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.autobridge.app.AppLog
import com.autobridge.app.R
import com.autobridge.app.aa.AaPrefs
import com.autobridge.app.dex.DelegatedDesktopAccess

/** Everything to enable before a trip: order, texts, "already done" autodetection. Shared by onboarding and the checklist. */
enum class StepId(val key: String) {
    /** Mode selection (was: Android Auto or own launcher). AutoBridge has one mode, the step is not shown. */
    MODE("mode"),

    /** Own launcher only: Android developer mode (needed for "Wireless debugging"). */
    DEVMODE("devmode"),

    /** Own launcher only: AutoBridge activation via "Wireless debugging" (PhoneActivationBlock). */
    ACTIVATE("activate"),
    NOTIF("notif"),
    BACKGROUND("background"),
    MIC("mic"),
    BLUETOOTH("bluetooth"),
    LOCATION("location"),
    FIRST("first"),

    /** Car selection: community-verified settings (CarPreset). The last step; experienced users skip it. */
    CAR("car"),
}

/**
 * Step texts - resource ids (hint/extra may be missing). The step body is either a numbered list (string-array [list]),
 * or a paragraph ([body], car selection step). Turned into strings by the UI: ctx.getString, the list - via [listItems].
 */
class StepInfo(
    val id: StepId,
    val title: Int,
    val list: Int?,
    val body: Int?,
    val hint: Int?,
    val primary: Int,
    val extra: Int?,
    val skip: Int,
    /** Short name for the checklist. */
    val short: Int,
) {
    /** List items; on the background step the "Autostart" items (3-4) exist only on Xiaomi. */
    fun listItems(ctx: Context, xiaomi: Boolean = Readiness.isXiaomi()): List<String> {
        val all = list?.let { ctx.resources.getStringArray(it).toList() } ?: return emptyList()
        return if (id == StepId.BACKGROUND && !xiaomi) all.take(2) else all
    }
}

object Readiness {
    val STEPS: List<StepInfo> = listOf(
        StepInfo(
            StepId.NOTIF, R.string.step_notif_title, R.array.step_notif_list, null, R.string.step_notif_hint,
            R.string.onb_allow, null, R.string.onb_later, R.string.step_notif_short,
        ),
        StepInfo(
            StepId.BACKGROUND, R.string.step_background_title, R.array.step_background_list, null, null,
            R.string.step_background_primary, R.string.step_background_extra, R.string.onb_already_done, R.string.step_background_short,
        ),
        StepInfo(
            StepId.MIC, R.string.step_mic_title, R.array.step_mic_list, null, R.string.step_mic_hint,
            R.string.onb_allow, null, R.string.onb_later, R.string.step_mic_short,
        ),
        StepInfo(
            StepId.BLUETOOTH, R.string.step_bluetooth_title, R.array.step_bluetooth_list, null, R.string.step_bluetooth_hint,
            R.string.step_bluetooth_primary, null, R.string.onb_already_done, R.string.step_bluetooth_short,
        ),
        StepInfo(
            StepId.LOCATION, R.string.step_location_title, R.array.step_location_list, null, R.string.step_location_hint,
            R.string.step_location_primary, null, R.string.onb_already_done, R.string.step_location_short,
        ),
        StepInfo(
            StepId.FIRST, R.string.step_first_title, R.array.step_first_list, null, R.string.step_first_hint,
            R.string.step_first_primary, null, R.string.onb_back, R.string.step_first_short,
        ),
        StepInfo(
            StepId.CAR, R.string.step_car_title, null, R.string.step_car_body, null,
            R.string.car_apply, null, R.string.onb_skip, R.string.step_car_short,
        ),
    )

    /** Mode selection and launcher path steps: not in [STEPS], so the checklist and the Android Auto path stay as before. */
    val EXTRA_STEPS: List<StepInfo> = listOf(
        StepInfo(
            StepId.MODE, R.string.step_mode_title, null, R.string.step_mode_subtitle, null,
            R.string.step_mode_primary, null, R.string.onb_back, R.string.step_mode_short,
        ),
        StepInfo(
            StepId.DEVMODE, R.string.step_devmode_title, R.array.step_devmode_list, null, R.string.step_devmode_hint,
            R.string.step_devmode_primary, null, R.string.onb_already_done, R.string.step_devmode_short,
        ),
        // title and buttons are drawn by PhoneActivationBlock; the block takes the list and hint from here
        StepInfo(
            StepId.ACTIVATE, R.string.pa_title, R.array.step_activate_list, null, R.string.step_activate_hint,
            R.string.pa_button, null, R.string.onb_later, R.string.step_activate_short,
        ),
    )

    fun info(id: StepId): StepInfo = STEPS.firstOrNull { it.id == id } ?: EXTRA_STEPS.first { it.id == id }

    fun isXiaomi(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")
    }

    /** true/false - detected automatically; null - cannot be detected (only a manual "Already done" mark). */
    fun auto(ctx: Context, id: StepId): Boolean? = when (id) {
        StepId.NOTIF -> ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        StepId.MIC -> ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        StepId.BACKGROUND -> batteryOk(ctx)
        StepId.CAR -> if (AaPrefs(ctx).carPreset != null) true else null      // skip - manual mark
        StepId.DEVMODE -> devSettingsEnabled(ctx)
        StepId.ACTIVATE -> DelegatedDesktopAccess.isReady(ctx)
        StepId.LOCATION -> try {
            ctx.getSystemService(LocationManager::class.java).isLocationEnabled
        } catch (_: Exception) {
            null
        }
        else -> null
    }

    /** Developer mode is on (seven taps on "Build number"). */
    fun devSettingsEnabled(ctx: Context): Boolean =
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    fun batteryOk(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    /** Completed: autodetection, and where there is none - a manual mark. Background on Xiaomi also requires a manual mark. */
    fun isDone(ctx: Context, id: StepId): Boolean {
        val ui = UiPrefs(ctx)
        if (id == StepId.BACKGROUND) return batteryOk(ctx) && (!isXiaomi() || ui.isManualDone(id.key))
        return auto(ctx, id) ?: ui.isManualDone(id.key)
    }

    // --- button actions ---

    fun appDetails(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun requestIgnoreBattery(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) {
            AppLog.e("не открыть запрос исключения из оптимизации батареи", e)
            try {
                ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                appDetails(ctx)
            }
        }
    }

    /** Xiaomi Autostart (Security); failing that - the app info. */
    fun openXiaomiAutostart(ctx: Context) {
        try {
            ctx.startActivity(
                Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) {
            AppLog.i("автозапуск Xiaomi не открылся (${e.javaClass.simpleName}), открываю карточку приложения")
            try {
                appDetails(ctx)
            } catch (e2: Exception) {
                AppLog.e("не открыть карточку приложения", e2)
            }
        }
    }

    fun openLocationSettings(ctx: Context) = openSettings(ctx, Settings.ACTION_LOCATION_SOURCE_SETTINGS)

    fun openBluetoothSettings(ctx: Context) = openSettings(ctx, Settings.ACTION_BLUETOOTH_SETTINGS)

    /** "About phone": "Build number" is there. */
    fun openDeviceInfo(ctx: Context) = openSettings(ctx, Settings.ACTION_DEVICE_INFO_SETTINGS)

    private fun openSettings(ctx: Context, action: String) {
        try {
            ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            AppLog.e("не открыть $action", e)
        }
    }
}
