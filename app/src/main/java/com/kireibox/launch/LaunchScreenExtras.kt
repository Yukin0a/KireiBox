package com.kireibox.launch

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.kireibox.data.Game
import com.kireibox.data.GameBinding
import com.kireibox.data.MetadataRepository
import com.kireibox.data.NextmoeWorkPlan
import com.yuki.yukihub.overlay.KireiOverlay
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/**
 * Hands the engine launch screen what it needs to look like the game: its title and a small
 * cover thumbnail. The engine runs in its own process, so the cover is written to a cache file
 * that process can read, instead of resolving content/file URIs over there.
 */
internal object LaunchScreenExtras {
    const val EXTRA_TITLE = "launchTitle"
    const val EXTRA_COVER = "launchCoverPath"
    private const val MAX_EDGE = 720
    private const val JPEG_QUALITY = 90

    fun attach(
        context: Context,
        intent: Intent,
        game: Game,
    ) {
        val title = game.title?.takeIf { it.isNotBlank() } ?: game.originalTitle
        if (!title.isNullOrBlank()) intent.putExtra(EXTRA_TITLE, title)
        attachGuide(intent, runCatching { MetadataRepository(context).sourceIds(game.id) }.getOrDefault(emptyMap()), game.id)
        // Covers the library blurs stay off the launch screen too.
        if (game.nsfw) return
        val path = runCatching { writeThumbnail(context, game.coverUri) }.getOrNull() ?: return
        intent.putExtra(EXTRA_COVER, path)
    }

    /**
     * Names the game for the menu's walkthrough sheet: the NextMoe work the library matched, or the
     * VNDB/Bangumi refs NextMoe can resolve. A wrong guess here only shows the wrong guide, so the
     * cached match is enough; the sheet shows which game it found.
     */
    internal fun attachGuide(
        intent: Intent,
        ids: Map<String, String>,
        gameId: Long,
    ) {
        val (nextmoe, refs) = guideIds(ids, gameId)
        nextmoe?.let { intent.putExtra(KireiOverlay.EXTRA_GUIDE_NEXTMOE, it) }
        refs?.let { intent.putExtra(KireiOverlay.EXTRA_GUIDE_REFS, it) }
    }

    /** (NextMoe work id, comma-joined refs); either may be null. */
    internal fun guideIds(
        ids: Map<String, String>,
        gameId: Long,
    ): Pair<String?, String?> {
        val binding =
            GameBinding(
                gameId = gameId,
                visibleSource = null,
                bindingMode = "",
                nextmoeId = ids["nextmoe"],
                vndbId = ids["vndb"],
                bangumiId = ids["bangumi"] ?: ids["bangumi_mirror"],
            )
        val nextmoe = binding.nextmoeId?.trim()?.takeIf { it.isNotEmpty() }
        val refs = NextmoeWorkPlan.refs(binding).joinToString(",").takeIf { it.isNotEmpty() }
        return nextmoe to refs
    }

    private fun writeThumbnail(
        context: Context,
        source: String?,
    ): String? {
        if (source.isNullOrBlank()) return null
        val uri = Uri.parse(source)
        if (uri.scheme == "http" || uri.scheme == "https") return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(context, uri, source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = open(context, uri, source)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val directory = File(context.cacheDir, "launch-screen").apply { mkdirs() }
        val target = File(directory, "cover.jpg")
        val temp = File(directory, "cover.jpg.part")
        try {
            temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        } finally {
            bitmap.recycle()
        }
        if (!temp.renameTo(target)) return null
        return target.absolutePath
    }

    private fun open(
        context: Context,
        uri: Uri,
        source: String,
    ): InputStream? =
        when (uri.scheme) {
            "content", "android.resource" -> context.contentResolver.openInputStream(uri)
            else -> FileInputStream(uri.path ?: source)
        }
}
