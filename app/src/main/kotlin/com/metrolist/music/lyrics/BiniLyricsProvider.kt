/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.lyricsmatch.SongMatch
import com.metrolist.music.betterlyrics.TTMLParser
import com.metrolist.music.constants.EnableBiniKey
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

/**
 * Apple Music TTML through the Bini catalogue (a second matcher over Apple's lyrics).
 * Note the LyricsPlus provider already falls back to the same catalogue internally;
 * this source exists so it can be ordered/toggled independently.
 */
object BiniLyricsProvider : LyricsProvider {
    override val name = "Bini"

    override fun isEnabled(context: Context): Boolean =
        context.dataStore[EnableBiniKey] ?: true

    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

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

    private fun JsonElement?.str(vararg keys: String): String? {
        val obj = this as? JsonObject ?: return null
        return keys.firstNotNullOfOrNull { k ->
            (obj[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        }
    }

    /** The Bini result that is the wanted song: word-timed first, then line, then closest length. */
    internal fun biniPick(results: JsonArray, title: String, artist: String, durationSec: Int): JsonElement? {
        fun timingRank(t: String?) = when (t) {
            "word" -> 0
            "line" -> 1
            else -> 2
        }
        return results.filter {
            SongMatch.fits(
                title, listOf(artist), durationSec.coerceAtLeast(0),
                it.str("track_name"), listOfNotNull(it.str("artist_name", "artist")),
                it.str("duration")?.toDoubleOrNull(),
            )
        }.sortedWith(
            compareBy<JsonElement>(
                { timingRank(it.str("timing_type")) },
                { if (durationSec > 0) abs((it.str("duration")?.toDoubleOrNull() ?: 0.0) - durationSec) else 0.0 },
            )
        ).firstOrNull()
            // Else a cover's untimed words under the song's own title.
            ?: results.firstOrNull {
                it.str("timing_type") == "none" &&
                    SongMatch.sameWordsUntimed(title, durationSec.coerceAtLeast(0), it.str("track_name"), it.str("duration")?.toDoubleOrNull())
            }
    }

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> = runCatching {
        fun query(withDuration: Boolean) = "https://lyrics-api.binimum.org/".let { base ->
            io.ktor.http.URLBuilder(base).apply {
                parameters.append("track", LyricsUtils.cleanTitleForSearch(title))
                parameters.append("artist", artist)
                // Its duration match is strict, and lengths often differ by a second or two.
                if (withDuration && duration > 0) parameters.append("duration", duration.toString())
            }.build()
        }

        suspend fun fetchResults(withDuration: Boolean): JsonArray? {
            val response = client.get(query(withDuration)) {
                header("User-Agent", BROWSER_UA)
            }.body<JsonElement>()
            return response.field("results") as? JsonArray
        }

        val results = fetchResults(true)?.takeIf { it.isNotEmpty() }
            ?: fetchResults(false)
            ?: throw IllegalStateException("No Bini results")
        val best = biniPick(results, title, artist, duration)
            ?: throw IllegalStateException("No Bini match")
        val docUrl = best.str("lyricsUrl")?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("No Bini lyrics URL")

        val ttml = client.get(docUrl) {
            header("User-Agent", BROWSER_UA)
        }.body<String>()
        if (!ttml.contains("<tt")) throw IllegalStateException("Bini document is not TTML")
        val parsed = TTMLParser.parseTTML(ttml)
        if (parsed.isEmpty()) throw IllegalStateException("Unparseable Bini TTML")
        TTMLParser.toLRC(parsed)
    }
}
