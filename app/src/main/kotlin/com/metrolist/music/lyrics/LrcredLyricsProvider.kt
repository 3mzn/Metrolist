/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * ---------------------------------------------------------------------------
 * Adapted from upstream Metrolist's `LrcredLyricsProvider`: search,
 * scoring/matching and fetch flow ported; the TTML -> MLX conversion uses
 * this app's TTMLParser (upstream walks TTML itself in parseTtmlToMlx -
 * the result here keeps lines, word timings, agents and background vocals,
 * but not TTML translations/songwriters, which our parser does not expose).
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.music.betterlyrics.TTMLParser
import com.metrolist.music.constants.EnableLrcRedKey
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

@Serializable
data class LrcredSearchResponse(
    val results: List<LrcredResult> = emptyList(),
    val source: String? = null,
    val total: Int? = null,
)

@Serializable
data class LrcredResult(
    val id: String? = null,
    val isrc: String? = null,
    @SerialName("track_name")
    val trackName: String? = null,
    @SerialName("artist_name")
    val artistName: String? = null,
    @SerialName("album_name")
    val albumName: String? = null,
    val duration: Double? = null,
    val lyricsUrl: String? = null,
    @SerialName("timing_type")
    val timingType: String? = null,
)

private const val LRCRED_BASE_URL = "https://lrc.red/api/v1"
private const val MAX_LYRICS_RESPONSE_BYTES = 1024 * 1024

