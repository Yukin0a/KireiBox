package com.kireibox.data

import android.content.Context
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Finds KRKR executables that carry their own XP3 archive, the usual shape of a 汉化 exe
 * (`game_chs.exe` beside the original data.xp3) and of single-exe releases.
 *
 * Mirrors krkr's TVPGetXP3ArchiveOffset: an "MZ" file whose XP3 mark sits on a 16-byte
 * boundary. Only the PE headers and the start of the data appended after the last section are
 * read, so plain Windows programs (no appended data) are rejected after the first block.
 */
object KrkrBoundExe {
    private val XP3_MARK =
        byteArrayOf(0x58, 0x50, 0x33, 0x0d, 0x0a, 0x20, 0x0a, 0x1a, 0x8b.toByte(), 0x67, 0x01)
    private const val HEADER_BYTES = 64 * 1024
    private const val PARAGRAPH = 16
    private const val PE_SIGNATURE = 0x00004550

    /** Appended data before the archive (signatures, installer stubs) that is still searched. */
    private const val OVERLAY_WINDOW = 4L * 1024 * 1024

    /** How far a file whose PE headers cannot be read is searched, like krkr's linear scan. */
    private const val FALLBACK_WINDOW = 32L * 1024 * 1024

    /** Exes worth opening: no uninstallers or redistributables. */
    fun isCandidateName(name: String): Boolean = name.lowercase(Locale.ROOT).endsWith(".exe") && !ExeEntrySelector.isAuxiliary(name)

    fun isBound(
        context: Context?,
        node: StorageNode,
    ): Boolean =
        context != null && node.isFile && isCandidateName(node.name) &&
            runCatching { node.openInputStream(context)?.use(::isBound) ?: false }.getOrDefault(false)

    fun isBound(input: InputStream): Boolean = archiveOffset(input) != null

    /** Where the bound XP3 archive starts in the exe read from [input], or null when it has none. */
    fun archiveOffset(input: InputStream): Long? {
        val buffer = ByteArray(HEADER_BYTES)
        var length = readBlock(input, buffer)
        if (length < 2 || buffer[0] != 'M'.code.toByte() || buffer[1] != 'Z'.code.toByte()) return null
        val overlay = overlayStart(buffer, length)
        val start = if (overlay == null) PARAGRAPH.toLong() else maxOf(PARAGRAPH.toLong(), overlay - overlay % PARAGRAPH)
        val end = start + if (overlay == null) FALLBACK_WINDOW else OVERLAY_WINDOW

        var blockStart = 0L
        if (start >= length) {
            if (length < buffer.size || !skipFully(input, start - length)) return null
            blockStart = start
            length = readBlock(input, buffer)
        }
        // A full block and its start are both paragraph-aligned, and the mark fits in one paragraph.
        // A short block is EOF, so no aligned mark can straddle two blocks.
        var offset = (start - blockStart).toInt()
        while (length > 0) {
            while (offset + XP3_MARK.size <= length && blockStart + offset < end) {
                if (matchesMark(buffer, offset)) return blockStart + offset
                offset += PARAGRAPH
            }
            blockStart += length
            if (length < buffer.size || blockStart >= end) break
            length = readBlock(input, buffer)
            offset = 0
        }
        return null
    }

    /** End of the last section's raw data, where appended data begins; null when the PE headers are unreadable. */
    fun overlayStart(header: ByteArray): Long? = overlayStart(header, header.size)

    private fun overlayStart(header: ByteArray, length: Int): Long? =
        runCatching {
            val bytes = ByteBuffer.wrap(header, 0, length).order(ByteOrder.LITTLE_ENDIAN)
            val pe = bytes.getInt(0x3c)
            require(pe >= 0x40 && bytes.getInt(pe) == PE_SIGNATURE)
            val sections = bytes.getShort(pe + 6).toInt() and 0xffff
            val table = pe + 24 + (bytes.getShort(pe + 20).toInt() and 0xffff)
            (0 until sections).maxOfOrNull { index ->
                val entry = table + index * 40
                val rawSize = bytes.getInt(entry + 16).toLong() and 0xffffffffL
                if (rawSize == 0L) 0L else (bytes.getInt(entry + 20).toLong() and 0xffffffffL) + rawSize
            }
        }.getOrNull()?.takeIf { it > 0 }

    private fun matchesMark(
        buffer: ByteArray,
        offset: Int,
    ): Boolean = XP3_MARK.indices.all { buffer[offset + it] == XP3_MARK[it] }

    private fun readBlock(
        input: InputStream,
        buffer: ByteArray,
    ): Int {
        var filled = 0
        while (filled < buffer.size) {
            val read = input.read(buffer, filled, buffer.size - filled)
            if (read < 0) break
            filled += read
        }
        return filled
    }

    private fun skipFully(
        input: InputStream,
        count: Long,
    ): Boolean {
        var remaining = count
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else if (input.read() < 0) {
                return false
            } else {
                remaining--
            }
        }
        return true
    }
}
