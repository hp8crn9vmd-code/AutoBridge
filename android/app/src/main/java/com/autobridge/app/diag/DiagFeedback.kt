package com.autobridge.app.diag

import android.content.Context
import com.autobridge.app.AppLog

/**
 * "Helped / Did not help" marks under the diagnosis advice. Stored on the phone (cause id -> "helped|not_helped|time ms")
 * and written as a line to the app log: with a sent log the developer sees which advice works.
 */
object DiagFeedback {
    private const val PREFS = "diag_feedback"

    fun record(ctx: Context, id: String, helped: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(id, "${if (helped) "helped" else "not_helped"}|${System.currentTimeMillis()}")
            .apply()
        val ver = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        } catch (_: Exception) {
            "?"
        }
        AppLog.i("DIAG отзыв: $id = ${if (helped) "помогло" else "не помогло"} (версия $ver)")
    }
}
