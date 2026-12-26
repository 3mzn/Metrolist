package com.metrolist.lrclib

import com.metrolist.lrclib.models.Track
import com.metrolist.lyricsmatch.SongMatch
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlin.math.abs

object LrcLib {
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

            defaultRequest {
                url("https://lrclib.net")
            }

            expectSuccess = true
        }
    }

    // Patterns to clean from title
    private val titleCleanupPatterns = listOf(
        Regex("""\s*\(.*?(official|video|audio|lyrics|lyric|visualizer|hd|hq|4k|remaster|remix|live|acoustic|version|edit|extended|radio|clean|explicit).*?\)""", RegexOption.IGNORE_CASE),
        Regex("""\s*\[.*?(official|video|audio|lyrics|lyric|visualizer|hd|hq|4k|remaster|remix|live|acoustic|version|edit|extended|radio|clean|explicit).*?\]""", RegexOption.IGNORE_CASE),
        Regex("""\s*【.*?】"""),
        Regex("""\s*\|.*$"""),
        Regex("""\s*-\s*(official|video|audio|lyrics|lyric|visualizer).*$""", RegexOption.IGNORE_CASE),
        Regex("""\s*\(feat\..*?\)""", RegexOption.IGNORE_CASE),
        Regex("""\s*\(ft\..*?\)""", RegexOption.IGNORE_CASE),
        Regex("""\s*feat\..*$""", RegexOption.IGNORE_CASE),
        Regex("""\s*ft\..*$""", RegexOption.IGNORE_CASE),
    )

    // Patterns to extract primary artist
    private val artistSeparators = listOf(" & ", " and ", ", ", " x ", " X ", " feat. ", " feat ", " ft. ", " ft ", " featuring ", " with ")

    private fun cleanTitle(title: String): String {
        var cleaned = title.trim()
        for (pattern in titleCleanupPatterns) {
            cleaned = cleaned.replace(pattern, "")
        }
        return cleaned.trim()
    }

    private fun cleanArtist(artist: String): String {
        var cleaned = artist.trim()
        // Get primary artist (first one before any separator)
        for (separator in artistSeparators) {
            if (cleaned.contains(separator, ignoreCase = true)) {
                cleaned = cleaned.split(separator, ignoreCase = true, limit = 2)[0]
                break
            }
        }
        return cleaned.trim()
    }

    private suspend fun queryLyricsWithParams(
        trackName: String? = null,
        artistName: String? = null,
        albumName: String? = null,
        query: String? = null,
    ): List<Track> = runCatching {
        client.get("/api/search") {
            if (query != null) parameter("q", query)
            if (trackName != null) parameter("track_name", trackName)
            if (artistName != null) parameter("artist_name", artistName)
            if (albumName != null) parameter("album_name", albumName)
        }.body<List<Track>>()
    }.getOrDefault(emptyList())

    private suspend fun queryLyrics(
        artist: String,
        title: String,
        album: String? = null,
    ): List<Track> {
        val cleanedTitle = cleanTitle(title)
        val cleanedArtist = cleanArtist(artist)
        
        // Strategy 1: Search with cleaned title and artist
        var results = queryLyricsWithParams(
            trackName = cleanedTitle,
            artistName = cleanedArtist,
            albumName = album
        ).filter { it.hasUsableLyrics }
        
        if (results.isNotEmpty()) return results
        
        // Strategy 2: Search with cleaned title only (artist might be different)
        results = queryLyricsWithParams(
            trackName = cleanedTitle
        ).filter { it.hasUsableLyrics }
        
        if (results.isNotEmpty()) return results
        
        // Strategy 3: Use q parameter with combined search
        results = queryLyricsWithParams(
            query = "$cleanedArtist $cleanedTitle"
        ).filter { it.hasUsableLyrics }
        
        if (results.isNotEmpty()) return results
        
        // Strategy 4: Use q parameter with just title
        results = queryLyricsWithParams(
            query = cleanedTitle
        ).filter { it.hasUsableLyrics }
        
        if (results.isNotEmpty()) return results
        
        // Strategy 5: Try original title if different from cleaned
        if (cleanedTitle != title.trim()) {
            results = queryLyricsWithParams(
                trackName = title.trim(),
                artistName = artist.trim()
            ).filter { it.hasUsableLyrics }
        }
        
        return results
    }

    /** A hit worth converting: word-synced file, line-synced LRC, or plain lyrics. */
    private val Track.hasUsableLyrics: Boolean
        get() = (hasWordSync && !lyricsfile.isNullOrBlank()) || syncedLyrics != null || plainLyrics != null

    /** Whether this hit is the wanted song (title, artist and length — see SongMatch). */
    private fun Track.fitsSong(title: String, artist: String, wantedDurationSec: Int): Boolean =
        !instrumental &&
            (hasWordSync || syncedLyrics != null || plainLyrics != null) &&
            SongMatch.fits(title, listOf(artist), wantedDurationSec.coerceAtLeast(0), trackName, listOf(artistName), this.duration)

    /**
     * Hits that are confidently this song, best first: word-synced files,
     * then line-synced, then plain; closest duration breaks remaining ties.
     * The app-side provider converts the winner to MLX.
     */
    suspend fun searchCandidates(
        title: String,
        artist: String,
        duration: Int,
        album: String? = null,
    ): List<Track> {
        val tracks = queryLyrics(artist, title, album)
        return tracks
            .filter { it.fitsSong(title, artist, duration) }
            .sortedWith(
                compareBy<Track>(
                    { if (it.hasWordSync && !it.lyricsfile.isNullOrBlank()) 0 else if (it.syncedLyrics != null) 1 else 2 },
                    { if (duration > 0) abs(it.duration - duration) else 0.0 },
                ),
            )
    }

    suspend fun getLyrics(
        title: String,
        artist: String,
        duration: Int,
        album: String? = null,
    ) = runCatching {
        val tracks = queryLyrics(artist, title, album)

        // Only hits that are this song, synced first and closest length first.
        val picked = tracks
            .filter { it.fitsSong(title, artist, duration) }
            .minWithOrNull(
                compareBy<Track>(
                    { if (it.syncedLyrics == null) 1 else 0 },
                    { if (duration > 0) abs(it.duration - duration) else 0.0 },
                )
            )

        val res = picked?.let { track -> track.syncedLyrics ?: track.plainLyrics }?.let(LrcLib::Lyrics)

        if (res != null) {
            return@runCatching res.text
        } else {
            throw IllegalStateException("Lyrics unavailable")
        }
    }

    suspend fun getAllLyrics(
        title: String,
        artist: String,
        duration: Int,
        album: String? = null,
        callback: (String) -> Unit,
    ) {
        val tracks = queryLyrics(artist, title, album)

        // Only hits that are this song: synced first, closest length first.
        val fitting = tracks
            .filter { it.fitsSong(title, artist, duration) }
            .sortedWith(
                compareBy<Track>(
                    { if (it.syncedLyrics == null) 1 else 0 },
                    { if (duration > 0) abs(it.duration - duration) else 0.0 },
                )
            )

        var count = 0
        var plainSent = false
        for (track in fitting) {
            currentCoroutineContext().ensureActive()
            if (count >= 4) break
            val synced = track.syncedLyrics
            if (synced != null) {
                count++
                callback(synced)
            } else if (!plainSent) {
                plainSent = true
                count++
                track.plainLyrics?.let(callback)
            }
        }
    }

    suspend fun lyrics(
        artist: String,
        title: String,
    ) = runCatching {
        queryLyrics(artist = artist, title = title, album = null)
    }

    @JvmInline
    value class Lyrics(
        val text: String,
    ) {
        val sentences
            get() =
                runCatching {
                    buildMap {
                        put(0L, "")
                        text.trim().lines().filter { it.length >= 10 }.forEach {
                            put(
                                it[8].digitToInt() * 10L +
                                    it[7].digitToInt() * 100 +
                                    it[5].digitToInt() * 1000 +
                                    it[4].digitToInt() * 10000 +
                                    it[2].digitToInt() * 60 * 1000 +
                                    it[1].digitToInt() * 600 * 1000,
                                it.substring(10),
                            )
                        }
                    }
                }.getOrNull()
    }
}


