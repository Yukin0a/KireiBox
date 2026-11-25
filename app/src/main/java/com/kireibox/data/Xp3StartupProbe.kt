package com.kireibox.data

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.zip.Inflater

/**
 * Reads the file index of an XP3 archive (a plain .xp3 or one bound into an exe) and tells whether
 * the archive holds the KRKR startup script.
 *
 * KRKR runs `startup.tjs` from the project archive and nothing else, so an archive without it can
 * never be the launch file however it is named. The index layout follows krkr2's
 * tTVPXP3Archive: an 11-byte mark, the offset of the first index, then a chain of indexes (zlib or
 * raw) whose flag bit 0x80 says another follows; the "cushion" of newer archives is such an empty
 * link. File names sit in each `File` chunk's `info` sub-chunk as UTF-16LE.
 */
object Xp3StartupProbe {
    enum class Status {
        /** The index lists a root-level startup.tjs. */
        STARTUP,

        /** The index was read and lists plain file names, none of them startup.tjs. */
        NO_STARTUP,

        /** Not an XP3, not readable, or the names are hashed/encrypted: nothing can be said. */
        UNKNOWN,
    }

    const val STARTUP_SCRIPT = "startup.tjs"

    private val XP3_MARK =
        byteArrayOf(0x58, 0x50, 0x33, 0x0d, 0x0a, 0x20, 0x0a, 0x1a, 0x8b.toByte(), 0x67, 0x01)
    private const val INDEX_CONTINUE = 0x80
    private const val INDEX_METHOD_MASK = 0x07
    private const val INDEX_RAW = 0
    private const val INDEX_ZLIB = 1
    private const val MAX_INDEX_BYTES = 48L * 1024 * 1024
    private const val MAX_INDEX_LINKS = 16

