package com.kireibox.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.role
import com.kireibox.data.CloudCoverDiskCache
import com.kireibox.data.Game
import com.kireibox.data.downloadCoverPreview
import com.kireibox.ui.home.ImmersiveBackdropBlurCache
import com.kireibox.ui.home.SpotlightCarouselPolicy
import com.kireibox.ui.library.Alpha11KireiBoxAppIntegration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

// Cover bitmap caches, decoding pipeline and the rememberCover entry point.

internal object CoverBitmapCache : LruCache<String, Bitmap>(CoverBitmapCaches.scaledKib(CoverImageRole.THUMBNAIL, Runtime.getRuntime().maxMemory())) {
    override fun sizeOf(
        key: String,
        value: Bitmap
    ): Int = value.allocationByteCount / 1024
}

internal object LibraryCardCoverBitmapCache : LruCache<String, Bitmap>(Alpha11KireiBoxAppIntegration.cacheBudgetKib(CoverImageRole.LIBRARY_CARD)) {
    override fun sizeOf(
        key: String,
        value: Bitmap
    ): Int = value.allocationByteCount / 1024
}

internal object HeroCoverBitmapCache : LruCache<String, Bitmap>(CoverBitmapCaches.scaledKib(CoverImageRole.HERO, Runtime.getRuntime().maxMemory())) {
    override fun sizeOf(
        key: String,
        value: Bitmap
    ): Int = value.allocationByteCount / 1024
}

internal object BackdropCoverBitmapCache : LruCache<String, Bitmap>(Alpha11KireiBoxAppIntegration.cacheBudgetKib(CoverImageRole.IMMERSIVE_BACKDROP)) {
    override fun sizeOf(
        key: String,
        value: Bitmap
    ): Int = value.allocationByteCount / 1024
}

internal val CoverDecodeSemaphore = Semaphore(CoverDecodePolicy.MAX_PARALLEL_DECODES)

/**
 * Previews (a small cover decoded in a few milliseconds) have a gate of their own, so a card that is
 * scrolling past gets its preview at once instead of queueing behind the full-size decodes.
 */
internal val CoverPreviewDecodeSemaphore = Semaphore(CoverDecodePolicy.MAX_PARALLEL_PREVIEW_DECODES)

internal val CoverLoadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
internal val CoverLoads =
    CoverLoadCoordinator<CoverImageRequest, Bitmap>(
        scope = CoverLoadScope,
        readCache = ::cachedCover,
        writeCache = ::putCachedCover,
    )

internal val CoverPreviewClient =
    okhttp3.OkHttpClient.Builder()
        .connectTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .build()

internal suspend fun releaseLauncherCoverResources() {
    CoverLoads.cancelAll()
    CoverPreviewClient.dispatcher.cancelAll()
    CoverPreviewClient.connectionPool.evictAll()
    CoverBitmapCache.evictAll()
    LibraryCardCoverBitmapCache.evictAll()
    HeroCoverBitmapCache.evictAll()
    BackdropCoverBitmapCache.evictAll()
    ImmersiveBackdropBlurCache.evictAll()
    com.kireibox.ui.home.ShelfTextureCache.evictMemory()
    CoverToneExtractor.clearCache()
}

/** Use the same device limits for display, prefetch and tone/blur cache identity. */
internal fun deviceCoverRequest(
    context: Context,
    uri: String,
    role: CoverImageRole,
    widthPx: Int,
    heightPx: Int,
    blurred: Boolean = false,
    sourceKey: String = "",
): CoverImageRequest {
    val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    return CoverDecodePolicy.request(uri, role, widthPx, heightPx, blurred, sourceKey, memory.memoryClass, memory.isLowRamDevice)
}

@Composable
@Suppress("LongParameterList") // one parameter per facet of the cover request; every caller names only what it needs
internal fun rememberCover(
    uri: String?,
    role: CoverImageRole = CoverImageRole.THUMBNAIL,
    componentWidthPx: Int = CoverDecodePolicy.TARGET_WIDTH_PX,
    componentHeightPx: Int = CoverDecodePolicy.TARGET_HEIGHT_PX,
    blurred: Boolean = false,
    sourceKey: String = "",
    /**
     * Show a small preview of the cover while the full-size one decodes. A card that scrolls past
     * quickly is gone before a full-size decode (a few hundred milliseconds) finishes, so without a
     * preview it only ever showed the default cover.
     */
    previewFirst: Boolean = false,
): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val request =
        remember(uri, role, componentWidthPx, componentHeightPx, blurred, sourceKey) {
            uri?.takeIf { it.isNotBlank() }?.let {
                deviceCoverRequest(context, it, role, componentWidthPx, componentHeightPx, blurred, sourceKey)
            }
        }
    val previewRequest =
        remember(request?.cacheKey, previewFirst) {
            request?.takeIf { previewFirst && it.role != CoverImageRole.THUMBNAIL }
                ?.let { previewCoverRequest(context, it.uri, it.blurred, it.sourceKey) }
        }

    data class LoadedCover(val displayKey: CoverDisplayKey, val bitmap: ImageBitmap)
    // A card that has just entered composition (a fast swipe brings in a new one every few frames)
    // reads an already decoded bitmap at once instead of painting the default cover for a frame.
    val cachedNow =
        remember(request?.cacheKey) {
            request?.let(::cachedCover)?.takeUnless { it.isRecycled }?.asImageBitmap()
        }
    val previewNow =
        remember(previewRequest?.cacheKey) {
            previewRequest?.let(::cachedCover)?.takeUnless { it.isRecycled }?.asImageBitmap()
        }
    val loaded =
        produceState<LoadedCover?>(null, request?.cacheKey) {
            if (value?.displayKey != request?.displayKey) value = null
            if (request == null) return@produceState
            if (previewRequest != null && cachedNow == null) {
                // Only the preview is shown until the full-size cover is ready; if that never
                // arrives the preview stays rather than the default cover.
                withContext(Dispatchers.IO) { loadPreviewCover(context, previewRequest) }
                    ?.let { value = LoadedCover(request.displayKey, it.asImageBitmap()) }
            }
            withContext(Dispatchers.IO) { loadFullCover(context, request) }
                ?.let { value = LoadedCover(request.displayKey, it.asImageBitmap()) }
        }.value
    return loaded?.takeIf { it.displayKey == request?.displayKey }?.bitmap ?: cachedNow ?: previewNow
}

