package com.metrolist.kugou

import com.metrolist.kugou.models.DownloadLyricsResponse
import com.metrolist.lyricsmatch.Editions
import com.metrolist.lyricsmatch.LyricsCredits
import com.metrolist.lyricsmatch.SongMatch
import com.metrolist.kugou.models.Keyword
import com.metrolist.kugou.models.SearchLyricsResponse
import com.metrolist.kugou.models.SearchSongResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.ContentType
import io.ktor.http.encodeURLParameter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import java.lang.Integer.min
import kotlin.math.abs

@OptIn(ExperimentalSerializationApi::class, ExperimentalEncodingApi::class)
private val client = HttpClient {
    expectSuccess = true

    install(ContentNegotiation) {
        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }
        json(json)
        json(json, ContentType.Text.Html)
        json(json, ContentType.Text.Plain)
    }

    install(ContentEncoding) {
        gzip()
        deflate()
    }
}

private const val PAGE_SIZE = 8
private const val HEAD_CUT_LIMIT = 30

/**
 * KuGou Lyrics Library
 * Modified from [ViMusic](https://github.com/vfsfitvnm/ViMusic)
 */
object KuGou {
    var useTraditionalChinese: Boolean = false

    suspend fun getLyrics(title: String, artist: String, duration: Int, album: String? = null): Result<String> =
        runCatching {
            for (candidate in lyricCandidates(title, artist, duration, album).take(4)) {
                downloadBest(candidate, title)?.let { return@runCatching it }
            }
            throw IllegalStateException("No lyrics candidate")
        }

    suspend fun getAllPossibleLyricsOptions(
        title: String, artist: String, duration: Int, album: String? = null, callback: (String) -> Unit
    ) {
        for (candidate in lyricCandidates(title, artist, duration, album).take(4)) {
            downloadBest(candidate, title)?.let(callback)
        }
    }

    suspend fun getLyricsCandidate(
        keyword: Keyword, duration: Int
    ): SearchLyricsResponse.Candidate? =
        lyricCandidates(keyword.title, keyword.artist, duration, null).firstOrNull()

    /**
     * Lyric candidates that are the wanted song ([SongMatch]: title, artist and length),
     * closest length first. The lyric search goes by the artist's exact case and matches
     * "Artist - Title" far more often than the reverse; when it finds nothing that fits,
     * the song search's file hashes are used instead (they don't depend on case).
     */
    private suspend fun lyricCandidates(
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): List<SearchLyricsResponse.Candidate> {
        val keyword = generateKeyword(title, artist, album)
        fun fitsCandidate(c: SearchLyricsResponse.Candidate) =
            SongMatch.fits(title, listOf(artist), duration, c.song, listOfNotNull(c.singer), c.duration / 1000.0)
        fun byDuration(cs: List<SearchLyricsResponse.Candidate>) =
            if (duration > 0) cs.sortedBy { abs(it.duration - duration * 1000L) } else cs

        val queries = listOf("${keyword.artist} - ${keyword.title}", "${keyword.title} - ${keyword.artist}")
        for (query in queries) {
            val found = searchLyricsByQuery(query, duration).candidates
            if (found.isNotEmpty()) return byDuration(found.filter(::fitsCandidate))
        }

        val hashes = searchSongs(keyword).data.info
            .filter {
                SongMatch.fits(
                    title, listOf(artist), duration,
                    it.songname, listOfNotNull(it.singername), it.duration.toDouble()
                )
            }
            .map { it.hash }
            .take(3)
        val out = mutableListOf<SearchLyricsResponse.Candidate>()
        for (hash in hashes) {
            out += searchLyricsByHash(hash).candidates.filter(::fitsCandidate)
        }
        return byDuration(out.distinctBy { it.id })
    }

    /** Word-by-word KRC first, line-timed LRC as fallback; another edition's lyrics are passed over. */
    private suspend fun downloadBest(candidate: SearchLyricsResponse.Candidate, wantedTitle: String): String? {
        val krc = downloadLyricsText(candidate.id, candidate.accesskey, "krc")
        if (krc != null && !Editions.otherEdition(Editions.metaTag(krc, "ti"), wantedTitle)) {
            convertKrcToRichSync(krc)?.let { return it }
        }
        val lrc = downloadLyricsText(candidate.id, candidate.accesskey, "lrc") ?: return null
        if (Editions.otherEdition(Editions.metaTag(lrc, "ti"), wantedTitle)) return null
        return lrc.normalize()
    }

