package com.kireibox.app

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.app.AppLocalesMetadataHolderService
import androidx.core.app.LocaleManagerCompat
import androidx.core.os.LocaleListCompat
import com.kireibox.i18n.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.S_V2])
class AppLanguageBelowAndroid13Test {
    private val application: Application get() = RuntimeEnvironment.getApplication()

    @After
    fun forgetTheRequestedLanguage() = AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())

    @Test
    fun appCompatAppliesAndStoresTheFirstLaunchLanguage() {
        Resources.getSystem().configuration.setLocales(LocaleList.forLanguageTags("zh-TW,en-US"))
        assertSame(application, AppLanguage.assignOnFirstLaunch(application))
        val launcher = Robolectric.buildActivity(AppCompatActivity::class.java).create()
        try {
            assertEquals("the first frame", "zh-CN", launcher.get().getString(R.string.language_tag))
        } finally {
            launcher.destroy()
        }
        assertEquals("stored for the next launches", "zh-CN", LocaleManagerCompat.getApplicationLocales(application).toLanguageTags())
        assertEquals(
            "AppCompat still moves it into the system after an update to Android 13",
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            application.packageManager.getComponentEnabledSetting(ComponentName(application, AppLocalesMetadataHolderService::class.java)),
        )
    }
}
