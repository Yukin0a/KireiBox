package com.kireibox.app

import android.app.Activity
import android.app.Application
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GameProcessLocalesTest {
    private val application: Application get() = RuntimeEnvironment.getApplication()
    private val appLanguage = LocaleList.forLanguageTags("en-US")
    private lateinit var defaultBefore: LocaleList

    @Before
    fun putTheSystemInJapanese() {
        defaultBefore = LocaleList.getDefault()
        Resources.getSystem().configuration.setLocales(LocaleList.forLanguageTags("ja-JP,zh-CN"))
    }

    @After
    fun restoreTheDefault() = LocaleList.setDefault(defaultBefore)

    @Test
    fun aGameProcessStartsInTheSystemLanguages() {
        LocaleList.setDefault(appLanguage)
        SystemLocalesKeeper(application).install()
        assertEquals("ja-JP,zh-CN", LocaleList.getDefault().toLanguageTags())
    }

    @Test
    fun everyGameActivityStartsInTheSystemLanguages() {
        SystemLocalesKeeper(application).install()
        LocaleList.setDefault(appLanguage)
        Robolectric.buildActivity(Activity::class.java).create().destroy()
        assertEquals("ja-JP,zh-CN", LocaleList.getDefault().toLanguageTags())
    }

    @Test
    fun aNewAppLanguageLeavesTheGameInTheSystemLanguages() {
        SystemLocalesKeeper(application).install()
        LocaleList.setDefault(appLanguage)
        application.onConfigurationChanged(Configuration(application.resources.configuration))
        assertEquals("ja-JP,zh-CN", LocaleList.getDefault().toLanguageTags())
    }

    @Test
    fun theLauncherProcessKeepsTheAppLanguage() {
        LocaleList.setDefault(appLanguage)
        GameProcessLocales.install(application)
        assertEquals("en-US", LocaleList.getDefault().toLanguageTags())
    }
}