private val NON_ALPHANUMERIC_OR_SPACE = Regex("""[^\p{L}\p{N}\s]""")
private val WHITESPACE_REGEX = Regex("""\s+""")
private val BRACKETED_FEAT =
    Regex("""[\(\[](?:feat\.?|ft\.?|with|prod\.?|bonus track|remaster(?:ed)?)[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE)
private val TRAILING_FEAT =
    Regex("""\b(?:feat\.?|ft\.?|with)\s+.*$""", RegexOption.IGNORE_CASE)
private val BRACKETED_MEDIA_TAGS =
    Regex(
        """[\(\[](?:official|music video|video|audio|lyrics?|visualizer|album version|explicit)[^\)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
private val ARTIST_DELIMITER =
    Regex("""[,&/]|(?:\b(?:feat\.?|ft\.?|with|x)\b)""", RegexOption.IGNORE_CASE)
private val VIDEO_TAG_REMOVAL =
    Regex(
        """\s*[\(\[](?:Official\s*(?:Music\s*)?Video|Music\s*Video|Official\s*Audio|Audio|Lyric\s*Video|Official\s*Lyric\s*Video)[\)\]]""",
        RegexOption.IGNORE_CASE,
    )

private val MODIFIER_KEYWORDS =
    listOf(
        "slowed",
        "reverb",
        "remix",
        "mixed",
        "dj mix",
        "mashup",
        "cover",
        "tribute",
        "karaoke",
        "instrumental",
        "acoustic",
        "sped up",
        "speed up",
        "live",
        "edit",
        "versión",
        "version",
        "bpm",
        "guitar",
        "piano",
        "lofi",
        "lo-fi",
        "nightcore",
        "club mix",
        "extended mix",
        "radio edit",
    )

object LrcredLyricsProvider : LyricsProvider {
    override val name = "lrc.red"

    override fun isEnabled(context: Context): Boolean =
        context.dataStore[EnableLrcRedKey] ?: true

    private val client by lazy {
        HttpClient(CIO) {
            install(ContentNegotiation) {
                json(
                    Json {
                        isLenient = true
                        ignoreUnknownKeys = true
                    },
                )
            }
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
            }
            expectSuccess = false
        }
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> =
        runCatching {
            fetchFromApi(title, artist, duration.toLong(), album)
                ?: fetchCleanFallback(title, artist, album)
                ?: throw IllegalStateException("Lyrics unavailable")
        }

    private suspend fun fetchCleanFallback(
        title: String,
        artist: String,
        album: String?,
    ): String? {
        val cleanTitle = cleanVideoTitle(title)
        if (cleanTitle == title) return null
        return fetchFromApi(cleanTitle, artist, durationSec = 0L, album = album)
    }

    private suspend fun fetchFromApi(
        title: String,
        artist: String,
        durationSec: Long,
        album: String?,
    ): String? {
        val query = "$title $artist".trim()
        if (query.isEmpty()) return null

        val response: HttpResponse =
            client.get(LRCRED_BASE_URL) {
                parameter("q", query)
            }
        val body = readLyricsText(response) ?: return null
        val data = json.decodeFromString<LrcredSearchResponse>(body)
        if (data.results.isEmpty()) return null

        val match =
            findBestMatch(
                results = data.results,
                title = title,
                artist = artist,
                durationSec = durationSec,
                album = album,
                isrc = null,
            ) ?: return null

        val lyricsUrl = match.lyricsUrl?.takeIf { it.isNotBlank() } ?: return null
        val fullLyricsUrl = if (lyricsUrl.startsWith("/")) "https://lrc.red$lyricsUrl" else lyricsUrl

        val lyricsResponse: HttpResponse = client.get(fullLyricsUrl)
        val ttmlText = readLyricsText(lyricsResponse)?.takeIf { it.isNotBlank() } ?: return null

        return ttmlToMlx(
            ttml = ttmlText,
            title = match.trackName?.takeIf { it.isNotBlank() } ?: title,
            artist = match.artistName?.takeIf { it.isNotBlank() } ?: artist,
            sourceId = match.isrc?.takeIf { it.isNotBlank() },
        ).takeIf { it.isNotBlank() }
    }

    private suspend fun readLyricsText(response: HttpResponse): String? {
        if (!response.status.isSuccess()) return null
        val text = response.bodyAsText()
        return text.takeIf { it.length <= MAX_LYRICS_RESPONSE_BYTES }
    }

    private fun cleanVideoTitle(title: String): String = title.replace(VIDEO_TAG_REMOVAL, "").trim()

    /** TTML -> MLX through this app's TTMLParser (lines, word timings, agents, background vocals). */
    private fun ttmlToMlx(
        ttml: String,
        title: String,
        artist: String,
        sourceId: String?,
    ): String {
        val parsed = runCatching { TTMLParser.parseTTML(ttml) }.getOrDefault(emptyList())
        if (parsed.isEmpty()) return ""
        val builder =
            MlxBuilder()
                .meta("lrc.red", sourceId = sourceId)
                .song(title = title, artist = artist)
        val agentIds = linkedSetOf<String>()
        parsed.forEach { line ->
            line.agent?.let(agentIds::add)
            line.backgroundLines.forEach { it.agent?.let(agentIds::add) }
        }
        agentIds.forEach { builder.agent(it, AgentType.PERSON) }

        parsed.forEachIndexed { index, line ->
            val startMs = (line.startTime * 1000).toLong()
            val words =
                line.words.map { word ->
                    MlxWord(
                        text = word.text,
                        startMs = (word.startTime * 1000).toLong(),
                        endMs = (word.endTime * 1000).toLong(),
                        hasTrailingSpace = word.hasTrailingSpace,
                    )
                }
            val backgroundWords =
                line.backgroundLines.flatMap { bg ->
                    bg.words.map { word ->
                        MlxWord(
                            text = word.text,
                            startMs = (word.startTime * 1000).toLong(),
                            endMs = (word.endTime * 1000).toLong(),
                            hasTrailingSpace = word.hasTrailingSpace,
                        )
                    }
                }
            val nextStartMs = parsed.getOrNull(index + 1)?.let { (it.startTime * 1000).toLong() }
            val endMs =
                words.maxOfOrNull { it.endMs }
                    ?: nextStartMs
                    ?: (startMs + 4_000L)
            when {
                line.isBackground && words.isNotEmpty() -> {
                    builder.line(startMs, maxOf(endMs, startMs), agentId = line.agent, words = words, isBackground = true)
                }

                words.isNotEmpty() -> {
                    builder.line(
                        startMs,
                        maxOf(endMs, startMs),
                        agentId = line.agent,
                        words = words,
                        backgroundWords = backgroundWords.takeIf { it.isNotEmpty() },
                    )
                }

                line.text.isNotBlank() -> {
                    builder.line(startMs, maxOf(endMs, startMs), line.text, line.agent)
                }
            }
        }
        return builder.build()
    }

    internal fun normalize(str: String?): String {
        if (str.isNullOrBlank()) return ""
        return str
            .lowercase()
            .replace(NON_ALPHANUMERIC_OR_SPACE, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    internal fun cleanBaseTitle(str: String?): String {
        if (str.isNullOrBlank()) return ""
        var s = str.lowercase()
        s = s.replace(BRACKETED_FEAT, "")
        s = s.replace(TRAILING_FEAT, "")
        s = s.replace(BRACKETED_MEDIA_TAGS, "")
        return normalize(s)
    }

    internal fun extractArtists(str: String?): List<String> {
        if (str.isNullOrBlank()) return emptyList()
        return str
            .split(ARTIST_DELIMITER)
            .map { normalize(it) }
            .filter { it.isNotEmpty() }
    }

    internal fun findBestMatch(
        results: List<LrcredResult>,
        title: String,
        artist: String,
        durationSec: Long,
        album: String?,
        isrc: String?,
    ): LrcredResult? {
        if (results.isEmpty()) return null

        val targetDuration = durationSec.toDouble()

        if (!isrc.isNullOrBlank()) {
            val targetIsrc = isrc.trim().uppercase()
            val isrcMatch = results.firstOrNull { it.isrc?.trim()?.uppercase() == targetIsrc }
            if (isrcMatch != null) return isrcMatch
        }

        val targetFullTitle = normalize(title)
        val targetBaseTitle = cleanBaseTitle(title)
        val targetArtist = normalize(artist)
        val targetAlbum = normalize(album)

        val targetTitleLower = title.lowercase()
        val targetAlbumLower = album?.lowercase().orEmpty()
        val targetModifiers =
            MODIFIER_KEYWORDS.filter { kw ->
                targetTitleLower.contains(kw) || targetAlbumLower.contains(kw)
            }

        var bestItem: LrcredResult? = null
        var maxScore = Double.NEGATIVE_INFINITY

        for (item in results) {
            val itemDuration = item.duration ?: 0.0
            if (targetDuration > 0 && itemDuration > 0) {
                if (abs(itemDuration - targetDuration) > 2.0) {
                    continue
                }
            }

            val itemFullTitle = normalize(item.trackName)
            val itemBaseTitle = cleanBaseTitle(item.trackName)
            val itemArtist = normalize(item.artistName)
            val itemAlbum = normalize(item.albumName)

            var score = 0.0

            if (targetFullTitle.isNotEmpty() && itemFullTitle.isNotEmpty() && targetFullTitle == itemFullTitle) {
                score += 50.0
            } else if (targetBaseTitle.isNotEmpty() && itemBaseTitle.isNotEmpty()) {
                if (targetBaseTitle == itemBaseTitle) {
                    score += 35.0
                } else if (itemBaseTitle.contains(targetBaseTitle) || targetBaseTitle.contains(itemBaseTitle)) {
                    score += 15.0
                } else {
                    score -= 40.0
                }
            }

            if (targetArtist.isNotEmpty() && itemArtist.isNotEmpty()) {
                if (targetArtist == itemArtist) {
                    score += 30.0
                } else if (itemArtist.contains(targetArtist) || targetArtist.contains(itemArtist)) {
                    score += 15.0
                } else {
                    val targetArtists = extractArtists(artist)
                    val itemArtists = extractArtists(item.artistName)
                    val hasOverlap =
                        targetArtists.any { ta ->
                            itemArtists.any { ia -> ia == ta || ia.contains(ta) || ta.contains(ia) }
                        }
                    if (hasOverlap) {
                        score += 10.0
                    } else {
                        continue
                    }
                }
            }

            if (targetAlbum.isNotEmpty() && itemAlbum.isNotEmpty()) {
                if (targetAlbum == itemAlbum) {
                    score += 35.0
                } else if (itemAlbum.contains(targetAlbum) || targetAlbum.contains(itemAlbum)) {
                    score += 20.0
                }

                val targetIsSingle = targetAlbum.contains("single")
                val itemIsSingle = itemAlbum.contains("single")
                if (!targetIsSingle && itemIsSingle) {
                    score -= 15.0
                } else if (targetIsSingle && itemIsSingle) {
                    score += 10.0
                }
            }

            if (targetDuration > 0 && itemDuration > 0) {
                val diff = abs(itemDuration - targetDuration)
                if (diff == 0.0) {
                    score += 25.0
                } else if (diff <= 1.0) {
                    score += 20.0
                } else if (diff <= 2.0) {
                    score += 15.0
                }
            }

            when (item.timingType?.lowercase()) {
                "word" -> score += 15.0
                "line" -> score += 8.0
                else -> score -= 10.0
            }

            val itemTrackLower = item.trackName?.lowercase().orEmpty()
            val itemAlbumLower = item.albumName?.lowercase().orEmpty()
            val itemModifiers =
                MODIFIER_KEYWORDS.filter { kw ->
                    itemTrackLower.contains(kw) || itemAlbumLower.contains(kw)
                }
            for (kw in itemModifiers) {
                if (kw !in targetModifiers) {
                    score -= 30.0
                }
            }

            if (score > maxScore) {
                maxScore = score
                bestItem = item
            }
        }

        if (bestItem != null && maxScore > 0.0) {
            return bestItem
        }
        return null
    }
}
