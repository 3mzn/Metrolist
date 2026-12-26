/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.lyricsmatch.SongMatch
import com.metrolist.music.betterlyrics.TTMLParser
import com.metrolist.music.constants.EnableUnisonKey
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Community-submitted lyrics (TTML, LRC or plain) from Unison. */
object UnisonLyricsProvider : LyricsProvider {
    override val name = "Unison"

    override fun isEnabled(context: Context): Boolean =
        context.dataStore[EnableUnisonKey] ?: true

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

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> = runCatching {
        val response = client.get("https://unison.boidu.dev/lyrics") {
            header("User-Agent", BROWSER_UA)
            parameter("song", LyricsUtils.cleanTitleForSearch(title))
            parameter("artist", artist)
            if (!album.isNullOrBlank()) parameter("album", album)
            if (duration > 0) parameter("duration", duration)
        }.body<JsonElement>()

        if (response.str("success") != "true") throw IllegalStateException("Unison miss")
        val data = response.field("data")

        // Its own title and artist, where it says them, have to be the song's (length
        // is not checked: Unison's reported durations are unreliable).
        val foundTitle = data.str("title", "trackName", "track_name", "song", "songName")
        val foundArtist = data.str("artist", "artistName", "artist_name", "artists")
        if (!SongMatch.fits(title, listOf(artist), 0, foundTitle, listOfNotNull(foundArtist), null)) {
            throw IllegalStateException("Unison hit is another song")
        }

        val lyrics = data.str("lyrics")?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("No Unison lyrics")

        // TTML is converted to Metrolist's LRC flavours; LRC/plain pass through.
        if (lyrics.trimStart().startsWith("<tt")) {
            val parsed = TTMLParser.parseTTML(lyrics)
            if (parsed.isEmpty()) throw IllegalStateException("Unparseable Unison TTML")
            TTMLParser.toLRC(parsed)
        } else {
            lyrics
        }
    }
}
