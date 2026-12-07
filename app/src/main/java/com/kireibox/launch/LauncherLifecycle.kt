package com.kireibox.launch

import androidx.lifecycle.lifecycleScope
import com.kireibox.LauncherActivity
import kotlinx.coroutines.launch

/** [LauncherActivity.onResume] body: session reconciliation, system bars and deferred work. */
internal fun LauncherActivity.onLauncherResume() {
    applySystemBars()
    viewModel.entries.refreshShortcutServiceStatus()
    if (launcherHandoffActive) {
        launcherHandoffActive = false
        viewModel.coverTasks.resumeAfterEngineHandoff()
    }
    if (externalPlayActive && runningSessionId > 0) {
        val sessionId = runningSessionId
        val effectiveDuration = externalPlayTimer?.finish() ?: 0L
        externalPlayTimer = null
        runningSessionId = -1L
        externalPlayActive = false
        // Monotonic, screen-off-aware duration measured while the launcher was
        // in background; the persisted gate is released after settlement.
        lifecycleScope.launch {
            LauncherGameLaunchBridge.finishExternalSession(applicationContext, sessionId, effectiveDuration)
            viewModel.library.reload()
        }
    } else if (engineWasOpened && runningSessionId > 0) {
        val sessionId = runningSessionId
        val journaled = runningSessionJournaled
        runningSessionId = -1L
        engineWasOpened = false
        runningSessionJournaled = false
        lifecycleScope.launch {
            if (journaled) {
                LauncherGameLaunchBridge.reconcilePlaySessions(applicationContext)
            } else {
                LauncherGameLaunchBridge.finishExternalSession(applicationContext, sessionId, 0L)
            }
            viewModel.library.reload()
        }
    } else {
        lifecycleScope.launch {
            LauncherGameLaunchBridge.recoverPlaySessions(applicationContext)
            viewModel.library.reload()
        }
    }

    val pending = pendingNativeLaunch
    if (pending != null && hasNativeFileAccess()) {
        pendingNativeLaunch = null
        window.decorView.post { launchPreparedGame(pending) }
    }
    if (pendingNativeShell && hasNativeFileAccess()) {
        pendingNativeShell = false
        window.decorView.post { openKrkrNativeShell() }
    }
    if (pendingBrowserOpen && hasNativeFileAccess()) {
        val browserPick = pendingBrowserPick
        pendingBrowserOpen = false
        pendingBrowserPick = null
        window.decorView.post { openBuiltinBrowser(browserPick) }
    }
    val updatePath = pendingUpdateApkPath
    if (updatePath != null && updateInstaller.canRequestPackageInstalls()) {
        pendingUpdateApkPath = null
        window.decorView.post { installUpdate(updatePath) }
    }
    viewModel.onAppForeground()
}
