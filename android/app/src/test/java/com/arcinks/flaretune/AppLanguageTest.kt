package com.arcinks.flaretune

import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.os.LocaleList
import com.arcinks.flaretune.data.AndroidAppLanguagePreferences
import com.arcinks.flaretune.data.AppLanguage
import com.arcinks.flaretune.data.AppLocale
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppLanguageTest {
    private fun context(): Context = RuntimeEnvironment.getApplication()

    /**
     * Mirrors the base context Android passes to `Application.attachBaseContext`: the application
     * context does not exist yet, so the saved language must be read through the given context.
     */
    private class PendingApplicationContext(base: Context) : ContextWrapper(base) {
        override fun getApplicationContext(): Context? = null
    }

    @Test
    fun defaultsToFollowingTheSystemLanguage() {
        val context = context()
        context.getSharedPreferences("app_language_v1", Context.MODE_PRIVATE).edit().clear().commit()
        val preferences = AndroidAppLanguagePreferences(context)
        assertEquals(AppLanguage.SYSTEM, preferences.read())
        assertSame("following the system must not replace the base context", context, AppLocale.wrap(context))
        assertNull("the system mode has no explicit language tag", AppLocale.languageTag(context))
        assertEquals(AppLanguage.SYSTEM.id, AppLanguage.fromId(null).id)
    }

    @Test
    fun everyLanguageRoundTripsAndUnknownValuesFallBackToSystem() {
        val context = context()
        val backing = context.getSharedPreferences("app_language_v1", Context.MODE_PRIVATE)
        backing.edit().clear().commit()
        for (language in AppLanguage.entries) {
            AndroidAppLanguagePreferences(context).write(language)
            assertEquals(language, AndroidAppLanguagePreferences(context).read())
            assertEquals(language.id, backing.getString("app_language", null))
        }
        backing.edit().putString("app_language", "fr").commit()
        assertEquals(AppLanguage.SYSTEM, AndroidAppLanguagePreferences(context).read())
        assertEquals("system", AppLanguage.SYSTEM.id)
        assertEquals("zh-Hant", AppLanguage.ZH_HANT.languageTag)
        assertEquals("zh-CN", AppLanguage.ZH_CN.languageTag)
    }

    @Test
    fun savedLanguageIsAppliedToResourceLookups() {
        val context = context()
        AndroidAppLanguagePreferences(context).write(AppLanguage.SYSTEM)
        val english = context.getString(R.string.ft_home)

        AndroidAppLanguagePreferences(context).write(AppLanguage.JA)
        val japanese = AppLocale.wrap(context)
        assertEquals("ja", japanese.resources.configuration.locales[0].language)
        assertNotEquals("Japanese must resolve a translated string", english, japanese.getString(R.string.ft_home))

        AndroidAppLanguagePreferences(context).write(AppLanguage.KO)
        val korean = AppLocale.wrap(context)
        assertEquals("ko", korean.resources.configuration.locales[0].language)
        assertNotEquals(english, korean.getString(R.string.ft_home))

        AndroidAppLanguagePreferences(context).write(AppLanguage.ZH_HANT)
        val traditional = AppLocale.wrap(context)
        assertEquals("zh", traditional.resources.configuration.locales[0].language)
        assertEquals("Hant", traditional.resources.configuration.locales[0].script)
        assertNotEquals("Traditional Chinese must resolve a translated string", english, traditional.getString(R.string.ft_home))

        AndroidAppLanguagePreferences(context).write(AppLanguage.ZH_CN)
        val simplified = AppLocale.wrap(context)
        assertEquals("zh", simplified.resources.configuration.locales[0].language)
        assertEquals("CN", simplified.resources.configuration.locales[0].country)
        assertNotEquals(english, simplified.getString(R.string.ft_home))

        AndroidAppLanguagePreferences(context).write(AppLanguage.EN)
        val explicitEnglish = AppLocale.wrap(context)
        assertEquals(english, explicitEnglish.getString(R.string.ft_home))
    }

    @Test
    fun languageIsAppliedEvenBeforeAnApplicationContextExists() {
        val app = context()
        AndroidAppLanguagePreferences(app).write(AppLanguage.JA)
        val pending = PendingApplicationContext(app)
        val wrapped = AppLocale.wrap(pending)
        assertEquals("the saved language must be read without an application context", "ja", wrapped.resources.configuration.locales[0].language)
        assertNotEquals(app.getString(R.string.ft_home), wrapped.getString(R.string.ft_home))
    }

    @Test
    fun formattingLocaleFollowsTheSavedLanguage() {
        val context = context()
        AndroidAppLanguagePreferences(context).write(AppLanguage.KO)
        assertEquals("ko", AppLocale.current(context).language)
        val formatted = java.text.DateFormat.getDateTimeInstance(
            java.text.DateFormat.SHORT,
            java.text.DateFormat.SHORT,
            AppLocale.current(context),
        ).format(java.util.Date(0))
        assertNotEquals("Korean formatting must differ from the default locale", "", formatted)

        AndroidAppLanguagePreferences(context).write(AppLanguage.SYSTEM)
        assertEquals(Locale.getDefault().language, AppLocale.current(context).language)
        assertNull(AppLocale.languageTag(context))
    }

    @Test
    fun localizedAppNameResolvesAcrossAllFiveLocales() {
        val context = context()
        val expected = mapOf(
            AppLanguage.EN to "FT Music",
            AppLanguage.ZH_CN to "FT 音乐",
            AppLanguage.ZH_HANT to "FT 音樂",
            AppLanguage.JA to "FT 音楽",
            AppLanguage.KO to "FT 뮤직",
        )
        for ((language, title) in expected) {
            AndroidAppLanguagePreferences(context).write(language)
            val wrapped = AppLocale.wrap(context)
            assertEquals("app_name for $language", title, wrapped.getString(R.string.app_name))
        }
    }

    @Test
    fun fromLocaleListMapsSupportedLocalesAndFallsBackToSystem() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLocaleList(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLocaleList(LocaleList.getEmptyLocaleList()))
        assertEquals(AppLanguage.ZH_HANT, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-Hant")))
        assertEquals(AppLanguage.ZH_HANT, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-TW")))
        assertEquals(AppLanguage.ZH_HANT, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-HK")))
        assertEquals(AppLanguage.ZH_HANT, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-MO")))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh-CN")))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("zh")))
        assertEquals(AppLanguage.EN, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("en-US")))
        assertEquals(AppLanguage.JA, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("ja-JP")))
        assertEquals(AppLanguage.KO, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("ko-KR")))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLocaleList(LocaleList.forLanguageTags("fr")))
    }

    @Test
    fun writeSyncsWithAndroid13LocaleManagerAndSyncWithSystemReconcilesBothWays() {
        val context = context()
        val prefs = context.getSharedPreferences("app_language_v1", Context.MODE_PRIVATE)
        val localeManager = context.getSystemService(LocaleManager::class.java)
        prefs.edit().clear().commit()
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()

        // 1) write(...) pushes to LocaleManager and records last_synced_system_locale.
        AndroidAppLanguagePreferences(context).write(AppLanguage.JA)
        assertEquals("ja", localeManager.applicationLocales.toLanguageTags())
        assertEquals("ja", prefs.getString("last_synced_system_locale", null))

        AndroidAppLanguagePreferences(context).write(AppLanguage.SYSTEM)
        assertEquals("", localeManager.applicationLocales.toLanguageTags())
        assertEquals("", prefs.getString("last_synced_system_locale", null))

        // 2) First sync pushes pre-existing saved preference to LocaleManager.
        prefs.edit().clear().putString("app_language", AppLanguage.ZH_HANT.id).commit()
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        AppLocale.syncWithSystem(context)
        assertEquals("zh-Hant", localeManager.applicationLocales.toLanguageTags())
        assertEquals("zh-Hant", prefs.getString("last_synced_system_locale", null))

        // 3) Subsequent system App Languages change updates SharedPreferences.
        localeManager.applicationLocales = LocaleList.forLanguageTags("zh-TW")
        AppLocale.syncWithSystem(context)
        assertEquals(AppLanguage.ZH_HANT, AndroidAppLanguagePreferences(context).read())
        assertEquals("zh-TW", prefs.getString("last_synced_system_locale", null))

        localeManager.applicationLocales = LocaleList.forLanguageTags("ko")
        AppLocale.syncWithSystem(context)
        assertEquals(AppLanguage.KO, AndroidAppLanguagePreferences(context).read())
        assertEquals("ko", prefs.getString("last_synced_system_locale", null))

        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        AppLocale.syncWithSystem(context)
        assertEquals(AppLanguage.SYSTEM, AndroidAppLanguagePreferences(context).read())
        assertEquals("", prefs.getString("last_synced_system_locale", null))
    }
}
