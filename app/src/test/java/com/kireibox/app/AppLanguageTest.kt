package com.kireibox.app

import android.app.Application
import android.app.LocaleManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppLocalesMetadataHolderService
import com.kireibox.i18n.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.Locale
import java.util.Properties

@RunWith(RobolectricTestRunner::class)
class AppLanguageTest {
    private val application: Application get() = RuntimeEnvironment.getApplication()
    private val localeManager: LocaleManager get() = application.getSystemService(LocaleManager::class.java)
    private val appCompatMove get() = ComponentName(application, AppLocalesMetadataHolderService::class.java)

    @Test
    fun englishIsTheDefault() {
        assertEquals("en-US", AppLanguage.supported.first())
        assertEquals("en-US", AppLanguage.match(null))
        listOf("de", "fr-CA", "ja-JP", "ko-KR", "uk-UA", "pt-BR", "ar", "und").forEach { assertEquals(it, "en-US", matched(it)) }
        listOf("en", "en-GB", "en-IN").forEach { assertEquals(it, "en-US", matched(it)) }
    }

    @Test
    fun chineseOfEveryScriptAndRegionGetsChinese() {
        listOf("zh", "zh-CN", "zh-SG", "zh-TW", "zh-HK", "zh-MO", "zh-Hans-CN", "zh-Hant-TW", "zh-Hans-US", "yue", "yue-Hant-HK")
            .forEach { assertEquals(it, "zh-CN", matched(it)) }
    }

    @Test
    fun regionalVariantsPreferTheirOwnRegion() {
        val languages = listOf("en-US", "pt-BR", "pt-PT")
        assertEquals("pt-PT", matched("pt-PT", languages))
        assertEquals("pt-BR", matched("pt-BR", languages))
        assertEquals("the first variant stands in", "pt-BR", matched("pt-AO", languages))
    }

    @Test
    fun languagesAreNamedInThemselves() {
        assertEquals("English", AppLanguage.nativeName("en-US"))
        assertEquals("中文", AppLanguage.nativeName("zh-CN"))
        assertEquals("a language with several variants names its region", "Português (Brasil)", AppLanguage.nativeName("pt-BR", listOf("en-US", "pt-BR", "pt-PT")))
    }

    @Test
    fun everyLanguageOfTheBuildHasItsOwnFolder() {
        val folders =
            i18nResources().list()
                .orEmpty()
                .filter { it.startsWith("values-") }
                .map { Locale.forLanguageTag(it.removePrefix("values-").replace("-r", "-")).toLanguageTag() }
                .toSet()
        assertEquals("app/build.gradle and i18n/src/main/res agree", AppLanguage.supported.drop(1).toSet(), folders)
        AppLanguage.supported.forEach { assertEquals("the folder of $it names it", it, resourcesIn(it).getString(R.string.language_tag)) }
    }

    @Test
    fun theUnqualifiedFolderIsTheDefaultLanguage() {
        val properties = Properties().apply { appResources().resolve("resources.properties").inputStream().use(::load) }
        assertEquals(AppLanguage.supported.first(), properties.getProperty("unqualifiedResLocale"))
    }

    @Test
    fun theFirstLaunchDecidesByThePrimarySystemLanguageOnly() {
        assertFirstLaunch(system = "ja-JP,zh-CN", tag = "en-US")
        assertFirstLaunch(system = "zh-TW,en-US", tag = "zh-CN")
        assertFirstLaunch(system = "en-GB", tag = "en-US")
    }

    @Test
    fun aLaterLaunchKeepsTheSystemDefaultTheUserChose() {
        assertFirstLaunch(system = "de-DE", tag = "en-US")
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        assertSame(application, AppLanguage.assignOnFirstLaunch(application))
        assertTrue(localeManager.applicationLocales.isEmpty)
    }

    @Test
    fun aLanguageTheSystemAlreadyHoldsStays() {
        forgetFirstLaunch()
        setSystemLanguages("de-DE")
        localeManager.applicationLocales = LocaleList.forLanguageTags("zh-CN")
        assertSame(application, AppLanguage.assignOnFirstLaunch(application))
        assertEquals("zh-CN", localeManager.applicationLocales.toLanguageTags())
        assertAppCompatMoveSkipped("de-DE")
    }

    @Test
    fun thePickerHandsTheChoiceToTheSystem() {
        val launcher = Robolectric.buildActivity(AppCompatActivity::class.java).create()
        try {
            AppLanguage.select("zh-CN")
            assertEquals("zh-CN", localeManager.applicationLocales.toLanguageTags())
        } finally {
            launcher.destroy()
        }
    }

    @Test
    fun appCompatKeepsTheLanguageBelowAndroid13() {
        val service = application.packageManager.getServiceInfo(appCompatMove, PackageManager.GET_META_DATA or PackageManager.MATCH_DISABLED_COMPONENTS)
        assertFalse("its move into the system waits for an update to Android 13", service.enabled)
        assertTrue(service.metaData.getBoolean("autoStoreLocales"))
    }

    private fun matched(
        tag: String,
        languages: List<String> = AppLanguage.supported,
    ): String = AppLanguage.match(Locale.forLanguageTag(tag), languages)

    private fun assertFirstLaunch(
        system: String,
        tag: String,
    ) {
        forgetFirstLaunch()
        setSystemLanguages(system)
        val attached = AppLanguage.assignOnFirstLaunch(application)
        assertEquals(system, tag, localeManager.applicationLocales.toLanguageTags())
        assertEquals("$system: the first frame", tag, attached.getString(R.string.language_tag))
        assertAppCompatMoveSkipped(system)
    }

    private fun assertAppCompatMoveSkipped(system: String) =
        assertEquals(
            "$system: AppCompat must not move its empty record over the system's",
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            application.packageManager.getComponentEnabledSetting(appCompatMove),
        )

    private fun setSystemLanguages(tags: String) = Resources.getSystem().configuration.setLocales(LocaleList.forLanguageTags(tags))

    private fun forgetFirstLaunch() {
        application.getSharedPreferences(LauncherActivity.APP_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        application.packageManager.setComponentEnabledSetting(appCompatMove, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
    }

    private fun resourcesIn(tag: String): Resources {
        val configuration = Configuration(application.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
        return application.createConfigurationContext(configuration).resources
    }

    private fun i18nResources(): File = listOf(File("../i18n/src/main/res"), File("i18n/src/main/res")).first { it.isDirectory }

    private fun appResources(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
}
