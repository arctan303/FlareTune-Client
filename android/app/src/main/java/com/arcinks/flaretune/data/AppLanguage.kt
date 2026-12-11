package com.arcinks.flaretune.data

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import java.util.Locale

internal const val APP_LANGUAGE_PREFS_NAME = "app_language_v1"
internal const val KEY_APP_LANGUAGE = "app_language"
internal const val KEY_LAST_SYNCED_SYSTEM_LOCALE = "last_synced_system_locale"

private fun SharedPreferences.Editor.commitLanguageChange() {
    if (!commit()) throw ApiFailure(Failure.STORAGE)
}

/**
 * Interface languages of the app.
 *
 * Ids intentionally match the web client's UI language ids (`server/shared/uiLanguages.js`) so the
 * web player and the native app expose the same five languages. [SYSTEM] means "follow the device
 * language" and is the default, which keeps the existing behaviour for every current install.
 */
enum class AppLanguage(val id: String, val languageTag: String?) {
    SYSTEM("system", null),
    ZH_CN("zh", "zh-CN"),
    ZH_HANT("zh-Hant", "zh-Hant"),
    EN("en", "en"),
    JA("ja", "ja"),
    KO("ko", "ko");

    companion object {
        /** Unknown or removed ids fall back to following the device language. */
        fun fromId(id: String?): AppLanguage = entries.firstOrNull { it.id == id } ?: SYSTEM

        /** Maps an Android [LocaleList] to the closest supported [AppLanguage]. */
        @RequiresApi(Build.VERSION_CODES.N)
        fun fromLocaleList(locales: LocaleList?): AppLanguage {
            if (locales == null || locales.isEmpty) return SYSTEM
            val locale = locales[0] ?: return SYSTEM
            return when (locale.language.lowercase(Locale.ROOT)) {
                "zh" -> {
                    val script = locale.script
                    val country = locale.country.uppercase(Locale.ROOT)
                    if (script.equals("Hant", ignoreCase = true) ||
                        country == "TW" ||
                        country == "HK" ||
                        country == "MO"
                    ) {
                        ZH_HANT
                    } else {
                        ZH_CN
                    }
                }
                "en" -> EN
                "ja" -> JA
                "ko" -> KO
                else -> SYSTEM
            }
        }
    }
}

/** Device-local interface language choice. Never sent to the instance. */
interface AppLanguagePreferences {
    fun read(): AppLanguage
    fun write(language: AppLanguage)
}

class AndroidAppLanguagePreferences(context: Context) : AppLanguagePreferences {
    private val syncContext = context.applicationContext ?: context

    // Read through the caller's own context: during Application.attachBaseContext the application
    // context does not exist yet, and getSharedPreferences already returns the process-wide instance.
    private val preferences: SharedPreferences by lazy {
        context.getSharedPreferences(APP_LANGUAGE_PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun read(): AppLanguage = try {
        AppLanguage.fromId(preferences.getString(KEY_APP_LANGUAGE, null))
    } catch (_: Exception) {
        throw ApiFailure(Failure.STORAGE)
    }

    override fun write(language: AppLanguage) {
        try {
            preferences.edit().putString(KEY_APP_LANGUAGE, language.id).commitLanguageChange()
        } catch (_: Exception) {
            throw ApiFailure(Failure.STORAGE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val localeManager = syncContext.getSystemService(LocaleManager::class.java) ?: return@runCatching
                localeManager.applicationLocales = language.languageTag?.let(LocaleList::forLanguageTags)
                    ?: LocaleList.getEmptyLocaleList()
                preferences.edit()
                    .putString(KEY_LAST_SYNCED_SYSTEM_LOCALE, language.languageTag ?: "")
                    .commitLanguageChange()
            }
        }
    }
}

/**
 * Applies the saved interface language to resource lookups and synchronizes with Android 13+
 * per-app system language settings (`LocaleManager`).
 *
 * The override is a configuration overlay on the activity/service/application base context, which is
 * why the app does not need an AppCompat theme migration. [SYSTEM] returns the untouched context so
 * Android resolves resources against the device locale exactly as before.
 */
object AppLocale {
    fun languageTag(context: Context): String? = try {
        AndroidAppLanguagePreferences(context).read().languageTag
    } catch (_: Exception) {
        null
    }

    fun wrap(base: Context): Context {
        val tag = languageTag(base) ?: return base
        val configuration = Configuration(base.resources.configuration)
        configuration.setLocale(Locale.forLanguageTag(tag))
        return base.createConfigurationContext(configuration)
    }

    /** Locale for dates, times, sorting and number formatting shown by the app. */
    fun current(context: Context): Locale =
        languageTag(context)?.let(Locale::forLanguageTag) ?: Locale.getDefault()

    /**
     * Two-way best-effort reconciliation between SharedPreferences and Android 13+ [LocaleManager]:
     * - First sync: pushes an existing non-system in-app choice (or empty when system locales are
     *   empty) to [LocaleManager], or adopts a pre-existing system per-app locale if in-app was [SYSTEM].
     * - Subsequent syncs: when the system per-app locale diverges from `last_synced_system_locale`,
     *   adopts the system choice into SharedPreferences.
     */
    fun syncWithSystem(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        runCatching {
            val syncContext = context.applicationContext ?: context
            val localeManager = syncContext.getSystemService(LocaleManager::class.java) ?: return
            val preferences = syncContext.getSharedPreferences(APP_LANGUAGE_PREFS_NAME, Context.MODE_PRIVATE)
            val systemLocales = localeManager.applicationLocales
            val systemTags = systemLocales.toLanguageTags()

            if (!preferences.contains(KEY_LAST_SYNCED_SYSTEM_LOCALE)) {
                val saved = AppLanguage.fromId(preferences.getString(KEY_APP_LANGUAGE, null))
                if (saved != AppLanguage.SYSTEM || systemLocales.isEmpty) {
                    val targetLocales = saved.languageTag?.let(LocaleList::forLanguageTags)
                        ?: LocaleList.getEmptyLocaleList()
                    localeManager.applicationLocales = targetLocales
                    preferences.edit()
                        .putString(KEY_LAST_SYNCED_SYSTEM_LOCALE, saved.languageTag ?: "")
                        .commitLanguageChange()
                } else {
                    val fromSystem = AppLanguage.fromLocaleList(systemLocales)
                    preferences.edit()
                        .putString(KEY_APP_LANGUAGE, fromSystem.id)
                        .putString(KEY_LAST_SYNCED_SYSTEM_LOCALE, systemTags)
                        .commitLanguageChange()
                }
            } else {
                val lastSynced = preferences.getString(KEY_LAST_SYNCED_SYSTEM_LOCALE, "") ?: ""
                if (systemTags != lastSynced) {
                    val fromSystem = AppLanguage.fromLocaleList(systemLocales)
                    preferences.edit()
                        .putString(KEY_APP_LANGUAGE, fromSystem.id)
                        .putString(KEY_LAST_SYNCED_SYSTEM_LOCALE, systemTags)
                        .commitLanguageChange()
                }
            }
        }
    }
}
