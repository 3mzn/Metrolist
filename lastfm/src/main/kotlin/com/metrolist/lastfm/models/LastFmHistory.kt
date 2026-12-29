package com.metrolist.lastfm.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** One scrobbled play from Last.fm history (upstream LastFmListen). */
data class LastFmListen(
    val title: String,
    val artist: String,
    val album: String?,
    val timestampMs: Long,
    val thumbnail: String?,
)

@Serializable
internal data class LastFmRecentTracksResponse(
    val recenttracks: LastFmRecentTracksPage,
)

@Serializable
internal data class LastFmRecentTracksPage(
    @SerialName("@attr")
    val attr: LastFmRecentTracksAttr,
    val track: JsonElement? = null,
)

@Serializable
internal data class LastFmRecentTracksAttr(
    val page: String = "",
    val total: String = "",
    val totalPages: String = "",
)

@Serializable
internal data class LastFmRecentTrack(
    val name: String = "",
    val artist: JsonElement? = null,
    val album: JsonElement? = null,
    val image: List<LastFmRecentImage> = emptyList(),
    val date: LastFmTrackDate? = null,
    @SerialName("@attr")
    val attr: LastFmNowPlayingAttr? = null,
)

@Serializable
internal data class LastFmRecentImage(
    @SerialName("#text")
    val text: String = "",
    val size: String = "",
)

@Serializable
internal data class LastFmTrackDate(
    val uts: String = "",
)

@Serializable
internal data class LastFmNowPlayingAttr(
    val nowplaying: String = "",
)
