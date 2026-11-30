package com.kireibox.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

internal data class UpdateDownloadProgress(
    val bytesRead: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long,
)

internal class UpdateDownloader(
    private val client: OkHttpClient,
    private val directory: File,
    private val maxBytes: Long = 200L * 1024L * 1024L,
) {
    private val downloadLock = Mutex()

    suspend fun download(
        release: UpdateRelease,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ): File =
        withContext(Dispatchers.IO) {
            downloadLock.withLock {
                require(maxBytes > 0) { "更新下载上限无效" }
                check(directory.exists() || directory.mkdirs()) { "无法创建更新缓存目录" }
                val assetName = release.apkAsset
                require(assetName.endsWith(".apk", ignoreCase = true) && '/' !in assetName && '\\' !in assetName) {
                    "更新 APK 资产名称无效"
                }
                val finalFile = File(directory, assetName)
                val partialFile = File(directory, "$assetName.part")
                finalFile.delete()
                try {
                    try {
                        downloadFrom(release.apkUrl, release, partialFile, onProgress)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        val mirrorUrl = release.mirrorApkUrl
                        if (mirrorUrl == null || release.apkSha256 == null) throw error
                        onProgress(UpdateDownloadProgress(0L, release.apkSize, 0L))
                        downloadFrom(mirrorUrl, release, partialFile, onProgress)
                    }
                    currentCoroutineContext().ensureActive()
                    check(partialFile.renameTo(finalFile)) { "无法保存更新包" }
                    finalFile
                } finally {
                    partialFile.delete()
                }
            }
        }

    private suspend fun downloadFrom(
        downloadUrl: String,
        release: UpdateRelease,
        partialFile: File,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ) {
        currentCoroutineContext().ensureActive()
        val url = downloadUrl.toHttpUrl()
        require(url.isUpdateLoopback() || UpdateSource.entries.any { it.ownsAsset(url) }) { "更新下载地址不受信任" }
        val request =
            Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.android.package-archive")
                .header("User-Agent", UPDATE_USER_AGENT)
                .build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "更新下载失败（HTTP ${response.code}）" }
            val body = response.body
            val totalBytes = body.contentLength()
            check(totalBytes < 0 || totalBytes <= maxBytes) { "更新包超过大小限制" }
            val digest = MessageDigest.getInstance("SHA-256")
            val startedAt = System.nanoTime()
            var bytesRead = 0L
            body.byteStream().use { input ->
                FileOutputStream(partialFile).buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytesRead += count
                        check(bytesRead <= maxBytes) { "更新包超过大小限制" }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        val elapsedSeconds = ((System.nanoTime() - startedAt) / 1_000_000_000.0).coerceAtLeast(0.001)
                        onProgress(
                            UpdateDownloadProgress(
                                bytesRead = bytesRead,
                                totalBytes = totalBytes.takeIf { it >= 0 } ?: release.apkSize,
                                bytesPerSecond = (bytesRead / elapsedSeconds).toLong(),
                            ),
                        )
                    }
                }
            }
            check(totalBytes < 0 || bytesRead == totalBytes) { "更新下载不完整" }
            release.apkSha256?.let { expected ->
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                check(actual == expected) { "更新包 SHA-256 校验失败" }
            }
        }
    }
}
