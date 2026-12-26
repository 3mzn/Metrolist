/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.music.constants.EnableQQMusicKey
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

/**
 * QQ Music's word-timed karaoke lyrics (QRC), as served by Better Lyrics ("Portato").
 * Only songs Better Lyrics already has on file come back.
 */
object QQLyricsProvider : LyricsProvider {
    override val name = "QQ Music"

    override fun isEnabled(context: Context): Boolean =
        context.dataStore[EnableQQMusicKey] ?: true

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

    private val lrcLine = Regex("\\[\\d{1,2}:\\d{2}")
    private val qrcHead = Regex("\\[\\d+,\\d+]")

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> = runCatching {
        val response = client.get("https://api.betterlyrics.org/qq/getLyrics") {
            header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36")
            parameter("s", LyricsUtils.cleanTitleForSearch(title))
            parameter("a", artist)
            if (duration > 0) parameter("d", duration)
            if (!album.isNullOrBlank()) parameter("al", album)
        }.body<JsonElement>()

        val xml = (response as? JsonObject)?.get("lyrics")
            ?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?: throw IllegalStateException("No QQ lyrics")
        val content = Regex("LyricContent=\"(.*?)\"\\s*/?>", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1)?.let(::decodeLyricsEntities)
            ?: throw IllegalStateException("No QQ lyric content")

        when {
            qrcHead.containsMatchIn(content) ->
                KaraokeConverters.qrcToRichSync(content) ?: throw IllegalStateException("Unparseable QRC")
            lrcLine.containsMatchIn(content) -> content
            else -> throw IllegalStateException("No QQ lyrics")
        }
    }
}
