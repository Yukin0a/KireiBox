package com.kireibox.ui.settings

import com.kireibox.data.UpdateRepository
import com.kireibox.data.UpdateCheckResponse
import com.kireibox.data.UpdateCheckResult
import com.kireibox.data.UpdateDownloadProgress
import com.kireibox.data.UpdateDownloader
import com.kireibox.data.UpdateInstalledVersion
import com.kireibox.data.UpdateRelease
import com.kireibox.data.UpdateReleaseCacheCodec
import com.kireibox.data.UpdateUiState
import com.kireibox.data.YukiSettingsStore
import com.kireibox.launch.UpdateInstaller
import com.kireibox.launch.UpdatePackageValidation
import com.kireibox.ui.KireiUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The network side of updates: check the release feed, download the APK, verify it. */
internal interface UpdateService {
    suspend fun check(
        ignoredVersionCode: Int,
        ignoredVersionName: String,
        etag: String?,
        persistedRelease: UpdateRelease?,
    ): UpdateCheckResponse

    suspend fun download(
        release: UpdateRelease,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ): File

    fun validate(
        file: File,
        release: UpdateRelease,
    ): UpdatePackageValidation
}

/** Release feeds, the cache-dir downloader and the signature/manifest check of the installer. */
internal class ReleaseUpdateService(
    private val repository: UpdateRepository,
    private val downloader: UpdateDownloader,
    private val installer: UpdateInstaller,
) : UpdateService {
    override suspend fun check(
        ignoredVersionCode: Int,
        ignoredVersionName: String,
        etag: String?,
        persistedRelease: UpdateRelease?,
    ): UpdateCheckResponse =
        repository.check(
            installedVersionCode = UpdateInstalledVersion.versionCode,
            ignoredVersionCode = ignoredVersionCode,
            etag = etag,
            installedVersionName = UpdateInstalledVersion.versionName,
            persistedRelease = persistedRelease,
            ignoredVersionName = ignoredVersionName,
        )

    override suspend fun download(
        release: UpdateRelease,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ): File = downloader.download(release, onProgress)

    override fun validate(
        file: File,
        release: UpdateRelease,
    ): UpdatePackageValidation = installer.validate(file, release)
}

