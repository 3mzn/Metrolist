/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.lyricsmatch.SongMatch
import com.metrolist.music.constants.EnableNetEaseKey
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs

/** NetEase Cloud Music word-timed (YRC) lyrics, line-timed LRC as fallback. */
object NetEaseLyricsProvider : LyricsProvider {
    override val name = "NetEase"

    override fun isEnabled(context: Context): Boolean =
        context.dataStore[EnableNetEaseKey] ?: true

    private val client by lazy {
        HttpClient(CIO) {
            install(ContentNegotiation) {
                json(
                    Json {
                        isLenient = true
                        ignoreUnknownKeys = true
                    }
                )
            }
            install(HttpTimeout) {
                requestTimeoutMillis = 15000
                connectTimeoutMillis = 10000
                socketTimeoutMillis = 15000
            }
            expectSuccess = false
        }
    }

    private fun JsonElement?.field(key: String): JsonElement? = (this as? JsonObject)?.get(key)

    private fun JsonElement?.str(key: String): String? =
        (this as? JsonObject)?.get(key)?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

    private val yrcLine = Regex("\\[\\d+,\\d+]\\(")
    private val lrcLine = Regex("\\[\\d{1,2}:\\d{2}")

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> = runCatching {
        val headers = mapOf("Referer" to "https://music.163.com/")
        val search = client.get("https://music.163.com/api/search/get") {
            headers.forEach { (k, v) -> header(k, v) }
            parameter("s", "${LyricsUtils.cleanTitleForSearch(title)} $artist")
            parameter("type", "1")
            parameter("limit", "10")
        }.body<JsonElement>()

        val songs = search.field("result").field("songs") as? JsonArray
            ?: throw IllegalStateException("No NetEase results")

        val wantedSec = duration.coerceAtLeast(0)
        val candidates = songs.filter { song ->
            val artists = (song.field("artists") as? JsonArray)
                ?.mapNotNull { it.str("name") }.orEmpty()
            val sec = song.str("duration")?.toDoubleOrNull()?.div(1000)
            val names = listOfNotNull(song.str("name")) +
                listOf("alias", "transNames").flatMap { k ->
                    (song.field(k) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
                }
            names.ifEmpty { listOf("") }.any { name ->
                SongMatch.fits(title, listOf(artist), wantedSec, name.ifBlank { null }, artists, sec)
            }
        }.sortedBy { song ->
            val sec = song.str("duration")?.toDoubleOrNull()?.div(1000) ?: 0.0
            if (wantedSec > 0) abs(sec - wantedSec) else 0.0
        }.take(4)

        // Several editions often match; not all of them carry lyrics.
        for (best in candidates) {
            val songId = best.str("id") ?: continue
            val lyricResponse = client.get("https://music.163.com/api/song/lyric") {
                headers.forEach { (k, v) -> header(k, v) }
                parameter("id", songId)
                parameter("lv", "1")
                parameter("kv", "1")
                parameter("yv", "1")
                parameter("tv", "-1")
            }.body<JsonElement>()

            // Word-by-word (YRC) when NetEase has it, else line-timed LRC.
            val yrc = lyricResponse.field("yrc").str("lyric")
            if (yrc != null && yrcLine.containsMatchIn(yrc)) {
                KaraokeConverters.yrcToRichSync(yrc)?.let { return@runCatching it }
            }
            val lrc = lyricResponse.field("lrc").str("lyric")
            if (lrc != null && lrcLine.containsMatchIn(lrc)) {
                return@runCatching lrc
            }
        }
        throw IllegalStateException("No NetEase lyrics")
    }
}
