package com.kireibox.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resumeWithException

private const val REPOSITORY_PATH = "Yukin0a/KireiBox"

internal enum class UpdateSource(val label: String, val releasesUrl: HttpUrl, private val webHost: String) {
    GITHUB(
        "GitHub",
        "https://api.github.com/repos/$REPOSITORY_PATH/releases?per_page=20".toHttpUrl(),
        "github.com",
    ),
    GITCODE(
        "GitCode",
        "https://api.gitcode.com/api/v5/repos/$REPOSITORY_PATH/releases?per_page=20&direction=desc".toHttpUrl(),
        "gitcode.com",
    ),
    ;

    fun ownsAsset(url: HttpUrl): Boolean =
        url.isHttps &&
            ((url.host == webHost && url.encodedPath.startsWith("/$REPOSITORY_PATH/releases/download/", ignoreCase = true)) ||
                (this == GITHUB && url.host.endsWith(".githubusercontent.com")))

    fun releasePage(tag: String): String =
        HttpUrl.Builder().scheme("https").host(webHost)
            .addPathSegments("$REPOSITORY_PATH/releases/tag").addPathSegment(tag).build().toString()
}

internal fun HttpUrl.isUpdateLoopback(): Boolean = host == "localhost" || host == "127.0.0.1"

internal const val UPDATE_USER_AGENT = "KireiBox-Android-Updater"
private const val UPDATE_FEED_BUDGET_MS = 5_000L
private const val UPDATE_MANIFEST_BUDGET_MS = 1_800L

internal data class UpdateCheckResponse(
    val result: UpdateCheckResult,
    val etag: String? = null,
    val cachedRelease: UpdateRelease? = null,
)