/** Owns the update state: daily check, ignore, download, verification and the ready-to-install package. */
internal class KireiUpdateController(
    private val mutableState: MutableStateFlow<KireiUiState>,
    private val scope: CoroutineScope,
    private val settings: YukiSettingsStore,
    private val updates: UpdateService,
    /** Where downloaded packages live (`cacheDir/updates`). */
    private val updateDir: File,
) {
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var lastUpdateAttemptAt = 0L

    fun checkForUpdates(manual: Boolean = false) {
        if (updateCheckJob?.isActive == true || updateDownloadJob?.isActive == true) return
        updateCheckJob =
            scope.launch {
                val snapshot = mutableState.value.settings ?: withContext(Dispatchers.IO) { runCatching { settings.snapshot() }.getOrNull() }
                val now = System.currentTimeMillis()
                if (!manual && now - maxOf(lastUpdateAttemptAt, snapshot?.lastUpdateCheckAt ?: 0L) in 0 until 86_400_000L) return@launch
                lastUpdateAttemptAt = now
                mutableState.value = mutableState.value.copy(updateState = UpdateUiState.Checking(manual))
                // Persist the attempt before networking so restarts do not bypass the daily limit.
                writeUpdatePreferences(checkedAt = now)
                val response =
                    updates.check(
                        ignoredVersionCode = snapshot?.ignoredUpdateVersionCode ?: 0,
                        ignoredVersionName = snapshot?.ignoredUpdateVersionName.orEmpty(),
                        etag = snapshot?.updateEtag?.takeIf(String::isNotBlank),
                        persistedRelease = UpdateReleaseCacheCodec.decode(snapshot?.updateReleaseCache),
                    )
                val checkedAt = System.currentTimeMillis()
                val releaseCache = response.etag?.let { UpdateReleaseCacheCodec.encode(response.cachedRelease) }
                writeUpdatePreferences(etag = response.etag, checkedAt = checkedAt, releaseCache = releaseCache)
                val current = mutableState.value
                val withCheckTime = current.copy(
                    settings = current.settings?.let {
                        it.copy(
                            updateEtag = response.etag ?: it.updateEtag,
                            lastUpdateCheckAt = checkedAt,
                            updateReleaseCache = releaseCache ?: it.updateReleaseCache,
                        )
                    },
                )
                mutableState.value =
                    when (val result = response.result) {
                        is UpdateCheckResult.Available ->
                            withCheckTime.copy(
                                updateState = UpdateUiState.Available(result.release),
                            )
                        UpdateCheckResult.UpToDate,
                        UpdateCheckResult.NotModified,
                        ->
                            withCheckTime.copy(
                                updateState = UpdateUiState.Idle,
                                notice = if (manual) "已是最新版" else current.notice,
                            )
                        UpdateCheckResult.NoPublishedRelease ->
                            withCheckTime.copy(
                                updateState = UpdateUiState.Idle,
                                notice = if (manual) "暂无公开版本" else current.notice,
                            )
                        is UpdateCheckResult.Failed ->
                            withCheckTime.copy(
                                updateState = if (manual) UpdateUiState.Error(result.message) else UpdateUiState.Idle,
                            )
                    }
            }
    }

    /**
     * Remembers the offered version so it is never surfaced again. Persisted by name as well as
     * code because releases published without the signed update manifest carry no version code.
     */
    fun ignoreAvailableUpdate() {
        val release = (mutableState.value.updateState as? UpdateUiState.Available)?.release ?: return
        writeUpdatePreferences(
            ignoredVersion = release.versionCode,
            ignoredVersionName = release.versionName.takeIf(String::isNotBlank),
        )
        val current = mutableState.value.settings
        mutableState.value =
            mutableState.value.copy(
                updateState = UpdateUiState.Idle,
                settings =
                    current?.copy(
                        ignoredUpdateVersionCode = release.versionCode ?: current.ignoredUpdateVersionCode,
                        ignoredUpdateVersionName = release.versionName,
                    ),
            )
    }

    fun downloadAvailableUpdate() {
        val release =
            when (val current = mutableState.value.updateState) {
                is UpdateUiState.Available -> current.release
                is UpdateUiState.Error -> current.release
                else -> null
            } ?: return
        updateDownloadJob?.cancel()
        mutableState.value =
            mutableState.value.copy(
                updateState = UpdateUiState.Downloading(release, 0L, release.apkSize, 0L),
            )
        updateDownloadJob =
            scope.launch {
                try {
                    val file = updates.download(release, ::applyUpdateDownloadProgress)
                    val validation = updates.validate(file, release)
                    mutableState.value =
                        when (validation) {
                            UpdatePackageValidation.Valid ->
                                mutableState.value.copy(
                                    updateState = UpdateUiState.ReadyToInstall(release, file.absolutePath),
                                )
                            is UpdatePackageValidation.Invalid -> {
                                file.delete()
                                mutableState.value.copy(updateState = UpdateUiState.Error(validation.message, release))
                            }
                        }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    mutableState.value =
                        mutableState.value.copy(
                            updateState =
                                UpdateUiState.Error(
                                    error.message?.takeIf(String::isNotBlank) ?: "更新下载失败",
                                    release,
                                ),
                        )
                }
            }
    }

    fun cancelUpdateDownload() {
        val release = (mutableState.value.updateState as? UpdateUiState.Downloading)?.release ?: return
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        mutableState.value = mutableState.value.copy(updateState = UpdateUiState.Available(release))
    }

    fun discardReadyUpdate() {
        val ready = mutableState.value.updateState as? UpdateUiState.ReadyToInstall ?: return
        val file = File(ready.apkPath)
        val updateRoot = updateDir.canonicalFile
        if (runCatching { file.canonicalFile.parentFile == updateRoot }.getOrDefault(false)) file.delete()
        mutableState.value = mutableState.value.copy(updateState = UpdateUiState.Idle)
    }

    private fun applyUpdateDownloadProgress(progress: UpdateDownloadProgress) {
        val current = mutableState.value.updateState as? UpdateUiState.Downloading ?: return
        mutableState.value =
            mutableState.value.copy(
                updateState =
                    current.copy(
                        bytesRead = progress.bytesRead,
                        totalBytes = progress.totalBytes,
                        bytesPerSecond = progress.bytesPerSecond,
                    ),
            )
    }

    fun dismissUpdateUi() {
        mutableState.value = mutableState.value.copy(updateState = UpdateUiState.Idle)
    }

    /**
     * Drops partial downloads and week-old packages so a stale 80 MB APK cannot linger in the
     * cache after the user abandons an update.
     */
    internal fun cleanupStaleUpdateFiles() {
        val files = updateDir.listFiles() ?: return
        val expiry = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        files.forEach { file ->
            if (!file.isFile) return@forEach
            if (file.name.endsWith(".part") || file.lastModified() < expiry) file.delete()
        }
    }

    private fun writeUpdatePreferences(
        ignoredVersion: Int? = null,
        ignoredVersionName: String? = null,
        etag: String? = null,
        checkedAt: Long? = null,
        releaseCache: String? = null,
    ) {
        ignoredVersion?.let(settings::setIgnoredUpdateVersionCode)
        ignoredVersionName?.let(settings::setIgnoredUpdateVersionName)
        etag?.let(settings::setUpdateEtag)
        checkedAt?.let(settings::setLastUpdateCheckAt)
        releaseCache?.let(settings::setUpdateReleaseCache)
    }
}
