package com.kireibox.update

import com.kireibox.data.UpdateRepository
import com.kireibox.data.UpdateCheckResult
import com.kireibox.data.UpdateRelease
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class UpdateRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: UpdateRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            UpdateRepository(
                client = OkHttpClient(),
                releasesUrl = server.url("/repos/Yukin0a/KireiBox/releases?per_page=20"),
                mirrorReleasesUrl = null,
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun emptyPublicReleaseListReturnsNoPublishedReleaseAndStoresEtag() =
        runTest {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("ETag", "release-etag")
                    .setBody("[]"),
            )

            val response = repository.check(19, ignoredVersionCode = 0, etag = null)

            assertEquals(UpdateCheckResult.NoPublishedRelease, response.result)
            assertEquals("release-etag", response.etag)
        }

    @Test
    fun readsPrereleaseManifestAndSelectsItsApkAsset() =
        runTest {
            val manifestUrl = server.url("/assets/kireibox-update.json")
            val apkUrl = server.url("/assets/KireiBox-alpha14.apk")
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """[
                  {
                    "id": 200,
                    "tag_name": "v0.5.0-alpha.14",
                    "name": "Alpha 14",
                    "body": "修复和更新",
                    "html_url": "https://github.com/Yukin0a/KireiBox/releases/tag/v0.5.0-alpha.14",
                    "draft": false,
                    "prerelease": true,
                    "assets": [
                      {"name":"kireibox-update.json","browser_download_url":"$manifestUrl","size":512},
                      {"name":"KireiBox-alpha14.apk","browser_download_url":"$apkUrl","size":123456},
                      {"name":"KireiBox-alpha14.apk.sha256","browser_download_url":"$apkUrl.sha256","size":96}
                    ]
                  }
                ]""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson(versionCode = 20)))

            val response = repository.check(19, ignoredVersionCode = 0, etag = null)

            val available = response.result as UpdateCheckResult.Available
            assertEquals(20, available.release.versionCode)
            assertEquals(apkUrl.toString(), available.release.apkUrl)
            assertEquals(123456L, available.release.apkSize)
        }

    @Test
    fun releaseWithoutChecksumSidecarIsSkipped() =
        runTest {
            val manifestUrl = server.url("/assets/kireibox-update.json")
            val apkUrl = server.url("/assets/KireiBox-alpha14.apk")
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """[{
                  "id": 201,
                  "tag_name": "v0.5.0-alpha.14",
                  "name": "Alpha 14",
                  "body": "missing checksum sidecar",
                  "html_url": "https://github.com/Yukin0a/KireiBox/releases/tag/v0.5.0-alpha.14",
                  "draft": false,
                  "prerelease": true,
                  "assets": [
                    {"name":"kireibox-update.json","browser_download_url":"$manifestUrl","size":512},
                    {"name":"KireiBox-alpha14.apk","browser_download_url":"$apkUrl","size":123456}
                  ]
                }]""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson(versionCode = 20)))

            val response = repository.check(19, ignoredVersionCode = 0, etag = null)

            assertEquals(UpdateCheckResult.NoPublishedRelease, response.result)
        }

    @Test
    fun bareOfficialApkReleaseIsUsableAndComparedByTag() =
        runTest {
            val apkUrl = server.url("/assets/app-release.apk")
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """[{
                  "id": 190,
                  "tag_name": "v0.5.0-alpha.13",
                  "name": "0.5.0-alpha.13",
                  "body": "existing public release",
                  "html_url": "https://github.com/Yukin0a/KireiBox/releases/tag/v0.5.0-alpha.13",
                  "draft": false,
                  "prerelease": true,
                  "assets": [
                    {"name":"app-release.apk","browser_download_url":"$apkUrl","size":57766345}
                  ]
                }]""",
                ),
            )

            val response =
                repository.check(
                    installedVersionCode = 18,
                    ignoredVersionCode = 0,
                    etag = null,
                    installedVersionName = "0.5.0-alpha.12",
                )

            val release = (response.result as UpdateCheckResult.Available).release
            assertEquals("0.5.0-alpha.13", release.versionName)
            assertEquals("app-release.apk", release.apkAsset)
            assertEquals(false, release.hasStrictManifest)
        }

    @Test
    fun alpha15TreatsExistingAlpha13BareReleaseAsUpToDate() =
        runTest {
            val apkUrl = server.url("/assets/app-release.apk")
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """[{"id":190,"tag_name":"v0.5.0-alpha.13","name":"Alpha 13","body":"",""" +
                        """"html_url":"https://github.com/Yukin0a/KireiBox/releases/tag/v0.5.0-alpha.13",""" +
                        """"draft":false,"prerelease":true,"assets":[{"name":"app-release.apk","browser_download_url":"$apkUrl","size":12}]}]""",
                ),
            )

            val response = repository.check(22, 0, null, "0.5.0-alpha.15")

            assertEquals(UpdateCheckResult.UpToDate, response.result)
        }

    @Test
    fun persistedReleaseRestoresSelectionAfterProcessRestartAnd304() =
        runTest {
            val cached =
                UpdateRelease(
                    releaseId = 190,
                    tagName = "v0.5.0-alpha.13",
                    releaseName = "Alpha 13",
                    notes = "notes",
                    pageUrl = "https://github.com/Yukin0a/KireiBox/releases/tag/v0.5.0-alpha.13",
                    apkUrl = server.url("/assets/app-release.apk").toString(),
                    apkSize = 12,
                    apkAssetName = "app-release.apk",
                    fallbackVersionName = "0.5.0-alpha.13",
                )
            server.enqueue(MockResponse().setResponseCode(304))

            val response = repository.check(18, 0, "etag", "0.5.0-alpha.12", cached)

            assertTrue(response.result is UpdateCheckResult.Available)
            assertEquals(190L, response.cachedRelease?.releaseId)
        }

    @Test
    fun draftAndMalformedReleasesAreSkipped() =
        runTest {
            val manifestUrl = server.url("/assets/bad-manifest.json")
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """[
                  {"id":1,"tag_name":"draft","name":"draft","body":"","html_url":"https://example.com","draft":true,"prerelease":true,"assets":[]},
                  {"id":2,"tag_name":"bad","name":"bad","body":"","html_url":"https://example.com","draft":false,"prerelease":true,"assets":[
                    {"name":"kireibox-update.json","browser_download_url":"$manifestUrl","size":100}
                  ]}
                ]""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

            val response = repository.check(19, ignoredVersionCode = 0, etag = null)

            assertEquals(UpdateCheckResult.NoPublishedRelease, response.result)
        }

    @Test
    fun conditionalRequestReturnsNotModifiedWithoutFetchingAssets() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(304))

            val response = repository.check(19, ignoredVersionCode = 0, etag = "old-etag")

            assertEquals(UpdateCheckResult.NotModified, response.result)
            assertEquals("old-etag", server.takeRequest().getHeader("If-None-Match"))
            assertEquals(1, server.requestCount)
        }

    @Test
    fun conditionalRequestReusesResultCachedInCurrentProcess() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(200).setHeader("ETag", "same").setBody("[]"))
            server.enqueue(MockResponse().setResponseCode(304))

            val first = repository.check(19, ignoredVersionCode = 0, etag = null)
            val second = repository.check(19, ignoredVersionCode = 0, etag = first.etag)

            assertEquals(UpdateCheckResult.NoPublishedRelease, second.result)
        }

    @Test
    fun invalidReleasesJsonIsReportedAsFailure() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(200).setBody("not-json"))

            val response = repository.check(19, ignoredVersionCode = 0, etag = null)

            assertTrue(response.result is UpdateCheckResult.Failed)
        }

    @Test
    fun rateLimitResponseIsReportedAsFailureWithoutThrowing() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(403).setBody("rate limited"))

            val response = repository.check(19, ignoredVersionCode = 0, etag = null)

            assertTrue(response.result is UpdateCheckResult.Failed)
        }

    @Test
    fun matchingPublishedDigestsEnableMirrorAndRefreshItAfterGitHubReturns304() =
        runTest {
            MockWebServer().use { mirror ->
                val primary = server.url("/github.apk")
                val mirrorApk = mirror.url("/mirror.apk")
                server.enqueue(MockResponse().setHeader("ETag", "github-etag").setBody(bareRelease(primary.toString())))
                mirror.enqueue(MockResponse().setBody(bareRelease(mirrorApk.toString())))
                val first = dualSource(mirror, graceMs = 2_000).check(19, 0, null, "0.5.0-alpha.13")
                val release = (first.result as UpdateCheckResult.Available).release
                assertEquals(primary.toString(), release.apkUrl)
                assertEquals(mirrorApk.toString(), release.mirrorApkUrl)
                assertNull(first.cachedRelease?.mirrorApkUrl)

                server.enqueue(MockResponse().setResponseCode(304))
                mirror.enqueue(MockResponse().setBody(bareRelease(mirrorApk.toString(), sha256 = "b".repeat(64))))
                val second = dualSource(mirror, graceMs = 2_000).check(19, 0, first.etag, "0.5.0-alpha.13", first.cachedRelease)
                val refreshed = (second.result as UpdateCheckResult.Available).release
                assertEquals(primary.toString(), refreshed.apkUrl)
                assertNull(refreshed.mirrorApkUrl)
                server.takeRequest()
                mirror.takeRequest()
                assertEquals("github-etag", server.takeRequest().getHeader("If-None-Match"))
                assertNull(mirror.takeRequest().getHeader("If-None-Match"))
            }
        }

    @Test
    fun mirrorStillFindsUpdateWhenGitHubFails() =
        runTest {
            MockWebServer().use { mirror ->
                val apk = mirror.url("/mirror.apk").toString()
                server.enqueue(MockResponse().setResponseCode(403))
                mirror.enqueue(MockResponse().setBody(bareRelease(apk)))

                val response = dualSource(mirror).check(19, 0, "old-etag", "0.5.0-alpha.13")

                val release = (response.result as UpdateCheckResult.Available).release
                assertEquals(apk, release.apkUrl)
                assertEquals("https://gitcode.com/Yukin0a/KireiBox/releases/tag/v0.5.0-alpha.14", release.pageUrl)
                assertNull(response.etag)
                assertNull(response.cachedRelease)
            }
        }

    @Test
    fun mirrorCannotReplaceKnownGitHubApkWithDifferentBytesDuringGitHubOutage() =
        runTest {
            MockWebServer().use { mirror ->
                val primary = server.url("/github.apk")
                server.enqueue(MockResponse().setHeader("ETag", "github-etag").setBody(bareRelease(primary.toString())))
                val first = repository.check(19, 0, null, "0.5.0-alpha.13")
                server.enqueue(MockResponse().setResponseCode(503))
                mirror.enqueue(MockResponse().setBody(bareRelease(mirror.url("/mirror.apk").toString(), sha256 = "b".repeat(64))))

                val response = dualSource(mirror).check(19, 0, first.etag, "0.5.0-alpha.13", first.cachedRelease)

                assertEquals(UpdateCheckResult.NoPublishedRelease, response.result)
            }
        }

    @Test
    fun newerGitHubReleaseWinsWhileMirrorStillListsOldVersion() =
        runTest {
            MockWebServer().use { mirror ->
                val primary = server.url("/new.apk").toString()
                server.enqueue(MockResponse().setBody(bareRelease(primary, tag = "v0.5.0-alpha.15")))
                mirror.enqueue(MockResponse().setBody(bareRelease(mirror.url("/old.apk").toString())))

                val response = dualSource(mirror, graceMs = 2_000).check(19, 0, null, "0.5.0-alpha.13")

                val release = (response.result as UpdateCheckResult.Available).release
                assertEquals(primary, release.apkUrl)
                assertNull(release.mirrorApkUrl)
            }
        }

    @Test
    fun updatedMirrorIsCheckedEvenWhenGitHubReturnsAnOlderRelease() =
        runTest {
            MockWebServer().use { mirror ->
                val apk = mirror.url("/new.apk").toString()
                server.enqueue(MockResponse().setBody(bareRelease(server.url("/older.apk").toString())))
                mirror.enqueue(MockResponse().setBody(bareRelease(apk, tag = "v0.5.0-alpha.15")))

                val response = dualSource(mirror, graceMs = 2_000).check(20, 0, null, "0.5.0-alpha.14")

                assertEquals(apk, (response.result as UpdateCheckResult.Available).release.apkUrl)
            }
        }

    @Test
    fun fastMirrorCancelsStalledGitHubAfterBothWereTried() = runTest {
        MockWebServer().use { mirror ->
            val apk = mirror.url("/mirror.apk").toString()
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            mirror.enqueue(MockResponse().setBody(bareRelease(apk)))
            val cancelled = CountDownLatch(1)

            val result = observingRoutes(mirror, server, cancelled).check(19, 0, null, "0.5.0-alpha.13")

            assertEquals(apk, (result.result as UpdateCheckResult.Available).release.apkUrl)
            assertTrue(cancelled.await(1, TimeUnit.SECONDS))
            assertEquals(1, server.requestCount)
            assertEquals(1, mirror.requestCount)
        }
    }

    @Test
    fun fastGitHubCancelsStalledMirrorAfterBothWereTried() = runTest {
        MockWebServer().use { mirror ->
            val apk = server.url("/github.apk").toString()
            server.enqueue(MockResponse().setBody(bareRelease(apk)))
            mirror.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val cancelled = CountDownLatch(1)

            val result = observingRoutes(mirror, mirror, cancelled).check(19, 0, null, "0.5.0-alpha.13")

            assertEquals(apk, (result.result as UpdateCheckResult.Available).release.apkUrl)
            assertTrue(cancelled.await(1, TimeUnit.SECONDS))
            assertEquals(1, server.requestCount)
            assertEquals(1, mirror.requestCount)
        }
    }

    @Test
    fun firstAnswerIsReportedWithoutWaitingForANewerReleaseOnTheOtherRoute() = runTest {
        MockWebServer().use { mirror ->
            server.enqueue(MockResponse().setBody(bareRelease(server.url("/older.apk").toString())))
            mirror.enqueue(
                MockResponse().setHeadersDelay(1200, TimeUnit.MILLISECONDS)
                    .setBody(bareRelease(mirror.url("/newer.apk").toString(), tag = "v0.5.0-alpha.15")),
            )
            val cancelled = CountDownLatch(1)

            val started = System.nanoTime()
            val result = observingRoutes(mirror, mirror, cancelled).check(20, 0, null, "0.5.0-alpha.14")
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

            assertEquals(UpdateCheckResult.UpToDate, result.result)
            assertTrue("answered after $elapsedMs ms", elapsedMs < 1_000)
            assertTrue(cancelled.await(1, TimeUnit.SECONDS))
        }
    }

    @Test
    fun anEmptyReleaseListIsNotConclusiveAndWaitsForTheOtherRoute() = runTest {
        MockWebServer().use { mirror ->
            val apk = mirror.url("/mirror.apk").toString()
            server.enqueue(MockResponse().setBody("[]"))
            mirror.enqueue(MockResponse().setHeadersDelay(500, TimeUnit.MILLISECONDS).setBody(bareRelease(apk)))

            val result = dualSource(mirror).check(19, 0, null, "0.5.0-alpha.13")

            assertEquals(apk, (result.result as UpdateCheckResult.Available).release.apkUrl)
        }
    }

    @Test
    fun upToDateAnswerDoesNotWaitOutAStalledOtherRoute() = runTest {
        MockWebServer().use { mirror ->
            server.enqueue(MockResponse().setBody(bareRelease(server.url("/current.apk").toString())))
            mirror.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val cancelled = CountDownLatch(1)

            val started = System.nanoTime()
            val result = observingRoutes(mirror, mirror, cancelled).check(20, 0, null, "0.5.0-alpha.14")
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

            assertEquals(UpdateCheckResult.UpToDate, result.result)
            assertTrue("answered after $elapsedMs ms, the stalled route must not be waited out", elapsedMs < 1_000)
            assertTrue(cancelled.await(1, TimeUnit.SECONDS))
        }
    }

    @Test
    fun failedFirstRouteStillWaitsForTheOtherOne() = runTest {
        MockWebServer().use { mirror ->
            val apk = mirror.url("/slow-but-working.apk").toString()
            server.enqueue(MockResponse().setResponseCode(503))
            mirror.enqueue(MockResponse().setHeadersDelay(1500, TimeUnit.MILLISECONDS).setBody(bareRelease(apk)))

            val result = dualSource(mirror).check(19, 0, null, "0.5.0-alpha.13")

            assertEquals(apk, (result.result as UpdateCheckResult.Available).release.apkUrl)
        }
    }

    @Test
    fun validNewestReleaseSkipsOlderManifestRequestsEvenInUnsortedFeed() = runTest {
        val older = """{"tag_name":"v0.5.0-alpha.13","assets":[
            {"name":"kireibox-update.json","browser_download_url":"${server.url("/older-manifest")}"}
        ]}"""
        val latest = bareRelease(server.url("/latest.apk").toString()).removePrefix("[").removeSuffix("]")
        server.enqueue(MockResponse().setBody("[$older,$latest]"))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val result = repository.check(19, 0, null, "0.5.0-alpha.13")

        assertEquals("0.5.0-alpha.14", (result.result as UpdateCheckResult.Available).release.versionName)
        assertEquals(1, server.requestCount)
    }

    private fun observingRoutes(mirror: MockWebServer, slow: MockWebServer, cancelled: CountDownLatch): UpdateRepository {
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun canceled(call: Call) {
                if (call.request().url.port == slow.port) cancelled.countDown()
            }
        }).build()
        return UpdateRepository(client, server.url("/releases"), mirror.url("/releases"))
    }

    /** [graceMs] > 0 lets both routes answer before the result is built, so merging them is deterministic. */
    private fun dualSource(mirror: MockWebServer, graceMs: Long = 0L) =
        UpdateRepository(OkHttpClient(), server.url("/releases"), mirror.url("/releases"), graceMs)

    private fun bareRelease(apkUrl: String, tag: String = "v0.5.0-alpha.14", sha256: String = "a".repeat(64)) =
        """[{"tag_name":"$tag","assets":[{"name":"app-release.apk","type":"attach",
            "browser_download_url":"$apkUrl","size":12,"digest":"sha256:$sha256"}]}]"""

    private fun manifestJson(versionCode: Int) =
        """{
      "schemaVersion": 1,
      "packageName": "com.kireibox.app",
      "versionCode": $versionCode,
      "versionName": "0.5.0-alpha.14",
      "minSdk": 26,
      "abis": ["arm64-v8a"],
      "apkAsset": "KireiBox-alpha14.apk",
      "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
      "signingCertSha256": "aabbccddeeff00112233445566778899aabbccddeeff00112233445566778899"
    }"""
}
