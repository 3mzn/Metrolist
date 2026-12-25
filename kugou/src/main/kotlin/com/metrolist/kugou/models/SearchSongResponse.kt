package com.metrolist.kugou.models

import kotlinx.serialization.Serializable

@Serializable
data class SearchSongResponse(
    val status: Int,
    val errcode: Int,
    val error: String,
    val data: Data,
) {
    @Serializable
    data class Data(
        val info: List<Info>,
    ) {
        @Serializable
        data class Info(
            val duration: Int,
            val hash: String,
            // Present in the API response; used to verify a hit is the wanted song.
            val songname: String? = null,
            val singername: String? = null,
        )
    }
}
