/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.lyricsmatch.SongMatch
import com.metrolist.music.constants.EnableGeniusLyricsKey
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
import org.jsoup.Jsoup

/** Plain lyrics with [Verse]/[Chorus] headers from Genius. Last-resort text source. */
object GeniusLyricsProvider : LyricsProvider {
    override val name = "Genius"

    override fun isEnabled(context: Context): Boolean =
        context.dataStore[EnableGeniusLyricsKey] ?: true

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

    private fun JsonElement?.str(key: String): String? =
        (this as? JsonObject)?.get(key)?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

    /** The first Genius search hit that is the wanted song (Genius gives no length). */
    internal fun geniusPick(hits: JsonArray, title: String, artist: String): JsonElement? =
        hits.map { it.field("result") }.firstOrNull { r ->
            val a = r.str("primary_artist_names") ?: r.field("primary_artist").str("name")
            r != null && a != null && !r.str("title").isNullOrBlank() &&
                SongMatch.artist(listOf(a), listOf(artist)) != SongMatch.Verdict.ABSENT &&
                SongMatch.fits(title, listOf(artist), 0, r.str("title"), listOf(a), null)
        }

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> = runCatching {
        // Genius titles leave guests out: "IV. Sweatpants (feat. Jason Martin)" is "IV. Sweatpants" there.
        val bare = LyricsUtils.cleanTitleForSearch(title)
            .replace(Regex("\\s*[(\\[](?:feat|ft|with)\\.?\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "")
            .trim()
        val search = client.get("https://genius.com/api/search/multi") {
            header("User-Agent", BROWSER_UA)
            parameter("q", "$bare $artist")
        }.body<JsonElement>()

        val sections = search.field("response").field("sections") as? JsonArray
            ?: throw IllegalStateException("No Genius results")
        val hits = sections.firstOrNull { it.str("type") == "song" }
            ?.field("hits") as? JsonArray
            ?: throw IllegalStateException("No Genius hits")
        val url = geniusPick(hits, title, artist).str("url")
            ?: throw IllegalStateException("No Genius match")

        val html = client.get(url) {
            header("User-Agent", BROWSER_UA)
        }.body<String>()
        val doc = Jsoup.parse(html)
        val containers = doc.select("div[data-lyrics-container=true]")
        if (containers.isEmpty()) throw IllegalStateException("No Genius lyrics containers")

        val text = containers.joinToString("\n") { c ->
            c.select("[data-exclude-from-selection=true]").remove()
            c.select("br").append("\\n")
            c.text().replace("\\n", "\n").lines().joinToString("\n") { it.trim() }
        }
        text.replace(Regex("\\n{3,}"), "\n\n").trim().takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Empty Genius lyrics")
    }
}
