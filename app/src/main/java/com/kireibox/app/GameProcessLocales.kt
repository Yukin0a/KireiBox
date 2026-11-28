package com.kireibox.app

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.ComponentCallbacks
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import androidx.annotation.RequiresApi

internal object GameProcessLocales {
    fun install(application: Application) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isGameProcess(application)) {
            SystemLocalesKeeper(application).install()
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun isGameProcess(application: Application): Boolean = Application.getProcessName() != application.packageName
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class SystemLocalesKeeper(
    private val application: Application,
) : Application.ActivityLifecycleCallbacks,
    ComponentCallbacks {
    fun install() {
        restoreSystemLocales()
        application.registerActivityLifecycleCallbacks(this)
        application.registerComponentCallbacks(this)
    }

    private fun restoreSystemLocales() {
        val system = application.getSystemService(LocaleManager::class.java).systemLocales
        if (!system.isEmpty) LocaleList.setDefault(system)
    }

    override fun onActivityPreCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) = restoreSystemLocales()

    override fun onConfigurationChanged(newConfig: Configuration) = restoreSystemLocales()

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() = Unit

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) = Unit

    override fun onActivityStarted(activity: Activity) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}