    private suspend fun downloadLyricsText(id: Long, accessKey: String, fmt: String): String? = runCatching {
        val response = downloadLyrics(id, accessKey, fmt)
        when (fmt) {
            "krc" -> response.content?.let(::decodeKrc)
            else -> response.content?.let { Base64.Default.decode(it).decodeToString() }
        }
    }.getOrNull()

    /** KuGou's KRC files: "krc1", then XOR with a fixed key, then zlib. Ported from Prism (GPL-3.0). */
    private fun decodeKrc(base64: String): String? = runCatching {
        val bytes = java.util.Base64.getMimeDecoder().decode(base64)
        if (bytes.size < 5 || String(bytes, 0, 4, Charsets.US_ASCII) != "krc1") return null
        val key = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)
        val data = ByteArray(bytes.size - 4) { i -> (bytes[i + 4].toInt() xor key[i % 16]).toByte() }
        // KuGou's files can start with a byte-order mark, which then stuck to the first line's first word.
        java.util.zip.InflaterInputStream(data.inputStream()).bufferedReader(Charsets.UTF_8).readText().replace("\uFEFF", "")
    }.getOrNull()

    private val KRC_LINE_HEAD = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val KRC_TOKEN = Regex("<(\\d+),(\\d+),-?\\d+>")

    private fun formatLrcTime(ms: Long): String {
        val cs = ms / 10
        return "%02d:%02d.%02d".format(java.util.Locale.ROOT, cs / 6000, (cs / 100) % 60, cs % 100)
    }

    /**
     * KRC (`[lineStart,lineDur]<offset,dur,0>syllable…`, offsets from the line start) to
     * Metrolist's rich-sync enhanced LRC (`[mm:ss.cc]<mm:ss.cc>word …`), gluing syllables
     * back into words. Returns null when no timed line survives.
     */
    private fun convertKrcToRichSync(krc: String): String? {
        val out = StringBuilder()
        var any = false
        for (rawLine in krc.lines()) {
            val head = KRC_LINE_HEAD.find(rawLine.trim()) ?: continue
            val lineStart = head.groupValues[1].toLongOrNull() ?: continue
            val rest = head.groupValues[3]
            val matches = KRC_TOKEN.findAll(rest).toList()
            if (matches.isEmpty()) continue

            val words = mutableListOf<Pair<Long, String>>()
            val cur = StringBuilder()
            var wordStart = 0L
            matches.forEachIndexed { i, m ->
                val text = rest.substring(m.range.last + 1, matches.getOrNull(i + 1)?.range?.first ?: rest.length)
                if (text.isEmpty()) return@forEachIndexed
                val abs = lineStart + (m.groupValues[1].toLongOrNull() ?: 0L)
                if (text.first().isWhitespace() && cur.isNotEmpty()) {
                    words += wordStart to "$cur "
                    cur.setLength(0)
                }
                val trimmed = text.trim()
                if (trimmed.isNotEmpty()) {
                    if (cur.isEmpty()) wordStart = abs
                    cur.append(trimmed.replace("<", "").replace(">", ""))
                }
                if (text.last().isWhitespace() && cur.isNotEmpty()) {
                    words += wordStart to "$cur "
                    cur.setLength(0)
                }
            }
            if (cur.isNotEmpty()) words += wordStart to cur.toString()
            if (words.isEmpty()) continue

            val gluedText = words.joinToString("") { it.second }.trim()
            // KRC files carry credits ("Lyrics by: …", 作词：…) as timed lines, and
            // sometimes a "Title - Artist" card before the song starts: never sung.
            if (LyricsCredits.isCredit(gluedText)) continue
            if (!any && lineStart < 1000 && gluedText.contains(" - ")) continue

            out.append('[').append(formatLrcTime(lineStart)).append(']')
            words.forEach { (t, w) -> out.append('<').append(formatLrcTime(t)).append('>').append(w) }
            out.append('\n')
            any = true
        }
        return if (any) out.toString().trim() else null
    }

    suspend fun searchSongs(keyword: Keyword) =
        client.get("https://mobileservice.kugou.com/api/v3/search/song") {
            parameter("version", 9108)
            parameter("plat", 0)
            parameter("pagesize", PAGE_SIZE)
            parameter("showtype", 0)
            val searchQuery = buildString {
                append(keyword.title)
                append(" - ")
                append(keyword.artist)
                if (!keyword.album.isNullOrBlank()) {
                    append(" ")
                    append(keyword.album)
                }
            }
            url.encodedParameters.append(
                "keyword",
                searchQuery.encodeURLParameter(spaceToPlus = false)
            )
        }.body<SearchSongResponse>()

    private suspend fun searchLyricsByKeyword(keyword: Keyword, duration: Int): SearchLyricsResponse {
        val searchQuery = buildString {
            append(keyword.title)
            append(" - ")
            append(keyword.artist)
            if (!keyword.album.isNullOrBlank()) {
                append(" ")
                append(keyword.album)
            }
        }
        return searchLyricsByQuery(searchQuery, duration)
    }

    private suspend fun searchLyricsByQuery(query: String, duration: Int) =
        client.get("https://lyrics.kugou.com/search") {
            parameter("ver", 1)
            parameter("man", "yes")
            parameter("client", "pc")
            parameter(
                "duration", duration.takeIf { it != -1 }?.times(1000)
            ) // if duration == -1, we don't care duration
            url.encodedParameters.append(
                "keyword",
                query.encodeURLParameter(spaceToPlus = false)
            )
        }.body<SearchLyricsResponse>()

    private suspend fun searchLyricsByHash(hash: String) =
        client.get("https://lyrics.kugou.com/search") {
            parameter("ver", 1)
            parameter("man", "yes")
            parameter("client", "pc")
            parameter("hash", hash)
        }.body<SearchLyricsResponse>()

    private suspend fun downloadLyrics(id: Long, accessKey: String, fmt: String = "lrc") =
        client.get("https://lyrics.kugou.com/download") {
            parameter("fmt", fmt)
            parameter("charset", "utf8")
            parameter("client", "pc")
            parameter("ver", 1)
            parameter("id", id)
            parameter("accesskey", accessKey)
        }.body<DownloadLyricsResponse>()

    private fun normalizeTitle(title: String) =
        title.replace("\\(.*\\)".toRegex(), "").replace("（.*）".toRegex(), "")
            .replace("「.*」".toRegex(), "").replace("『.*』".toRegex(), "")
            .replace("<.*>".toRegex(), "").replace("《.*》".toRegex(), "")
            .replace("〈.*〉".toRegex(), "").replace("＜.*＞".toRegex(), "")

    private fun normalizeArtist(artist: String) =
        artist.replace(", ", "、").replace(" & ", "、").replace(".", "").replace("和", "、")
            .replace("\\(.*\\)".toRegex(), "").replace("（.*）".toRegex(), "")

    fun generateKeyword(title: String, artist: String, album: String? = null) =
        Keyword(normalizeTitle(title), normalizeArtist(artist), album)

    private fun String.normalize(): String =
        lines().filter { line -> line.matches(ACCEPTED_REGEX) }
            .let { lines ->
                // Remove useless information such as singer, writer, composer, guitar, etc.
                var headCutLine = 0
                for (i in min(HEAD_CUT_LIMIT, lines.lastIndex) downTo 0) {
                    if (lines[i].matches(BANNED_REGEX)) {
                        headCutLine = i + 1
                        break
                    }
                }
                val filteredLines = lines.drop(headCutLine)

                var tailCutLine = 0
                for (i in min(lines.size - HEAD_CUT_LIMIT, lines.lastIndex) downTo 0) {
                    if (lines[lines.lastIndex - i].matches(BANNED_REGEX)) {
                        tailCutLine = i + 1
                        break
                    }
                }
                val finalLines = filteredLines.dropLast(tailCutLine)

                return@let finalLines.joinToString("\n")
            }

    @Suppress("RegExpRedundantEscape")
    private val ACCEPTED_REGEX = "\\[(\\d\\d):(\\d\\d)\\.(\\d{2,3})\\].*".toRegex()
    private val BANNED_REGEX = ".+].+[:：].+".toRegex()

    private const val DURATION_TOLERANCE = 8
}