internal class UpdateRepository(
    private val client: OkHttpClient,
    private val releasesUrl: HttpUrl = UpdateSource.GITHUB.releasesUrl,
    private val mirrorReleasesUrl: HttpUrl? = UpdateSource.GITCODE.releasesUrl,
    /** How long the slower route may still add to the first answer; 0 (the app) reports the first answer at once. */
    private val otherRouteGraceMs: Long = 0L,
) {
    private data class FeedResponse(
        // A 304 with no stored release has no list to re-evaluate.
        val releases: List<UpdateRelease>? = null,
        val etag: String? = null,
        val error: String? = null,
    )

    private data class GitHubCache(val etag: String, val allowPrerelease: Boolean, val releases: List<UpdateRelease>)

    private data class Asset(val url: HttpUrl, val size: Long, val sha256: String?)

    private data class HttpResult(val code: Int, val etag: String, val body: String)

    @Volatile private var githubCache: GitHubCache? = null

    suspend fun check(
        installedVersionCode: Int,
        ignoredVersionCode: Int,
        etag: String?,
        installedVersionName: String = "",
        persistedRelease: UpdateRelease? = null,
        ignoredVersionName: String = "",
    ): UpdateCheckResponse =
        withContext(Dispatchers.IO) {
            val installed = KireiVersion.parse(installedVersionName)
            val allowPrerelease = installed == null || installed.channel != null
            val storedPrimary = trustedCachedRelease(persistedRelease, allowPrerelease)
            val github = async {
                val cache = githubCache?.takeIf { it.etag == etag && it.allowPrerelease == allowPrerelease }
                fetchFeed(UpdateSource.GITHUB, releasesUrl, allowPrerelease, etag, cache?.releases ?: storedPrimary?.let(::listOf))
            }
            val mirror = mirrorReleasesUrl?.let { url ->
                async { fetchFeed(UpdateSource.GITCODE, url, allowPrerelease) }
            }

            fun result(primary: FeedResponse?, secondary: FeedResponse?): UpdateCheckResult {
                val candidates = eligibleReleases(primary, secondary, storedPrimary)
                return when {
                    candidates.isNotEmpty() -> UpdateSelectionPolicy.select(
                        installedVersionCode, ignoredVersionCode, candidates, installedVersionName, ignoredVersionName,
                    )
                    primary?.releases != null || secondary?.releases != null -> UpdateCheckResult.NoPublishedRelease
                    primary != null && primary.error == null -> UpdateCheckResult.NotModified
                    else -> UpdateCheckResult.Failed(listOfNotNull(primary?.error, secondary?.error).joinToString("；"))
                }
            }

            val primaryFeed: FeedResponse?
            val mirrorFeed: FeedResponse?
            if (mirror == null) {
                primaryFeed = github.await()
                mirrorFeed = null
            } else {
                val (firstSource, firstFeed) = select {
                    github.onAwait { UpdateSource.GITHUB to it }
                    mirror.onAwait { UpdateSource.GITCODE to it }
                }
                val primaryFirst = firstSource == UpdateSource.GITHUB
                val other = if (primaryFirst) mirror else github
                val firstResult = if (primaryFirst) result(firstFeed, null) else result(null, firstFeed)
                // The first route to answer is reported at once and the other one is cancelled, so a slow
                // or stalled route never delays the result. The other route is only merged in when it
                // happens to be done already (or within [otherRouteGraceMs], 0 in the app). Two answers
                // are not conclusive and wait for the other route: a failure, and "no release listed"
                // (an unsynced mirror looks like that while the other route may have releases).
                val secondFeed =
                    if (firstResult is UpdateCheckResult.Failed || firstResult is UpdateCheckResult.NoPublishedRelease) {
                        other.await()
                    } else {
                        val late =
                            when {
                                other.isCompleted -> other.await()
                                otherRouteGraceMs > 0 -> withTimeoutOrNull(otherRouteGraceMs) { other.await() }
                                else -> null
                            }
                        if (late == null) other.cancel()
                        late
                    }
                primaryFeed = if (primaryFirst) firstFeed else secondFeed
                mirrorFeed = if (primaryFirst) secondFeed else firstFeed
            }
            primaryFeed?.etag?.let { newEtag ->
                githubCache = primaryFeed.releases?.let { GitHubCache(newEtag, allowPrerelease, it) }
            }
            UpdateCheckResponse(
                result(primaryFeed, mirrorFeed),
                primaryFeed?.etag,
                primaryFeed?.releases?.maxWithOrNull(updateReleaseOrder),
            )
        }

    private fun eligibleReleases(
        primary: FeedResponse?,
        mirror: FeedResponse?,
        storedPrimary: UpdateRelease?,
    ): List<UpdateRelease> {
        val knownDigest = storedPrimary?.apkSha256.takeIf { primary?.releases == null }
        val knownVersion = KireiVersion.parse(storedPrimary?.versionName)
        val eligibleMirror = mirror?.releases.orEmpty().filter {
            knownDigest == null || KireiVersion.parse(it.versionName) != knownVersion || it.apkSha256 == knownDigest
        }
        return mergeReleases(primary?.releases.orEmpty(), eligibleMirror)
    }

    private fun mergeReleases(primary: List<UpdateRelease>, mirror: List<UpdateRelease>): List<UpdateRelease> {
        val mirrorByVersion = mirror.groupBy { KireiVersion.parse(it.versionName) }
        val primaryVersions = primary.mapTo(mutableSetOf()) { KireiVersion.parse(it.versionName) }
        return primary.map { release ->
            val matchingMirror =
                mirrorByVersion[KireiVersion.parse(release.versionName)]?.firstOrNull {
                    release.apkSha256 != null && release.apkSha256 == it.apkSha256
                }
            if (matchingMirror == null || release.apkUrl == matchingMirror.apkUrl) release
            else release.copy(mirrorApkUrl = matchingMirror.apkUrl)
        } + mirror.filter { KireiVersion.parse(it.versionName) !in primaryVersions }
    }

    private suspend fun fetchFeed(
        source: UpdateSource,
        url: HttpUrl,
        allowPrerelease: Boolean,
        etag: String? = null,
        cached: List<UpdateRelease>? = null,
    ): FeedResponse =
        withTimeoutOrNull(UPDATE_FEED_BUDGET_MS) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", UPDATE_USER_AGENT)
                    .apply {
                        if (source == UpdateSource.GITHUB) {
                            header("Accept", "application/vnd.github+json")
                            header("X-GitHub-Api-Version", "2022-11-28")
                        } else {
                            header("Accept", "application/json")
                        }
                        etag?.takeIf(String::isNotBlank)?.let { header("If-None-Match", it) }
                    }
                    .build()
                val response = fetch(request)
                when (response.code) {
                    304 -> FeedResponse(cached, etag)
                    in 200..299 -> FeedResponse(
                        parseReleases(response.body, source, url, allowPrerelease),
                        response.etag,
                    )
                    else -> FeedResponse(error = "${source.label} 更新检查失败（HTTP ${response.code}）")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                FeedResponse(error = "${source.label} 更新检查失败")
            }
        } ?: FeedResponse(error = "${source.label} 更新检查超时")

    private suspend fun fetch(request: Request): HttpResult =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            HttpResult(it.code, it.header("ETag").orEmpty(), if (it.isSuccessful) it.body.string() else "")
                        }
                    }
                    if (continuation.isActive) continuation.resumeWith(result)
                }
            })
        }

    private suspend fun parseReleases(
        json: String,
        source: UpdateSource,
        feedUrl: HttpUrl,
        allowPrerelease: Boolean,
    ): List<UpdateRelease> {
        val array = JSONArray(json)
        val releases = (0 until array.length()).mapNotNull { index ->
            val release = array.optJSONObject(index) ?: return@mapNotNull null
            if (release.optBoolean("draft")) return@mapNotNull null
            val version = KireiVersion.parse(release.optString("tag_name")) ?: return@mapNotNull null
            val prerelease =
                release.optBoolean("prerelease") || release.optString("release_status") == "pre" || version.channel != null
            if (prerelease && !allowPrerelease) null else version to release
        }
        // Selection only needs the highest valid release from each source. Inspect its
        // declarations first so old releases do not queue extra manifest requests.
        for (versions in releases.groupBy({ it.first }, { it.second }).toSortedMap(reverseOrder()).values) {
            val usable = versions.mapNotNull { parseRelease(it, source, feedUrl) }
            if (usable.isNotEmpty()) return usable
        }
        return emptyList()
    }

    private suspend fun parseRelease(release: JSONObject, source: UpdateSource, feedUrl: HttpUrl): UpdateRelease? {
        val assets = release.optJSONArray("assets") ?: return null
        val assetsByName = linkedMapOf<String, Asset>()
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name").trim()
            val url = asset.optString("browser_download_url").trim().toHttpUrlOrNull() ?: continue
            if (!isTrustedAssetUrl(url, source, feedUrl)) continue
            assetsByName[name] = Asset(
                url,
                asset.optLong("size", 0L).coerceAtLeast(0L),
                UpdateManifestCodec.parseDigest(asset.optString("digest")),
            )
        }

        val tag = release.optString("tag_name")
        val fallbackVersion = KireiVersion.normalize(tag) ?: return null
        val manifest = assetsByName[UPDATE_MANIFEST_ASSET_NAME]?.url?.let { fetchManifest(it) }
        val apkAsset: String
        val apk: Asset
        if (manifest != null) {
            if (KireiVersion.normalize(manifest.versionName) != fallbackVersion) return null
            apkAsset = manifest.apkAsset
            apk = assetsByName[apkAsset] ?: return null
            if ("$apkAsset.sha256" !in assetsByName) return null
            if (apk.sha256 != null && apk.sha256 != manifest.sha256) return null
        } else {
            val fallback = selectFallbackApk(assetsByName) ?: return null
            apkAsset = fallback.key
            apk = fallback.value
            if (source == UpdateSource.GITCODE && apk.sha256 == null) return null
        }

        return UpdateRelease(
            releaseId = release.optLong("id", 0L),
            tagName = tag,
            releaseName = release.optString("name").ifBlank { tag },
            notes = release.optString("body"),
            pageUrl = source.releasePage(tag),
            apkUrl = apk.url.toString(),
            apkSize = apk.size,
            manifest = manifest,
            apkAssetName = apkAsset,
            fallbackVersionName = if (manifest == null) fallbackVersion else "",
            releaseAssetSha256 = apk.sha256,
        )
    }

    private fun selectFallbackApk(assets: Map<String, Asset>): Map.Entry<String, Asset>? {
        val apks =
            assets.entries.filter { (name, _) ->
                val lower = name.lowercase()
                lower.endsWith(".apk") && "debug" !in lower && "demo" !in lower
            }
        val candidates = apks.filter { "arm64" in it.key.lowercase() }.ifEmpty { apks }
        return candidates.singleOrNull()
            ?: candidates.singleOrNull { it.key.equals("app-release.apk", ignoreCase = true) }
    }

    private suspend fun fetchManifest(url: HttpUrl): UpdateManifest? =
        withTimeoutOrNull(UPDATE_MANIFEST_BUDGET_MS) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("Accept", "application/octet-stream")
                    .header("User-Agent", UPDATE_USER_AGENT)
                    .build()
                val response = fetch(request)
                if (response.code in 200..299) UpdateManifestCodec.parse(response.body) else null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

    private fun isTrustedAssetUrl(url: HttpUrl, source: UpdateSource, feedUrl: HttpUrl): Boolean =
        source.ownsAsset(url) || (feedUrl.isUpdateLoopback() && url.host == feedUrl.host && url.port == feedUrl.port)

    private fun trustedCachedRelease(release: UpdateRelease?, allowPrerelease: Boolean): UpdateRelease? {
        val cached = release ?: return null
        val url = cached.apkUrl.toHttpUrlOrNull() ?: return null
        if (!isTrustedAssetUrl(url, UpdateSource.GITHUB, releasesUrl)) return null
        val version = KireiVersion.parse(cached.versionName) ?: return null
        if (!allowPrerelease && version.channel != null) return null
        return cached
    }
}
