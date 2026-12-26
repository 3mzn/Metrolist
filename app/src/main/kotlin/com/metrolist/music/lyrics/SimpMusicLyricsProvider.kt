/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * ---------------------------------------------------------------------------
 * Ported from upstream Metrolist's `SimpMusicLyricsProvider`: lyrics by
 * video ID from api-lyrics.simpmusic.org (SimpMusic's own service), with
 * the answer closest in duration to the video picked. Upstream only asks
 * this source in music-video context (its timings follow the video), which
 * LyricsHelper enforces; conversion to MLX is upstream's lrcToMlx.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.music.constants.LyricsSimpMusicEnabledKey
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs

object SimpMusicLyricsProvider : LyricsProvider {
    override val name = "SimpMusic"

    override fun isEnabled(context: Context): Boolean =
        context.dataStore[LyricsSimpMusicEnabledKey] ?: true

    private val client by lazy {
        HttpClient(CIO) {
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
            }
            expectSuccess = false
        }
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val BASE_URL = "https://api-lyrics.simpmusic.org/v1"

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> =
        runCatching {
            val response: HttpResponse =
                client.get("$BASE_URL/$id") {
                    header("User-Agent", "SimpMusicLyrics/1.0")
                    header("Accept", "application/json")
                }
            if (!response.status.isSuccess()) throw IllegalStateException("Lyrics unavailable")
            val responseText = response.bodyAsText()
            check(responseText.isNotBlank()) { "Empty lyrics response" }
            val root = json.parseToJsonElement(responseText).jsonObject
            check(root["type"]?.jsonPrimitive?.content == "success") { "Lyrics lookup failed" }

            val data = checkNotNull(root["data"]?.jsonArray) { "Missing lyrics data" }
            if (data.isEmpty()) throw IllegalStateException("Lyrics unavailable")

            val durationMs = duration.takeIf { it > 0 }?.let { it * 1000L }
            val tracks =
                if (durationMs != null) {
                    val dSec = (durationMs / 1000).toInt()
                    val filtered = data.filter { abs((it.jsonObject["durationSeconds"]?.jsonPrimitive?.intOrNull ?: 0) - dSec) <= 10 }
                    filtered.ifEmpty { data.toList() }
                } else {
                    data.toList()
                }

            val best =
                if (durationMs != null) {
                    val dSec = (durationMs / 1000).toInt()
                    tracks.minByOrNull { abs((it.jsonObject["durationSeconds"]?.jsonPrimitive?.intOrNull ?: 0) - dSec) }
                } else {
                    tracks.firstOrNull()
                } ?: throw IllegalStateException("Lyrics unavailable")

            val obj = best.jsonObject
            val rawLyrics =
                obj["richSyncLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Lyrics unavailable")

            lrcToMlx(rawLyrics.removeNoobSyncCredit(), null, null)
                ?: throw IllegalStateException("Lyrics unavailable")
        }

    private fun String.removeNoobSyncCredit(): String =
        lines()
            .filterNot { line ->
                line
                    .trim()
                    .replace(Regex("""^(?:\[\d{1,2}:\d{2}\.\d{2,3}])+"""), "")
                    .trim()
                    .equals("Synced by Noob.exe", ignoreCase = true)
            }.joinToString("\n")
            .trim()
}
