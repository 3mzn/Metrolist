package com.metrolist.lastfm

import com.metrolist.lastfm.models.Authentication
import com.metrolist.lastfm.models.LastFmError
import com.metrolist.lastfm.models.LastFmListen
import com.metrolist.lastfm.models.LastFmRecentTrack
import com.metrolist.lastfm.models.LastFmRecentTracksResponse
import com.metrolist.lastfm.models.TokenResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.*
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

object LastFM {
    var sessionKey: String? = null

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    private val client by lazy {
        HttpClient(OkHttp) {
            install(ContentNegotiation) {
                json(json)
            }
            defaultRequest { url("https://ws.audioscrobbler.com/2.0/") }
            expectSuccess = false
        }
    }

    private fun Map<String, String>.apiSig(secret: String): String {
        val sorted = toSortedMap()
        val toHash = sorted.entries.joinToString("") { it.key + it.value } + secret
        val digest = MessageDigest.getInstance("MD5").digest(toHash.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun HttpRequestBuilder.lastfmParams(
        method: String,
        apiKey: String,
        secret: String,
        sessionKey: String? = null,
        extra: Map<String, String> = emptyMap(),
        format: String = "json"
    ) {
        contentType(ContentType.Application.FormUrlEncoded)
        userAgent("Metrolist (https://github.com/MetrolistGroup/Metrolist)")
        val paramsForSig = mutableMapOf(
            "method" to method,
            "api_key" to apiKey
        ).apply {
            sessionKey?.let { put("sk", it) }
            putAll(extra)
        }
        val apiSig = paramsForSig.apiSig(secret)
        setBody(FormDataContent(Parameters.build {
            paramsForSig.forEach { (k, v) -> append(k, v) }
            append("api_sig", apiSig)
            append("format", format)
        }))
    }

    // OAuth methods (kept for backward compatibility)
    suspend fun getToken() = runCatching {
        client.post {
            lastfmParams(
                method = "auth.getToken",
                apiKey = API_KEY,
                secret = SECRET
            )
        }.body<TokenResponse>()
    }

    suspend fun getSession(token: String) = runCatching {
        client.post {
            lastfmParams(
                method = "auth.getSession",
                apiKey = API_KEY,
                secret = SECRET,
                extra = mapOf("token" to token)
            )
        }.body<Authentication>()
    }

    fun getAuthUrl(token: String): String {
        return "https://www.last.fm/api/auth/?api_key=$API_KEY&token=$token"
    }

    // Mobile session authentication
    suspend fun getMobileSession(username: String, password: String) = runCatching {
        val response = client.post {
            lastfmParams(
                method = "auth.getMobileSession",
                apiKey = API_KEY,
                secret = SECRET,
                extra = mapOf("username" to username, "password" to password)
            )
            parameter("format", "json")
        }

        val responseText = response.bodyAsText()
        if (responseText.contains("\"error\"")) {
            val error = json.decodeFromString<LastFmError>(responseText)
            throw LastFmException(error.error, error.message)
        }
        json.decodeFromString<Authentication>(responseText)
    }

    class LastFmException(val code: Int, override val message: String) : Exception(message) {
        override fun toString(): String = "LastFmException(code=$code, message=$message)"
    }

    suspend fun updateNowPlaying(
        artist: String, track: String,
        album: String? = null, trackNumber: Int? = null, duration: Int? = null
    ) = runCatching {
        client.post {
            lastfmParams(
                method = "track.updateNowPlaying",
                apiKey = API_KEY,
                secret = SECRET,
                sessionKey = sessionKey!!,
                extra = buildMap {
                    put("artist", artist)
                    put("track", track)
                    album?.let { put("album", it) }
                    trackNumber?.let { put("trackNumber", it.toString()) }
                    duration?.let { put("duration", it.toString()) }
                }
            )
            parameter("format", "json")
        }
    }

    suspend fun scrobble(
        artist: String, track: String, timestamp: Long,
        album: String? = null, trackNumber: Int? = null, duration: Int? = null
    ) = runCatching {
        client.post {
            lastfmParams(
                method = "track.scrobble",
                apiKey = API_KEY,
                secret = SECRET,
                sessionKey = sessionKey!!,
                extra = buildMap {
                    put("artist[0]", artist)
                    put("track[0]", track)
                    put("timestamp[0]", timestamp.toString())
                    album?.let { put("album[0]", it) }
                    trackNumber?.let { put("trackNumber[0]", it.toString()) }
                    duration?.let { put("duration[0]", it.toString()) }
                }
            )
            parameter("format", "json")
        }
    }


    suspend fun setLoveStatus(
        artist: String, track: String, love: Boolean
    ) = runCatching {
        val method = if (love) "track.love" else "track.unlove"
        client.post {
            lastfmParams(
                method = method,
                apiKey = API_KEY,
                secret = SECRET,
                sessionKey = sessionKey!!,
                extra = buildMap {
                    put("artist", artist)
                    put("track", track)
                }
            )
            parameter("format", "json")
        }
    }

    // API keys passed from the app module (loaded from BuildConfig/GitHub Secrets)
    private var API_KEY = ""
    private var SECRET = ""

    /**
     * Initialize LastFM with API credentials
     * @param apiKey LastFM API key
     * @param secret LastFM secret key
     */
    fun initialize(apiKey: String, secret: String) {
        API_KEY = apiKey
        SECRET = secret
    }

    fun isInitialized(): Boolean = API_KEY.isNotEmpty() && SECRET.isNotEmpty()

    const val DEFAULT_SCROBBLE_DELAY_PERCENT = 0.5f
    const val DEFAULT_SCROBBLE_MIN_SONG_DURATION = 30
    const val DEFAULT_SCROBBLE_DELAY_SECONDS = 180

    private const val HISTORY_PAGE_SIZE = 200
    private const val MAX_HISTORY_SCROBBLES = 250_000
    private const val LASTFM_PLACEHOLDER_HASH = "2a96cbd8b46e442fc41c2b86b821562f"

    /**
     * Fetches the user's full scrobble history in [sinceMs]..[untilMs] (upstream
     * user.getRecentTracks pagination with consistency checks). Fails as a whole on any
     * inconsistent page, like upstream, so callers never merge a partial history.
     */
    suspend fun getListeningHistory(
        user: String,
        sinceMs: Long,
        untilMs: Long,
    ): Result<List<LastFmListen>> = runCatching {
        check(isInitialized() && user.isNotBlank() && sinceMs <= untilMs)
        val listens = mutableListOf<LastFmListen>()
        var page = 1
        var expectedTotal: Int? = null
        var pages: Int
        do {
            val responseText =
                client.get {
                    parameter("method", "user.getRecentTracks")
                    parameter("user", user)
                    parameter("api_key", API_KEY)
                    parameter("format", "json")
                    parameter("limit", HISTORY_PAGE_SIZE)
                    parameter("page", page)
                    parameter("from", sinceMs / 1000 - 1)
                    parameter("to", untilMs / 1000 + 1)
                }.bodyAsText()
            if (responseText.contains("\"error\"")) {
                val error = json.decodeFromString<LastFmError>(responseText)
                throw LastFmException(error.error, error.message)
            }
            val recent = json.decodeFromString<LastFmRecentTracksResponse>(responseText).recenttracks
            check(recent.attr.page.toIntOrNull() == page)
            val total = checkNotNull(recent.attr.total.toIntOrNull())
            check(total in 0..MAX_HISTORY_SCROBBLES)
            pages = checkNotNull(recent.attr.totalPages.toIntOrNull())
            check(pages in 0..(total + HISTORY_PAGE_SIZE - 1) / HISTORY_PAGE_SIZE)
            check(expectedTotal == null || expectedTotal == total)
            expectedTotal = total
            val tracks =
                when (val trackElement = recent.track) {
                    is JsonArray -> trackElement.toList()
                    is JsonObject -> listOf(trackElement)
                    else -> {
                        check(total == 0)
                        emptyList()
                    }
                }
            // One extra entry is allowed for the now-playing track Last.fm prepends to page 1.
            check(tracks.size <= HISTORY_PAGE_SIZE + 1)
            for (element in tracks) {
                val track = json.decodeFromJsonElement<LastFmRecentTrack>(element)
                if (track.attr?.nowplaying == "true") continue
                val seconds = checkNotNull(track.date?.uts?.toLongOrNull())
                check(seconds in 0..Long.MAX_VALUE / 1000)
                val timestamp = seconds * 1000
                val artist =
                    when (val artistJson = track.artist) {
                        is JsonObject -> (artistJson["#text"] ?: artistJson["name"])?.jsonPrimitive?.contentOrNull
                        is kotlinx.serialization.json.JsonPrimitive -> artistJson.contentOrNull
                        else -> null
                    }
                check(track.name.isNotBlank() && !artist.isNullOrBlank())
                val album =
                    when (val albumJson = track.album) {
                        is JsonObject -> albumJson["#text"]?.jsonPrimitive?.contentOrNull
                        is kotlinx.serialization.json.JsonPrimitive -> albumJson.contentOrNull
                        else -> null
                    }
                val thumbnail =
                    track.image.lastOrNull { !it.text.contains(LASTFM_PLACEHOLDER_HASH) }
                        ?.text
                        ?.takeIf { it.isNotBlank() }
                listens += LastFmListen(
                    title = track.name,
                    artist = artist.trim(),
                    album = album?.takeIf(String::isNotBlank),
                    timestampMs = timestamp,
                    thumbnail = thumbnail,
                )
                check(listens.size <= total)
            }
            check(total == 0 || tracks.isNotEmpty())
            page++
            if (page <= pages) delay(250)
        } while (page <= pages)
        check(listens.size == expectedTotal)
        listens.filter { it.timestampMs in sinceMs..untilMs }
    }
}
