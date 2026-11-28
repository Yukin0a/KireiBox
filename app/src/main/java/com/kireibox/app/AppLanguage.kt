package com.kireibox.app

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.app.AppLocalesMetadataHolderService
import androidx.core.app.LocaleManagerCompat
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import com.yuki.yukihub.BuildConfig
import java.util.Locale

internal object AppLanguage {
    private const val KEY_ASSIGNED = "kireibox_language_assigned"
    private const val CANTONESE = "yue"
    private const val CHINESE = "zh"

    val supported: List<String> = BuildConfig.APP_LANGUAGES.asList()

    fun assignOnFirstLaunch(base: Context): Context {
        val prefs = base.getSharedPreferences(LauncherActivity.APP_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ASSIGNED, false)) return base
        if (systemKeepsAppLanguages()) skipAppCompatLanguageMove(base)
        val attached = if (LocaleManagerCompat.getApplicationLocales(base).isEmpty) assignSystemLanguage(base) else base
        prefs.edit { putBoolean(KEY_ASSIGNED, true) }
        return attached
    }

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    private fun systemKeepsAppLanguages(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private fun skipAppCompatLanguageMove(base: Context) {
        base.packageManager.setComponentEnabledSetting(
            ComponentName(base, AppLocalesMetadataHolderService::class.java),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    private fun assignSystemLanguage(base: Context): Context {
        val tag = match(LocaleManagerCompat.getSystemLocales(base)[0])
        return if (systemKeepsAppLanguages()) assignInSystem(base, tag) else assignInAppCompat(base, tag)
    }

    fun match(
        locale: Locale?,
        languages: List<String> = supported,
    ): String {
        val language = writtenLanguage(locale)
        val sameLanguage = languages.filter { Locale.forLanguageTag(it).language == language }
        val sameRegion = sameLanguage.firstOrNull { Locale.forLanguageTag(it).country == locale?.country }
        return sameRegion ?: sameLanguage.firstOrNull() ?: languages.defaultLanguage()
    }

    private fun writtenLanguage(locale: Locale?): String? = if (locale?.language == CANTONESE) CHINESE else locale?.language

    private fun List<String>.defaultLanguage(): String = first()

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun assignInSystem(
        base: Context,
        tag: String,
    ): Context {
        base.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        return base.inLanguage(tag)
    }

    private fun assignInAppCompat(
        base: Context,
        tag: String,
    ): Context {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        return base
    }

    @SuppressLint("AppBundleLocaleChanges")
    private fun Context.inLanguage(tag: String): Context {
        val configuration = Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
        return createConfigurationContext(configuration)
    }

    fun select(tag: String) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
    }

    fun nativeName(
        tag: String,
        languages: List<String> = supported,
    ): String {
        val locale = Locale.forLanguageTag(tag)
        val namedWithRegion = languages.count { Locale.forLanguageTag(it).language == locale.language } > 1
        val name = if (namedWithRegion) locale.getDisplayName(locale) else locale.getDisplayLanguage(locale)
        return name.replaceFirstChar { it.titlecase(locale) }
    }
}
