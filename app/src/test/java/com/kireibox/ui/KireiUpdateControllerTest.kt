package com.kireibox.ui

import com.kireibox.data.UpdateCheckResponse
import com.kireibox.data.UpdateCheckResult
import com.kireibox.data.UpdateDownloadProgress
import com.kireibox.data.UpdateManifest
import com.kireibox.data.UpdateRelease
import com.kireibox.data.UpdateUiState
import com.kireibox.data.YukiSettingsStore
import com.kireibox.launch.UpdatePackageValidation
import com.kireibox.testing.MemoryPreferences
import com.kireibox.ui.settings.KireiUpdateController
import com.kireibox.ui.settings.UpdateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KireiUpdateControllerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Before
    fun setUpMain() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDownMain() {
        Dispatchers.resetMain()
    }

    /** Scripted network side: every check answers [result]; downloads hand back [apk]. */
    private class FakeUpdates(
        private val result: UpdateCheckResult,
        private val apk: File? = null,
    ) : UpdateService {
        var checks = 0

        override suspend fun check(
            ignoredVersionCode: Int,
            ignoredVersionName: String,
            etag: String?,
            persistedRelease: UpdateRelease?,
        ): UpdateCheckResponse {
            checks++
            return UpdateCheckResponse(result, "etag")
        }

        override suspend fun download(
            release: UpdateRelease,
            onProgress: (UpdateDownloadProgress) -> Unit,
        ): File {
            onProgress(UpdateDownloadProgress(7, 7, 7))
            return checkNotNull(apk)
        }

        override fun validate(
            file: File,
            release: UpdateRelease,
        ): UpdatePackageValidation = UpdatePackageValidation.Valid
    }

    private val store = YukiSettingsStore(MemoryPreferences())
    private val state = MutableStateFlow(KireiUiState(settings = store.snapshot()))

    private fun controller(updates: UpdateService) = KireiUpdateController(state, CoroutineScope(Dispatchers.Main), store, updates, temporaryFolder.newFolder())

    @Test
    fun `available update becomes visible and ignore persists exact version`() =
        runTest {
            val release = release(20)
            val updates = controller(FakeUpdates(UpdateCheckResult.Available(release)))

            updates.checkForUpdates(manual = false)

            assertEquals(release, (state.value.updateState as UpdateUiState.Available).release)
            updates.ignoreAvailableUpdate()
            assertEquals(20, store.snapshot().ignoredUpdateVersionCode)
            assertEquals(UpdateUiState.Idle, state.value.updateState)
        }

    @Test
    fun `automatic empty result stays silent`() =
        runTest {
            controller(FakeUpdates(UpdateCheckResult.NoPublishedRelease)).checkForUpdates(manual = false)
            assertEquals(UpdateUiState.Idle, state.value.updateState)
            assertEquals(null, state.value.notice)
        }

    @Test
    fun `manual empty result reports no public version`() =
        runTest {
            controller(FakeUpdates(UpdateCheckResult.NoPublishedRelease)).checkForUpdates(manual = true)
            assertEquals(UpdateUiState.Idle, state.value.updateState)
            assertTrue(state.value.notice.orEmpty().contains("暂无公开版本"))
        }

    @Test
    fun `verified download becomes ready for system installer`() =
        runTest {
            val apk = temporaryFolder.newFile("update.apk").apply { writeText("fixture") }
            val updates = controller(FakeUpdates(UpdateCheckResult.Available(release(20)), apk))

            updates.checkForUpdates()
            updates.downloadAvailableUpdate()

            val ready = state.value.updateState as UpdateUiState.ReadyToInstall
            assertEquals(apk.absolutePath, ready.apkPath)
        }

    @Test
    fun `automatic check runs once per day while manual bypasses`() =
        runTest {
            val fake = FakeUpdates(UpdateCheckResult.NoPublishedRelease)
            val updates = controller(fake)
            updates.checkForUpdates(false)
            updates.checkForUpdates(false)
            assertEquals(1, fake.checks)
            assertEquals(null, state.value.notice)
            updates.checkForUpdates(true)
            assertEquals(2, fake.checks)
        }

    private fun release(versionCode: Int) =
        UpdateRelease(
            releaseId = versionCode.toLong(),
            tagName = "v0.5.0-alpha.14",
            releaseName = "Alpha 14",
            notes = "notes",
            pageUrl = "https://example.com",
            apkUrl = "https://example.com/update.apk",
            apkSize = 1024,
            manifest =
                UpdateManifest(
                    packageName = "com.kireibox.app",
                    versionCode = versionCode,
                    versionName = "0.5.0-alpha.14",
                    minSdk = 26,
                    abis = listOf("arm64-v8a"),
                    apkAsset = "update.apk",
                    sha256 = "1".repeat(64),
                    signingCertSha256 = "2".repeat(64),
                ),
        )
}
