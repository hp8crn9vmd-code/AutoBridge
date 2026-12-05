package com.autobridge.app.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import com.autobridge.app.MainActivity

/** A screen inside MainActivity: the View itself, updated every 500 ms while visible, handling of "back". */
abstract class Screen(val host: MainActivity) {
    val ctx: Context get() = host
    abstract val view: View

    /** The screen became visible (including after returning from system settings). */
    open fun onShow() {}

    open fun onHide() {}

    /** Every 500 ms while the screen is visible. */
    open fun tick() {}

    /** true = the "back" press was handled by the screen. */
    open fun onBack(): Boolean = false

    open fun onPermissionResult() {}

    /** A result came back from a third-party activity/dialog (car selection via CDM). */
    open fun onActivityResultDone() {}

    /** Debug (adb --ei scroll_y N): scroll the screen to capture the lower part. */
    fun scrollTo(y: Int) {
        fun find(v: View): ScrollView? {
            if (v is ScrollView) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        find(view)?.let { sv -> sv.post { sv.scrollTo(0, y) } }
    }
}

val Context.isNight: Boolean
    get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

/** UI settings themselves: onboarding completed, manual marks of steps that cannot be detected. */
class UiPrefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboardingDone", false)
        set(v) = sp.edit().putBoolean("onboardingDone", v).apply()

    /** The "Accessibility removal" window (2.6.0) has already been shown or is not needed (a newcomer completed onboarding). */
    var a11yNoticeShown: Boolean
        get() = sp.getBoolean("a11yNoticeShown", false)
        set(v) = sp.edit().putBoolean("a11yNoticeShown", v).apply()

    /** The "Direct video passthrough" window (3.0) has already been shown or is not needed (a newcomer completed onboarding). */
    var v30NoticeShown: Boolean
        get() = sp.getBoolean("v30NoticeShown", false)
        set(v) = sp.edit().putBoolean("v30NoticeShown", v).apply()

    /** The "Own launcher on the head unit" window (4.0) has already been shown or is not needed (newcomer, Android below 13). */
    var v40NoticeShown: Boolean
        get() = sp.getBoolean("v40NoticeShown", false)
        set(v) = sp.edit().putBoolean("v40NoticeShown", v).apply()

    /** UI theme: system / light / medium / dark (see AppTheme). */
    var theme: String
        get() = sp.getString("theme", "system") ?: "system"
        set(v) = sp.edit().putString("theme", v).apply()

    fun isManualDone(id: String): Boolean = sp.getBoolean("manual_$id", false)

    fun setManualDone(id: String, v: Boolean) = sp.edit().putBoolean("manual_$id", v).apply()
}
