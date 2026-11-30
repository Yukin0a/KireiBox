package com.kireibox.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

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

internal data class UpdateCheckResponse(
    val result: UpdateCheckResult,
    val etag: String? = null,
    val cachedRelease: UpdateRelease? = null,
)

internal class UpdateRepository(
    private val client: OkHttpClient,
    private val releasesUrl: HttpUrl = UpdateSource.GITHUB.releasesUrl,
    private val mirrorReleasesUrl: HttpUrl? = UpdateSource.GITCODE.releasesUrl,
) {
    private data class FeedResponse(
        // A 304 with no stored release has no list to re-evaluate.
        val releases: List<UpdateRelease>? = null,
        val etag: String? = null,
        val error: String? = null,
    )

    private data class GitHubCache(val etag: String, val allowPrerelease: Boolean, val releases: List<UpdateRelease>)

    private data class Asset(val url: HttpUrl, val size: Long, val sha256: String?)

    private var githubCache: GitHubCache? = null

    suspend fun check(
        installedVersionCode: Int,
        ignoredVersionCode: Int,
        etag: String?,
        installedVersionName: String = "",
        persistedRelease: UpdateRelease? = null,
        ignoredVersionName: String = "",
    ): UpdateCheckResponse =
        coroutineScope {
            val installed = KireiVersion.parse(installedVersionName)
            val allowPrerelease = installed == null || installed.channel != null
            val storedPrimary = trustedCachedRelease(persistedRelease, allowPrerelease)
            val github =
                async(Dispatchers.IO) {
                    val cache = githubCache?.takeIf { it.etag == etag && it.allowPrerelease == allowPrerelease }
                    fetchFeed(UpdateSource.GITHUB, releasesUrl, allowPrerelease, etag, cache?.releases ?: storedPrimary?.let(::listOf))
                }
            val mirror =
                mirrorReleasesUrl?.let { url ->
                    async(Dispatchers.IO) { fetchFeed(UpdateSource.GITCODE, url, allowPrerelease) }
                }
            val primaryFeed = github.await()
            val mirrorFeed = mirror?.await()
            primaryFeed.etag?.let { newEtag ->
                githubCache = primaryFeed.releases?.let { GitHubCache(newEtag, allowPrerelease, it) }
            }

            val primaryReleases = primaryFeed.releases.orEmpty()
            // Keep a previously verified release digest when the primary feed is unavailable.
            val knownDigest = storedPrimary?.apkSha256.takeIf { primaryFeed.releases == null }
            val knownVersion = KireiVersion.parse(storedPrimary?.versionName)
            val mirrorReleases = mirrorFeed?.releases.orEmpty().filter {
                knownDigest == null || KireiVersion.parse(it.versionName) != knownVersion || it.apkSha256 == knownDigest
            }
            val candidates = mergeReleases(primaryReleases, mirrorReleases)
            val errors = listOfNotNull(primaryFeed.error, mirrorFeed?.error)
            val result =
                when {
                    candidates.isNotEmpty() -> UpdateSelectionPolicy.select(
                        installedVersionCode, ignoredVersionCode, candidates, installedVersionName, ignoredVersionName,
                    )
                    primaryFeed.releases != null || mirrorFeed?.releases != null -> UpdateCheckResult.NoPublishedRelease
                    primaryFeed.error == null -> UpdateCheckResult.NotModified
                    else -> UpdateCheckResult.Failed(errors.joinToString("；"))
                }
            UpdateCheckResponse(result, primaryFeed.etag, primaryReleases.maxWithOrNull(updateReleaseOrder))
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

    private fun fetchFeed(
        source: UpdateSource,
        url: HttpUrl,
        allowPrerelease: Boolean,
        etag: String? = null,
        cached: List<UpdateRelease>? = null,
    ): FeedResponse =
        try {
            val request =
                Request.Builder()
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
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 304 -> FeedResponse(cached, etag)
                    response.isSuccessful -> FeedResponse(
                        parseReleases(response.body.string(), source, url, allowPrerelease),
                        response.header("ETag").orEmpty(),
                    )
                    else -> FeedResponse(error = "${source.label} 更新检查失败（HTTP ${response.code}）")
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            FeedResponse(error = "${source.label} 更新检查失败")
        }

    private fun parseReleases(
        json: String,
        source: UpdateSource,
        feedUrl: HttpUrl,
        allowPrerelease: Boolean,
    ): List<UpdateRelease> {
        val array = JSONArray(json)
        return buildList {
            for (index in 0 until array.length()) {
                val release = array.optJSONObject(index) ?: continue
                if (release.optBoolean("draft")) continue
                val version = KireiVersion.parse(release.optString("tag_name")) ?: continue
                val prerelease =
                    release.optBoolean("prerelease") || release.optString("release_status") == "pre" || version.channel != null
                if (prerelease && !allowPrerelease) continue
                parseRelease(release, source, feedUrl)?.let(::add)
            }
        }
    }

    private fun parseRelease(release: JSONObject, source: UpdateSource, feedUrl: HttpUrl): UpdateRelease? {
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
        val manifest = assetsByName[UPDATE_MANIFEST_ASSET_NAME]?.url?.let(::fetchManifest)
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

    private fun fetchManifest(url: HttpUrl): UpdateManifest? =
        runCatching {
            val request =
                Request.Builder()
                    .url(url)
                    .header("Accept", "application/octet-stream")
                    .header("User-Agent", UPDATE_USER_AGENT)
                    .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) UpdateManifestCodec.parse(response.body.string()) else null
            }
        }.getOrNull()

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
