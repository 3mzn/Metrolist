/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.music.constants.EnableEmbeddedLyricsKey
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Lyrics embedded in the audio file's own tags (ID3v2 `USLT`, FLAC/Vorbis `LYRICS`).
 *
 * Metrolist has no MediaStore library scan, so this only resolves when the song id
 * itself is a file path (`/…` or `file://…`, as locally imported files may carry);
 * anything else fails cleanly and the next source is tried. Off until asked for.
 */
object EmbeddedLyricsProvider : LyricsProvider {
    override val name = "Embedded"

    override fun isEnabled(context: Context): Boolean =
        context.dataStore[EnableEmbeddedLyricsKey] ?: false

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val path = id.removePrefix("file://")
            require(path.startsWith("/")) { "Not a file path id" }
            val file = File(path)
            require(file.isFile) { "No such file" }
            EmbeddedTags.readLyrics(file)
                ?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("No embedded lyrics")
        }
    }
}

/** Minimal ID3v2 `USLT` and FLAC Vorbis-comment `LYRICS` reader. */
internal object EmbeddedTags {

    fun readLyrics(file: File): String? = runCatching {
        readId3Lyrics(file) ?: readFlacLyrics(file)
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun readId3Lyrics(file: File): String? {
        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(10)
            if (raf.read(header) < 10) return null
            if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) return null
            val versionMajor = header[3].toInt() and 0xFF
            val tagSize = synchsafe(header, 6)
            val framesEnd = 10L + tagSize
            var pos = 10L
            while (pos + 10 <= framesEnd && pos + 10 <= raf.length()) {
                raf.seek(pos)
                val frameHeader = ByteArray(10)
                if (raf.read(frameHeader) < 10) break
                val frameId = String(frameHeader, 0, 4, Charsets.US_ASCII)
                if (frameId.isBlank() || frameId[0] == '\u0000') break
                val frameSize = if (versionMajor >= 4) synchsafe(frameHeader, 4) else bigEndian(frameHeader, 4)
                if (frameSize < 0 || pos + 10 + frameSize > raf.length()) break
                if (frameId == "USLT") {
                    val payload = ByteArray(frameSize.toInt())
                    raf.readFully(payload)
                    return decodeUslt(payload)
                }
                pos += 10 + frameSize
            }
            return null
        }
    }

    private fun synchsafe(b: ByteArray, offset: Int): Long =
        ((b[offset].toLong() and 0x7F) shl 21) or
            ((b[offset + 1].toLong() and 0x7F) shl 14) or
            ((b[offset + 2].toLong() and 0x7F) shl 7) or
            (b[offset + 3].toLong() and 0x7F)

    private fun bigEndian(b: ByteArray, offset: Int): Long =
        ((b[offset].toLong() and 0xFF) shl 24) or
            ((b[offset + 1].toLong() and 0xFF) shl 16) or
            ((b[offset + 2].toLong() and 0xFF) shl 8) or
            (b[offset + 3].toLong() and 0xFF)

    private fun decodeUslt(payload: ByteArray): String? {
        if (payload.size < 5) return null
        val encoding = payload[0].toInt() and 0xFF
        // 3 bytes language, then a terminated descriptor, then the lyrics text.
        val charset: Charset = when (encoding) {
            1 -> StandardCharsets.UTF_16
            2 -> StandardCharsets.UTF_16BE
            3 -> StandardCharsets.UTF_8
            else -> StandardCharsets.ISO_8859_1
        }
        val wide = encoding == 1 || encoding == 2
        var i = 4
        if (wide) {
            while (i + 1 < payload.size && !(payload[i] == 0.toByte() && payload[i + 1] == 0.toByte())) i += 2
            i += 2
        } else {
            while (i < payload.size && payload[i] != 0.toByte()) i++
            i += 1
        }
        if (i >= payload.size) return null
        return String(payload, i, payload.size - i, charset).trim('\u0000', ' ').takeIf { it.isNotBlank() }
    }

    private fun readFlacLyrics(file: File): String? {
        RandomAccessFile(file, "r").use { raf ->
            val magic = ByteArray(4)
            if (raf.read(magic) < 4 || String(magic, Charsets.US_ASCII) != "fLaC") return null
            while (true) {
                val blockHeader = ByteArray(4)
                if (raf.read(blockHeader) < 4) return null
                val last = blockHeader[0].toInt() and 0x80 != 0
                val type = blockHeader[0].toInt() and 0x7F
                val length = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                    ((blockHeader[2].toInt() and 0xFF) shl 8) or
                    (blockHeader[3].toInt() and 0xFF)
                if (type == 4) {
                    val data = ByteArray(length)
                    raf.readFully(data)
                    return parseVorbisLyrics(data)
                }
                raf.seek(raf.filePointer + length)
                if (last) return null
            }
        }
    }

    private fun parseVorbisLyrics(data: ByteArray): String? {
        fun le32(offset: Int): Int =
            (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8) or
                ((data[offset + 2].toInt() and 0xFF) shl 16) or ((data[offset + 3].toInt() and 0xFF) shl 24)
        if (data.size < 8) return null
        var pos = le32(0)
        pos += 4 // vendor length + vendor string
        if (pos + 4 > data.size) return null
        val count = le32(pos)
        pos += 4
        repeat(count) {
            if (pos + 4 > data.size) return null
            val len = le32(pos)
            pos += 4
            if (pos + len > data.size) return null
            val entry = String(data, pos, len, StandardCharsets.UTF_8)
            pos += len
            val eq = entry.indexOf('=')
            if (eq > 0) {
                val key = entry.substring(0, eq).uppercase()
                if (key == "LYRICS" || key == "UNSYNCEDLYRICS") {
                    val value = entry.substring(eq + 1).trim('\u0000', ' ')
                    if (value.isNotBlank()) return value
                }
            }
        }
        return null
    }
}