/**
 * The preview of the cover at [uri]: the same cover (and blur) in the small cached size, or null for
 * a catalogue cover — that is a download, and fetching it twice would cost more than the preview saves.
 */
internal fun previewCoverRequest(
    context: Context,
    uri: String,
    blurred: Boolean,
    sourceKey: String = "",
): CoverImageRequest? {
    val scheme = Uri.parse(uri).scheme
    if (scheme == "http" || scheme == "https") return null
    return deviceCoverRequest(context, uri, CoverImageRole.THUMBNAIL, CoverDecodePolicy.TARGET_WIDTH_PX, CoverDecodePolicy.TARGET_HEIGHT_PX, blurred, sourceKey)
}

/** Decodes (or finds) the preview of a cover; null when it cannot be decoded. */
internal suspend fun loadPreviewCover(
    context: Context,
    request: CoverImageRequest,
): Bitmap? = CoverLoads.load(request) { CoverPreviewDecodeSemaphore.withPermit { decodeSampledCover(context, request) } }

/**
 * Decodes (or finds) a cover, trying again when the first attempt gives nothing. A decode can fail
 * for a moment — memory pressure, or the load being cancelled by a memory trim while the cover is
 * still on screen — and a card that gave up then showed the default cover until it was rebuilt.
 */
internal suspend fun loadFullCover(
    context: Context,
    request: CoverImageRequest,
): Bitmap? {
    // A catalogue cover is a download with its own failure handling; only files on the device retry.
    val scheme = Uri.parse(request.uri).scheme
    val retries = if (scheme == "http" || scheme == "https") 0 else COVER_LOAD_RETRY_DELAYS_MS.size
    var attempt = 0
    while (true) {
        CoverLoads.load(request) { CoverDecodeSemaphore.withPermit { decodeSampledCover(context, request) } }?.let { return it }
        if (attempt >= retries) return null
        delay(COVER_LOAD_RETRY_DELAYS_MS[attempt])
        attempt += 1
    }
}

private val COVER_LOAD_RETRY_DELAYS_MS = longArrayOf(400L, 1_200L)

internal fun coverCacheKey(
    uri: String?,
    role: CoverImageRole,
    componentWidthPx: Int,
    componentHeightPx: Int,
    blurred: Boolean = false,
    context: Context? = null,
): String? =
    uri?.takeIf { it.isNotBlank() }?.let {
        (
            context?.let { ctx -> deviceCoverRequest(ctx, it, role, componentWidthPx, componentHeightPx, blurred) }
                ?: CoverDecodePolicy.request(it, role, componentWidthPx, componentHeightPx, blurred)
        ).cacheKey
    }

@Composable
internal fun HeroCoverPrefetch(
    pages: List<Game>,
    currentPage: Int,
    componentWidthPx: Int,
    componentHeightPx: Int,
) {
    val context = LocalContext.current.applicationContext
    val nsfwBlurEnabled = LocalNsfwBlurEnabled.current
    LaunchedEffect(pages, currentPage, componentWidthPx, componentHeightPx, nsfwBlurEnabled) {
        withContext(Dispatchers.IO) {
            SpotlightCarouselPolicy.prefetchIndexes(currentPage, pages.size).drop(1).forEach { index ->
                val source = pages[index].coverUri ?: return@forEach
                val request =
                    deviceCoverRequest(
                        context = context,
                        uri = source,
                        role = CoverImageRole.HERO,
                        widthPx = componentWidthPx,
                        heightPx = componentHeightPx,
                        blurred = pages[index].nsfw && nsfwBlurEnabled,
                    )
                CoverLoads.load(request) {
                    CoverDecodeSemaphore.withPermit { decodeSampledCover(context, request) }
                }
            }
        }
    }
}

