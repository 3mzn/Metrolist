/*
 * Spotify Canvas support in Metrolist.
 *
 * Copyright (C) 2026 The Metrolist Group
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, using
 * the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * ---------------------------------------------------------------------------
 * Public Spotify Canvas indexes, ported from upstream Metrolist's
 * `DirectCanvasProvider.publicCanvas`. Spotify serves no Canvas to
 * anonymous sessions, so when there is no usable login (or Spotify's own
 * endpoint answers nothing) the Canvas URL is read from third-party
 * databases that already indexed canvases by Spotify track ID:
 *
 *   1. Spicy Lyrics canvasstore - GET .../provider/canvaslist/{trackId}
 *      -> {"data": {"<trackId>": {"url": "..."} | null}}
 *   2. Aura Music                - GET https://canvas.auramusic.site/api/canvas?trackId=...
 *      -> {"canvasUrl": "..."}   (404 when the track is not indexed)
 *
 * Both shapes were verified live against the running indexes on
 * 2026-12-26. The HTTP calls themselves live in SpotifyCanvasRepository;
 * this file holds only the endpoints and the pure response parsers so
 * they are unit-testable without a network.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.utils.spotify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Spicy Lyrics canvasstore lookup, by Spotify track ID. */
internal const val SPICY_CANVAS_BASE_URL =
    "https://regional.canvasstore.slnode.spicylyrics.org/provider/canvaslist/"

/** Aura Music canvas lookup; the track ID goes in as the `trackId` query parameter. */
internal const val AURA_CANVAS_URL = "https://canvas.auramusic.site/api/canvas"

/** Spotify track IDs are 22 base62 characters; anything else is not worth asking an index about. */
internal val SPOTIFY_TRACK_ID_REGEX = Regex("[A-Za-z0-9]{22}")

private val INDEX_JSON = Json { ignoreUnknownKeys = true }

/**
 * `data[trackId].url` out of a Spicy Lyrics canvaslist response, or null when the
 * track is indexed as having no canvas (`data[trackId]` is JSON null), the body
 * is not the expected shape, or parsing fails. Null is deliberately ambiguous -
 * callers distinguish "index answered, no canvas" from "index unreachable" by
 * HTTP outcome, not by this parser.
 */
internal fun parseSpicyCanvasUrl(
    body: String,
    trackId: String,
): String? =
    runCatching {
        val root = INDEX_JSON.parseToJsonElement(body).jsonObject
        val entry = (root["data"] as? JsonObject)?.get(trackId) as? JsonObject
        entry?.get("url")?.jsonPrimitive?.content
    }.getOrNull()

/** `canvasUrl` out of an Aura Music response, or null when absent/unparseable. */
internal fun parseAuraCanvasUrl(body: String): String? =
    runCatching {
        INDEX_JSON.parseToJsonElement(body).jsonObject["canvasUrl"]?.jsonPrimitive?.content
    }.getOrNull()