    /** Launch resolution asks about the same archives several times; indexes can be megabytes. */
    private val fileCache =
        object : LinkedHashMap<String, Status>(16, .75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Status>?): Boolean = size > 64
        }

    @JvmStatic
    fun probe(file: File?): Status {
        if (file == null || !file.isFile) return Status.UNKNOWN
        val key = "${file.absolutePath}|${file.length()}|${file.lastModified()}"
        synchronized(fileCache) { fileCache[key] }?.let { return it }
        val status =
            runCatching {
                RandomAccessFile(file, "r").use { raf -> probe(raf.channel) { FileInputStream(file) } }
            }.getOrDefault(Status.UNKNOWN)
        synchronized(fileCache) { fileCache[key] = status }
        return status
    }

    /** Probes a library entry (SAF or physical); streams that cannot seek give [Status.UNKNOWN]. */
    @JvmStatic
    fun probe(
        context: Context,
        node: StorageNode,
    ): Status {
        if (!node.isFile) return Status.UNKNOWN
        return runCatching {
            val input = node.openInputStream(context) ?: return Status.UNKNOWN
            input.use { stream ->
                val channel = (stream as? FileInputStream)?.channel ?: return Status.UNKNOWN
                probe(channel) { node.openInputStream(context) }
            }
        }.getOrDefault(Status.UNKNOWN)
    }

    /** [reopen] gives a fresh stream from the start, used to find the archive inside an exe. */
    internal fun probe(
        channel: FileChannel,
        reopen: () -> InputStream?,
    ): Status {
        val head = read(channel, 0, 2) ?: return Status.UNKNOWN
        val base =
            when {
                head.contentEquals(byteArrayOf(0x58, 0x50)) -> 0L
                head.contentEquals(byteArrayOf(0x4d, 0x5a)) ->
                    reopen()?.use(KrkrBoundExe::archiveOffset) ?: return Status.UNKNOWN
                else -> return Status.UNKNOWN
            }
        return names(channel, base)?.let(::classify) ?: Status.UNKNOWN
    }

    /**
     * Pure classification of an archive's names. Hashed-name archives (a hash chunk, or names that
     * mostly carry no extension) can hide startup.tjs, so they stay unknown instead of "missing".
     */
    internal fun classify(index: IndexNames): Status {
        if (index.names.any(::isRootStartup)) return Status.STARTUP
        if (index.names.isEmpty() || index.hashedNames) return Status.UNKNOWN
        val plain = index.names.count { it.substringAfterLast('/').substringAfterLast('\\').contains('.') }
        return if (plain * 2 < index.names.size) Status.UNKNOWN else Status.NO_STARTUP
    }

    internal fun isRootStartup(name: String): Boolean = name.replace('\\', '/').trimStart('/').lowercase(Locale.ROOT) == STARTUP_SCRIPT

    internal class IndexNames(
        val names: List<String>,
        val hashedNames: Boolean,
    )

    /** All names of the archive at [base], or null when it is no readable XP3. */
    internal fun names(
        channel: FileChannel,
        base: Long,
    ): IndexNames? {
        val header = read(channel, base, XP3_MARK.size + 8) ?: return null
        if (!header.copyOfRange(0, XP3_MARK.size).contentEquals(XP3_MARK)) return null
        val names = ArrayList<String>()
        var hashed = false
        var position = base + XP3_MARK.size
        repeat(MAX_INDEX_LINKS) {
            val indexOffset = u64(read(channel, position, 8) ?: return null, 0)
            if (indexOffset <= 0 || base + indexOffset >= channel.size()) return null
            var cursor = base + indexOffset
            val flag = (read(channel, cursor, 1) ?: return null)[0].toInt() and 0xff
            cursor += 1
            val data =
                when (flag and INDEX_METHOD_MASK) {
                    INDEX_ZLIB -> {
                        val sizes = read(channel, cursor, 16) ?: return null
                        val packed = u64(sizes, 0)
                        val size = u64(sizes, 8)
                        if (packed !in 0..MAX_INDEX_BYTES || size !in 0..MAX_INDEX_BYTES) return null
                        cursor += 16
                        val compressed = read(channel, cursor, packed.toInt()) ?: return null
                        cursor += packed
                        inflate(compressed, size.toInt()) ?: return null
                    }
                    INDEX_RAW -> {
                        val size = u64(read(channel, cursor, 8) ?: return null, 0)
                        if (size !in 0..MAX_INDEX_BYTES) return null
                        cursor += 8
                        val raw = read(channel, cursor, size.toInt()) ?: return null
                        cursor += size
                        raw
                    }
                    else -> return null
                }
            hashed = parseIndex(data, names) || hashed
            if (flag and INDEX_CONTINUE == 0) return IndexNames(names, hashed)
            position = cursor
        }
        return null
    }

    /** Adds every `File/info` name of [data] to [out]; true when the index carries hashed-name chunks. */
    internal fun parseIndex(
        data: ByteArray,
        out: MutableList<String>,
    ): Boolean {
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var hashed = false
        var offset = 0
        while (offset + 12 <= data.size) {
            val tag = String(data, offset, 4, Charsets.ISO_8859_1)
            val size = buffer.getLong(offset + 4)
            val body = offset + 12
            if (size < 0 || body + size > data.size) break
            val end = body + size.toInt()
            when (tag) {
                "File" -> readInfoName(data, buffer, body, end)?.let(out::add)
                // krkrz/Kirikiroid-era archives that store only hashes of their names.
                "hnfn", "Hxv4", "eliF", "neki" -> hashed = true
            }
            offset = end
        }
        return hashed
    }

    private fun readInfoName(
        data: ByteArray,
        buffer: ByteBuffer,
        start: Int,
        end: Int,
    ): String? {
        var offset = start
        while (offset + 12 <= end) {
            val tag = String(data, offset, 4, Charsets.ISO_8859_1)
            val size = buffer.getLong(offset + 4)
            val body = offset + 12
            if (size < 0 || body + size > end) return null
            if (tag == "info" && size >= 22) {
                val length = buffer.getShort(body + 20).toInt() and 0xffff
                val nameStart = body + 22
                if (nameStart + length * 2 > body + size) return null
                return String(data, nameStart, length * 2, Charsets.UTF_16LE)
            }
            offset = body + size.toInt()
        }
        return null
    }

    private fun inflate(
        compressed: ByteArray,
        size: Int,
    ): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(compressed)
            val out = ByteArray(size)
            var filled = 0
            while (filled < size && !inflater.finished()) {
                val count = inflater.inflate(out, filled, size - filled)
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                filled += count
            }
            if (filled == size) out else null
        } catch (_: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun read(
        channel: FileChannel,
        position: Long,
        length: Int,
    ): ByteArray? {
        if (position < 0 || length < 0 || position + length > channel.size()) return null
        val buffer = ByteBuffer.allocate(length)
        var at = position
        while (buffer.hasRemaining()) {
            val count = channel.read(buffer, at)
            if (count <= 0) return null
            at += count
        }
        return buffer.array()
    }

    private fun u64(
        bytes: ByteArray,
        offset: Int,
    ): Long = ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN).long
}
