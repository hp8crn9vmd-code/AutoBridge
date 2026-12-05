package com.autobridge.app

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

/**
 * App UI language: "system" (default), "en" or "ar" (the APK ships only these, `localeFilters`).
 * Arabic is applied with the "-u-nu-latn" extension (Western digits 0–9, as in the rest of the UI and on the head unit);
 * [get] returns "ar" (compared by language).
 * A Chinese system language still selects the Chinese app catalog ([usesChineseApps]); the UI falls back to English.
 * The system per-app language (LocaleManager, also visible in system settings, see res/xml/locales_config.xml); minSdk is 33.
 * Activity/service contexts are still wrapped via [wrap] in attachBaseContext for Western digits in Arabic.
 */
object AppLocale {
    const val SYSTEM = "system"
    val TAGS = listOf(SYSTEM, "en", "ar")      // AutoBridge: English and Arabic only

    /** The current choice from LocaleManager (it may have been changed in system settings). */
    fun get(ctx: Context): String {
        val list = ctx.getSystemService(LocaleManager::class.java).applicationLocales
        if (list.isEmpty) return SYSTEM
        val lang = list[0].language
        return (if (lang == "zh") "zh-CN" else lang).takeIf { it in TAGS } ?: SYSTEM
    }

    /** Change the language; the system recreates the activity itself. */
    fun set(ctx: Context, tag: String) {
        val t = if (tag in TAGS) tag else SYSTEM
        ctx.getSystemService(LocaleManager::class.java).applicationLocales =
            if (t == SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(applyTag(t))
    }

    /** Languages for which the launcher hides Russian services: navigators Google Maps and Waze, without Yandex Music (h1003). */
    private val GLOBAL_APPS_LANGS = setOf("ar", "fr", "zh")

    /**
     * The tag's language rather than the whole tag: on Android 10–12 prefs held "zh-CN", and without parsing the Chinese UI
     * fell into neither the global branch nor the Chinese one. A fix from the TNTfish/headswap fork.
     */
    internal fun languageOf(tag: String?): String? = tag?.let { Locale.forLanguageTag(it).language }

    internal fun usesGlobalAppsForLanguage(tag: String?): Boolean = languageOf(tag) in GLOBAL_APPS_LANGS

    /** Chinese UI: only the Amap and Amap Auto navigators (the owner 16.11), the rest as in the global branch. */
    internal fun usesChineseAppsForLanguage(tag: String?): Boolean = languageOf(tag) == "zh"

    /** The UI language (chosen explicitly, or "System" = the system language). No IPC: the per-app language is already in the context configuration. */
    private fun uiLanguage(ctx: Context): String? = ctx.resources.configuration.locales[0]?.language

    /** The UI is in a language from [GLOBAL_APPS_LANGS]. */
    fun usesGlobalApps(ctx: Context): Boolean = usesGlobalAppsForLanguage(uiLanguage(ctx))

    /** Chinese UI ([usesChineseAppsForLanguage]); it is also global. */
    fun usesChineseApps(ctx: Context): Boolean = usesChineseAppsForLanguage(uiLanguage(ctx))

    /** The tag for the system: Arabic gets Latin digits forced. */
    private fun applyTag(tag: String): String = if (tag == "ar") "ar-u-nu-latn" else tag

    /**
     * The system has already put in the per-app language; Arabic without a numbering system gets Western digits ([latnDigits]),
     * the rest is returned as is. Use in attachBaseContext and wherever strings come from applicationContext.
     */
    fun wrap(base: Context): Context {
        val locale = latnDigits(base.resources.configuration.locales[0])
        if (locale == null || locale == base.resources.configuration.locales[0]) return base
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocales(LocaleList(locale))
        return base.createConfigurationContext(cfg)
    }

    /**
     * Arabic without an explicit numbering system (the system language ar-SA or per-app "ar" from Android 13+ system settings)
     * would give Eastern Arabic digits in getString(%d) - return the same locale with "nu=latn". Otherwise null.
     */
    private fun latnDigits(l: Locale?): Locale? {
        if (l == null || l.language != "ar" || l.getUnicodeLocaleType("nu") != null) return null
        return Locale.Builder().setLocale(l).setUnicodeLocaleKeyword("nu", "latn").build()
    }
}