internal fun cachedCover(request: CoverImageRequest): Bitmap? =
    when (request.role) {
        CoverImageRole.THUMBNAIL -> CoverBitmapCache.get(request.cacheKey)
        CoverImageRole.LIBRARY_CARD -> LibraryCardCoverBitmapCache.get(request.cacheKey)
        CoverImageRole.HERO -> HeroCoverBitmapCache.get(request.cacheKey)
        CoverImageRole.IMMERSIVE_BACKDROP -> BackdropCoverBitmapCache.get(request.cacheKey)
    }

internal fun putCachedCover(
    request: CoverImageRequest,
    bitmap: Bitmap
) {
    when (request.role) {
        CoverImageRole.THUMBNAIL -> CoverBitmapCache.put(request.cacheKey, bitmap)
        CoverImageRole.LIBRARY_CARD -> LibraryCardCoverBitmapCache.put(request.cacheKey, bitmap)
        CoverImageRole.HERO -> HeroCoverBitmapCache.put(request.cacheKey, bitmap)
        CoverImageRole.IMMERSIVE_BACKDROP -> BackdropCoverBitmapCache.put(request.cacheKey, bitmap)
    }
}

internal fun requiresContentResolverStream(scheme: String?): Boolean = scheme == "content" || scheme == "android.resource"

internal fun constrainDecodedCover(
    bitmap: Bitmap?,
    request: CoverImageRequest
): Bitmap? {
    if (bitmap == null || request.role !in setOf(CoverImageRole.LIBRARY_CARD, CoverImageRole.HERO)) return bitmap
    val size =
        CoverDecodePolicy.libraryCardScaledSize(
            decodedWidthPx = bitmap.width,
            decodedHeightPx = bitmap.height,
            targetWidthPx = request.targetWidthPx,
            targetHeightPx = request.targetHeightPx,
        ) ?: return bitmap
    if (size.widthPx == bitmap.width && size.heightPx == bitmap.height) return bitmap
    val scaled = Bitmap.createScaledBitmap(bitmap, size.widthPx, size.heightPx, true)
    if (scaled !== bitmap && !bitmap.isRecycled) bitmap.recycle()
    return scaled
}

internal fun finishDecodedCover(
    context: Context,
    bitmap: Bitmap?,
    request: CoverImageRequest
): Bitmap? {
    val constrained = constrainDecodedCover(bitmap, request) ?: return null
    return if (request.blurred) CoverBlurRenderer.apply(context, constrained) else constrained
}

internal suspend fun decodeSampledCover(
    context: Context,
    request: CoverImageRequest
): Bitmap? {
    return try {
        currentCoroutineContext().ensureActive()
        val uri = android.net.Uri.parse(request.uri)
        if (uri.scheme == "http" || uri.scheme == "https") {
            return decodeNetworkCover(context, request)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (requiresContentResolverStream(uri.scheme)) {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        } else {
            BitmapFactory.decodeFile(uri.path ?: request.uri, bounds)
        }
        currentCoroutineContext().ensureActive()
        val sample = CoverDecodePolicy.sampleSize(bounds.outWidth, bounds.outHeight, request) ?: return null
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        val bitmap =
            if (requiresContentResolverStream(uri.scheme)) {
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            } else {
                BitmapFactory.decodeFile(uri.path ?: request.uri, options)
            }
        currentCoroutineContext().ensureActive()
        finishDecodedCover(context, bitmap, request)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

internal suspend fun decodeNetworkCover(
    context: Context,
    coverRequest: CoverImageRequest
): Bitmap? {
    val disk = if (coverRequest.sourceKey == "nextmoe") CloudCoverDiskCache(File(context.cacheDir, "cloud-covers")) else null
    val cached = disk?.find(coverRequest.sourceKey, coverRequest.uri)
    if (cached != null) {
        decodeNetworkCoverFile(context, cached, coverRequest)?.let { return it }
        cached.delete()
    }
    val temporary =
        downloadCoverPreview(
            client = CoverPreviewClient,
            url = coverRequest.uri,
            directory = File(context.cacheDir, "cover-previews"),
            maxBytes = CoverDecodePolicy.MAX_NETWORK_BYTES,
            sourceKey = coverRequest.sourceKey,
        ) ?: return null
    return try {
        decodeNetworkCoverFile(context, temporary, coverRequest)?.also {
            // Cache failures must not hide an otherwise valid image.
            runCatching { disk?.put(coverRequest.sourceKey, coverRequest.uri, temporary) }
        }
    } finally {
        temporary.delete()
    }
}

private suspend fun decodeNetworkCoverFile(
    context: Context,
    file: File,
    request: CoverImageRequest
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    currentCoroutineContext().ensureActive()
    val sample = CoverDecodePolicy.sampleSize(bounds.outWidth, bounds.outHeight, request) ?: return null
    val bitmap =
        BitmapFactory.decodeFile(
            file.path,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        )
    currentCoroutineContext().ensureActive()
    return finishDecodedCover(context, bitmap, request)
}

internal val LocalNsfwBlurEnabled = staticCompositionLocalOf { true }
