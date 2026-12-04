package com.autobridge.app.launcher

import android.content.Context
import android.telecom.TelecomManager

/** Чистая логика главного экрана «стекло» (ADR 0094): какие приложения на плитках, чем звонить, темп движения. */
object GlassHomeLogic {
    /** Мест под приложения пользователя на главном экране. */
    const val APPS = 4
    const val TURN_MS = 28_000
    const val HUE_MS = 20_000
    const val PHASE_MS = 48_000

    /** Булавка карты для плитки «Карты». */
    val PIN = listOf("M12 21s-7-6.2-7-11.5a7 7 0 0 1 14 0C19 14.8 12 21 12 21z", "M12 7.2a2.3 2.3 0 1 1 0 4.6 2.3 2.3 0 0 1 0-4.6z")

    /** Звонилки, если системная по умолчанию не нашлась в каталоге. */
    val DIALERS = listOf("com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer", "com.android.contacts",
        "com.samsung.android.contacts", "com.miui.contacts", "com.android.incallui")

    /** Плитки приложений: список пользователя без звонилки и навигатора (у них свои большие плитки), не больше [APPS]. */
    fun homeApps(apps: List<AppRef>, navigatorPkg: String?, dialerPkg: String?): List<AppRef> =
        apps.filter { it.pkg != navigatorPkg && it.pkg != dialerPkg }.take(APPS)

    /** Пакет для «Телефона»: системная по умолчанию, иначе первая известная из установленных. */
    fun pickDialer(defaultPkg: String?, installed: (String) -> Boolean): String? =
        defaultPkg?.takeIf(installed) ?: DIALERS.firstOrNull(installed)

    /** Приложение Gemini (отдельное; без него - Gemini внутри Google app, если у него есть своя иконка). */
    val GEMINI_APPS = listOf("com.google.android.apps.bard")

    /** «пакет» to «класс» приложения Gemini из каталога или null. */
    fun geminiEntry(catalog: List<Pair<String, String>>): Pair<String, String>? =
        GEMINI_APPS.firstNotNullOfOrNull { p -> catalog.firstOrNull { it.first == p } }

    fun dialerPackage(ctx: Context): String? =
        runCatching { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()
}
