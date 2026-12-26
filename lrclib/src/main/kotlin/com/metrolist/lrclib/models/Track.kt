package com.metrolist.lrclib.models

import kotlinx.serialization.Serializable

@Serializable
data class Track(
    val id: Int,
    val trackName: String,
    val artistName: String,
    val albumName: String? = null,
    val duration: Double,
    val instrumental: Boolean = false,
    val plainLyrics: String?,
    val syncedLyrics: String?,
    val hasWordSync: Boolean = false,
    val lyricsfile: String? = null,
)
