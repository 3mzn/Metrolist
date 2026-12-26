/*
 * Spotify Canvas support in Metrolist.
 *
 * Copyright (C) 2025 maxrave-dev (SimpMusic)
 * Copyright (C) 2025 The Metrolist Group
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * ---------------------------------------------------------------------------
 * Ported from SimpMusic's `LyricsCanvasRepositoryImpl.getCanvas`
 * (core/data/.../repository/LyricsCanvasRepositoryImpl.kt lines 114-245), GPL-3.0.
 *
 * DO NOT REWRITE THE LOGIC. Three things here are upstream's, not ours, and each is a
 * deliberate preservation rather than an oversight:
 *
 *  1. The query scrub regexes, which strip "(feat." / "&" / "&egrave;" / "." noise before
 *     searching. They are the reason the search matches at all.
 *  2. The candidate selection. This WAS SimpMusic's first-hit pick (its duration
 *     branch compared milliseconds against seconds, so it never fired - spec 14.1e)
 *     until the 2026-12-26 no-login Canvas decision replaced it on BOTH paths with
 *     upstream Metrolist's strict matcher (`CanvasTrackMatcher.kt`): a track ID found
 *     anonymously is worthless if it is the wrong song, and the same gate now
 *     protects the logged-in path. The search query scrub below stays verbatim.
 *  3. `?: (0 / 1000)`, integer division of zero, which is just a zero default.
 *
 * What is ours, and has no SimpMusic equivalent: the cache *index*. SimpMusic writes
 * `canvasUrl` into its `song` table, which we cannot do because this project must not
 * change the database schema (AGENTS.md, spec 11.4). The verdict therefore lives in
 * DataStore instead. The video bytes still use SimpMusic's `spotifyCanvas` SimpleCache.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.utils.spotify

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.metrolist.music.constants.SpotifyCanvasCacheKey
import com.metrolist.music.constants.SpotifyCanvasFailureCountKey
import com.metrolist.music.di.CanvasCache
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.safeDataStoreEdit
import com.metrolist.spotify.Spotify
import com.metrolist.spotify.SpotifyHttpException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Spec 9.2: consecutive Spotify API failures that auto-disable the feature. */
const val SPOTIFY_CANVAS_FAILURE_LIMIT = 3

private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/**
 * One track's Canvas verdict.
 *
 * A null [canvasUrl] with [noCanvasAttempts] at or above the threshold is the cached
 * "confirmed no canvas" verdict. Below the threshold it is only a counter.
 */
@Serializable
private data class CanvasCacheEntry(
    val canvasUrl: String? = null,
    val canvasThumbUrl: String? = null,
    val isVideo: Boolean = true,
    val noCanvasAttempts: Int = 0,
) {
    val isConfirmedEmpty: Boolean get() = canvasUrl == null && noCanvasAttempts >= NEGATIVE_CACHE_THRESHOLD
}

/** Why a lookup ended the way it did. Drives what may be cached - see spec 9.2. */
private sealed interface Outcome {
    /** A Canvas was found and written to disk. */
    data class Success(val result: CanvasResult) : Outcome

    /** Spotify answered normally and there is genuinely no Canvas for this track. */
    data object CleanNegative : Outcome

    /**
     * The lookup never got a usable answer. Never a negative, whatever the cause.
     *
     * [cause] exists only so the user-facing notification can say something actionable. It does
     * **not** affect caching: spec 9.2 groups an outage, a timeout and an expired token together,
     * because all three prove nothing about whether this track has a Canvas.
     *
     * [countsAsFailure] is false for failures on the anonymous (signed-out) path: those
     * must never advance the consecutive-failure counter, because the notification it
     * eventually fires exists to tell a signed-in user their session broke - a user who
     * never logged in has no session to report. The verdict is still never cached either
     * way; only the counter differs.
     */
    data class Failure(
        val cause: FailureCause,
        val countsAsFailure: Boolean = true,
    ) : Outcome

    /** Maps to the shared enum so the tested policy is the one that runs. */
    val kind: OutcomeKind
        get() =
            when (this) {
                is Success -> OutcomeKind.SUCCESS
                is CleanNegative -> OutcomeKind.CLEAN_NEGATIVE
                is Failure -> OutcomeKind.TRANSPORT_FAILURE
            }
}

/**
 * Counts of what the Canvas index currently holds, for the Storage settings screen.
 *
 * Deliberately about *records*, not bytes: the size and its limit come from the `SimpleCache`, and
 * mixing the two in one row would read as if clearing one cleared the other. They are independent —
 * the video cache can be emptied while every URL verdict survives, and vice versa.
 */
data class CanvasCacheCounts(
    /** Tracks with a resolved Canvas URL. */
    val withCanvas: Int = 0,
    /** Tracks confirmed to have no Canvas (spec §9.2 threshold reached). */
    val confirmedEmpty: Int = 0,
)

/** Why a Canvas lookup failed. None of these is evidence about the track itself. */
internal enum class FailureCause {
    /** No usable route to Spotify: offline, DNS failure, timeout, connection reset. */
    UNREACHABLE,

    /** Spotify answered and rejected us. The stored session or token has expired. */
    AUTH_EXPIRED,

    /** Spotify answered with a server-side error. */
    SERVER_ERROR,
}

@Singleton
class SpotifyCanvasRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionRepository: SpotifySessionRepository,
    @param:CanvasCache private val canvasCache: Cache,
) {
    private val TAG = "SpotifyCanvas"
    private val spotify = Spotify()

    /** 8s per request, matching upstream `DirectCanvasProvider`'s timeout budget. */
    private val indexHttp =
        OkHttpClient
            .Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()

    /**
     * Fetches, caches and returns the Canvas for one track, or null when there is none.
     *
     * Never throws and never blocks playback: every failure path resolves to null.
     */
    suspend fun getCanvas(
        videoId: String,
        title: String,
        artist: String,
        duration: Int,
        album: String? = null,
    ): CanvasResult? =
        withContext(Dispatchers.IO) {
            // No flag gate: this runs only when called, and Phase 5 calls it solely from the
            // completed 1s hold (spec §6.1 — no fetch before the threshold). The Phase 3
            // track-change hook that used to call this is gone.
            cachedEntry(videoId)?.let { entry ->
                if (entry.isConfirmedEmpty) {
                    Timber.tag(TAG).d("no canvas (cached negative) for $videoId '$title'")
                    return@withContext null
                }
                entry.canvasUrl?.let { url ->
                    Timber.tag(TAG).d("cache hit for $videoId '$title' -> $url")
                    return@withContext CanvasResult(entry.isVideo, url, entry.canvasThumbUrl)
                }
            }

            when (val outcome = resolve(videoId, title, artist, duration, album)) {
                is Outcome.Success -> {
                    applyOutcome(videoId, outcome)
                    outcome.result
                }

                is Outcome.CleanNegative -> {
                    applyOutcome(videoId, outcome)
                    null
                }

                is Outcome.Failure -> {
                    applyOutcome(videoId, outcome)
                    null
                }
            }
        }

    /**
     * The whole network path.
     *
     * Search and the query scrub are ported from SimpMusic's `getCanvas` body as before.
     * What changed (2026-12-26 no-login decision): with no usable login, [resolve] now
     * searches with an anonymous token and reads the Canvas from the public indexes
     * instead of failing outright; with a login, Spotify's own endpoint stays primary
     * and the indexes are the fallback when it serves nothing or fails. Either way the
     * search hit must pass the strict matcher before its track ID is trusted.
     */
    private suspend fun resolve(
        videoId: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Outcome {
        val hasLoginCookie = sessionRepository.isLoggedInNow()
        val loggedInTokens = sessionRepository.validTokens()
        val tokens =
            loggedInTokens ?: sessionRepository.anonymousTokens()
                ?: run {
                    Timber.tag(TAG).w("no Spotify route for $videoId - signed out and anonymous mint failed, or the stored cookie is stale and anonymous mint failed")
                    return Outcome.Failure(FailureCause.AUTH_EXPIRED, countsAsFailure = hasLoginCookie)
                }
        if (loggedInTokens == null) {
            Timber.tag(TAG).d("not logged in for $videoId - anonymous search + public indexes")
        }

        // Ported verbatim from SimpMusic. The scrub is what makes the search match at all.
        val q =
            "$title $artist"
                .replace(
                    Regex("\\((feat\\.|ft.|cùng với|con|mukana|com|avec|合作音乐人: ) "),
                    " ",
                ).replace(
                    Regex("( và | & | и | e | und |, |和| dan)"),
                    " ",
                ).replace("  ", " ")
                .replace(Regex("([()])"), "")
                .replace(".", " ")
                .replace("  ", " ")
        Timber.tag(TAG).d("query for $videoId: '$q' (from '$title' / '$artist')")

        val search =
            spotify
                .searchSpotifyTrack(q, tokens.personal, tokens.client)
                .getOrElse {
                    Timber.tag(TAG).w(it, "search failed for $videoId")
                    return Outcome.Failure(FailureCause.UNREACHABLE, countsAsFailure = hasLoginCookie)
                }

        val items = search.data?.searchV2?.tracksV2?.items
        if (items.isNullOrEmpty()) {
            Timber.tag(TAG).d("search returned nothing for $videoId '$title'")
            return Outcome.CleanNegative
        }

        // Strict identity gate (CanvasTrackMatcher), replacing the old first-hit pick.
        // `duration` arrives in seconds; the matcher works in milliseconds. The caller
        // passes every artist name joined with ", ", so the primary artist is the first.
        val durationMs = if (duration > 0) duration * 1000L else null
        val primaryArtist = artist.substringBefore(",").trim().ifBlank { null }
        val matchedIds =
            items
                .mapNotNull { item ->
                    val data = item.item?.data ?: return@mapNotNull null
                    val id = data.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val artistNames = data.artists?.items.orEmpty().mapNotNull { it.profile?.name }
                    val matches =
                        matchesCanvasTrack(
                            title = title,
                            artist = artist,
                            album = album,
                            durationMs = durationMs,
                            foundTitle = data.name,
                            foundArtist = artistNames.joinToString(", "),
                            foundAlbum = data.albumOfTrack?.name,
                            foundDurationMs = data.duration?.totalMilliseconds?.toLong(),
                            primaryArtist = primaryArtist,
                            foundPrimaryArtist = artistNames.firstOrNull(),
                        )
                    if (matches) id else null
                }.distinct()

        if (matchedIds.isEmpty()) {
            Timber.tag(TAG).d(
                "no Spotify candidate matched '$title' / '$artist' for $videoId out of ${items.size}; treating as no canvas",
            )
            return Outcome.CleanNegative
        }
        Timber.tag(TAG).d(
            "matched Spotify track(s) $matchedIds for $videoId '$title' out of ${items.size} candidate(s)",
        )

        var sawCleanAnswer = false
        var transportCause: FailureCause? = null

        for (spotifyTrackId in matchedIds) {
            if (loggedInTokens != null) {
                when (val direct = directCanvas(spotifyTrackId, loggedInTokens)) {
                    is DirectOutcome.Found -> {
                        Timber.tag(TAG).d("canvas for $videoId: ${direct.result.canvasUrl}")
                        writeVideoToCache(direct.result)
                        return Outcome.Success(direct.result)
                    }

                    DirectOutcome.CleanNegative -> sawCleanAnswer = true
                    is DirectOutcome.Failure -> if (transportCause == null) transportCause = direct.cause
                }
            }

            when (val pub = publicIndexCanvas(spotifyTrackId)) {
                is PublicOutcome.Found -> {
                    val result = CanvasResult(isVideo = pub.url.contains(".mp4"), canvasUrl = pub.url)
                    Timber.tag(TAG).d("canvas for $videoId from public index: ${result.canvasUrl}")
                    writeVideoToCache(result)
                    return Outcome.Success(result)
                }

                PublicOutcome.Miss -> sawCleanAnswer = true
                is PublicOutcome.Unavailable -> if (transportCause == null) transportCause = pub.cause
            }
        }

        // Nobody produced a Canvas. A clean answer from Spotify or an index along the
        // way is still a successful *load* (it resets the failure counter under spec
        // 9.2); only an all-transport-failure run counts as a failure.
        return if (sawCleanAnswer) {
            Outcome.CleanNegative
        } else {
            Outcome.Failure(transportCause ?: FailureCause.UNREACHABLE, countsAsFailure = hasLoginCookie)
        }
    }

    private sealed interface DirectOutcome {
        data class Found(val result: CanvasResult) : DirectOutcome

        data object CleanNegative : DirectOutcome

        data class Failure(val cause: FailureCause) : DirectOutcome
    }

    /** Spotify's own Canvas endpoint, logged-in tokens only. Never throws. */
    private suspend fun directCanvas(
        spotifyTrackId: String,
        tokens: SpotifySessionRepository.SpotifyTokens,
    ): DirectOutcome {
        val canvas =
            spotify
                .getSpotifyCanvas(spotifyTrackId, tokens.personal, tokens.client)
                .getOrElse { error ->
                    // The status is only reachable because `getSpotifyCanvas` rejects non-2xx
                    // before decoding. Without that, an error body is decoded as if it were a
                    // payload and a dead Spotify looks exactly like an empty track.
                    val cause =
                        when (error) {
                            is SpotifyHttpException ->
                                when (error.status) {
                                    401, 403 -> FailureCause.AUTH_EXPIRED
                                    else -> FailureCause.SERVER_ERROR
                                }

                            else -> FailureCause.UNREACHABLE
                        }
                    Timber.tag(TAG).w(error, "canvas fetch failed for $spotifyTrackId ($cause)")
                    return DirectOutcome.Failure(cause)
                }

        val result = canvas.toCanvasResult() ?: return DirectOutcome.CleanNegative
        if (!isTrustedCanvasUrl(result.canvasUrl)) {
            Timber.tag(TAG).w("Spotify returned a Canvas URL off Spotify's CDN for $spotifyTrackId; ignoring it")
            return DirectOutcome.CleanNegative
        }
        return DirectOutcome.Found(result)
    }

    private sealed interface PublicOutcome {
        data class Found(val url: String) : PublicOutcome

        /** At least one index answered normally and had no Canvas for this track. */
        data object Miss : PublicOutcome

        /** Neither index produced a usable answer. */
        data class Unavailable(val cause: FailureCause) : PublicOutcome
    }

    /**
     * The Canvas URL for [spotifyTrackId] from the public indexes: Spicy Lyrics first,
     * Aura second (upstream's order). Blocking HTTP - [getCanvas] already runs this on
     * Dispatchers.IO. Never throws; a URL is only handed back after the trusted-CDN
     * check, because these servers are third parties.
     */
    private fun publicIndexCanvas(spotifyTrackId: String): PublicOutcome {
        if (!SPOTIFY_TRACK_ID_REGEX.matches(spotifyTrackId)) {
            Timber.tag(TAG).d("track id '$spotifyTrackId' is not a Spotify id shape; skipping public indexes")
            return PublicOutcome.Miss
        }

        var answered = false
        var failure: FailureCause? = null

        // 1. Spicy Lyrics canvasstore.
        try {
            val request =
                Request
                    .Builder()
                    .url(SPICY_CANVAS_BASE_URL + spotifyTrackId)
                    .header("Accept", "application/json")
                    .build()
            indexHttp.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    answered = true
                    val url = response.body?.string()?.let { parseSpicyCanvasUrl(it, spotifyTrackId) }
                    if (isTrustedCanvasUrl(url)) return PublicOutcome.Found(url.orEmpty())
                    Timber.tag(TAG).d("Spicy Lyrics had no trusted canvas for $spotifyTrackId")
                } else if (response.code == 404) {
                    answered = true
                } else {
                    failure = if (response.code >= 500) FailureCause.SERVER_ERROR else FailureCause.UNREACHABLE
                    Timber.tag(TAG).w("Spicy Lyrics lookup failed for $spotifyTrackId (HTTP ${response.code})")
                }
            }
        } catch (e: Exception) {
            failure = FailureCause.UNREACHABLE
            Timber.tag(TAG).w(e, "Spicy Lyrics lookup failed for $spotifyTrackId")
        }

        // 2. Aura Music.
        try {
            val request =
                Request
                    .Builder()
                    .url("$AURA_CANVAS_URL?trackId=$spotifyTrackId")
                    .header("Accept", "application/json")
                    .build()
            indexHttp.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    answered = true
                    val url = response.body?.string()?.let { parseAuraCanvasUrl(it) }
                    if (isTrustedCanvasUrl(url)) return PublicOutcome.Found(url.orEmpty())
                    Timber.tag(TAG).d("Aura had no trusted canvas for $spotifyTrackId")
                } else if (response.code == 404) {
                    answered = true
                } else {
                    failure = if (response.code >= 500) FailureCause.SERVER_ERROR else FailureCause.UNREACHABLE
                    Timber.tag(TAG).w("Aura lookup failed for $spotifyTrackId (HTTP ${response.code})")
                }
            }
        } catch (e: Exception) {
            failure = FailureCause.UNREACHABLE
            Timber.tag(TAG).w(e, "Aura lookup failed for $spotifyTrackId")
        }

        return if (answered) PublicOutcome.Miss else PublicOutcome.Unavailable(failure ?: FailureCause.UNREACHABLE)
    }

    /**
     * Downloads the Canvas into the `spotifyCanvas` SimpleCache so Phase 4's player reads it warm.
     *
     * SimpMusic reaches the same cache by streaming through a `CacheDataSource` during playback;
     * with no player in this phase, `CacheWriter` is the supported way to populate it without one.
     * The cache key is the URL, which is why the URL is remembered separately.
     */
    private fun writeVideoToCache(result: CanvasResult) {
        if (!result.isVideo) return
        val dataSource =
            CacheDataSource
                .Factory()
                .setCache(canvasCache)
                .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(OkHttpClient()))
                .createDataSource()
        runCatching {
            CacheWriter(dataSource, DataSpec(Uri.parse(result.canvasUrl)), null, null).cache()
            Timber.tag(TAG).d("pre-cached ${result.canvasUrl} (cache now ${canvasCache.cacheSpace} bytes)")
        }.onFailure {
            // A cache miss is not a Canvas failure: the URL is still stored and Phase 4 can
            // stream it. Log only.
            Timber.tag(TAG).w(it, "could not pre-cache canvas video; it will stream instead")
        }
    }

    /**
     * Returns an already-resolved Canvas for [videoId], or null.
     *
     * **Read-only by design: never touches the network.** This only reads what a previous
     * fetch already stored — which is what the first Phase 4 run proved by rendering nothing
     * whenever fetching was off, despite a perfectly good Canvas sitting in the cache.
     *
     * Returns null both when the track has no Canvas *and* when it simply has not been looked up
     * yet. The caller cannot tell those apart, and does not need to: both mean "no Canvas to show".
     */
    suspend fun cachedCanvas(videoId: String): CanvasResult? {
        val entry = cachedEntry(videoId) ?: return null
        val url = entry.canvasUrl ?: return null
        return CanvasResult(entry.isVideo, url, entry.canvasThumbUrl)
    }

    // ---------------------------------------------------------------- settings support

    /**
     * How many tracks the index holds in each state, for the Storage settings screen.
     *
     * The negative count is only ever [CanvasCacheEntry.isConfirmedEmpty] — a track whose Canvas
     * was seen to be missing enough times to be trusted (spec §9.2). Tracks still under the
     * threshold are *not* counted here: they are retryable state, not a verdict, and showing them
     * as "no Canvas" would misreport tracks that would very likely fetch successfully next time.
     */
    suspend fun cacheCounts(): CanvasCacheCounts {
        val index = readIndex()
        return CanvasCacheCounts(
            withCanvas = index.count { it.value.canvasUrl != null },
            confirmedEmpty = index.count { it.value.isConfirmedEmpty },
        )
    }

    /**
     * Drops every confirmed "no Canvas" verdict, and zeroes the consecutive-failure counter.
     *
     * Scoped to confirmed negatives only (spec §9.2). Resolved entries keep their URLs so working
     * Canvases are untouched — the point is to undo a wrong verdict, not to forget everything.
     *
     * The counter reset is part of the same operation, not a separate decision. That counter
     * drives the §9.2 failure notification, so a user who clears the records *because* Spotify was
     * misbehaving would otherwise get the notification again almost immediately, and the symptom
     * they just tried to clear would look unfixed.
     *
     * @return how many verdicts were dropped
     */
    suspend fun clearConfirmedNegatives(): Int {
        val index = readIndex()
        val kept = index.filterValues { !it.isConfirmedEmpty }
        val removed = index.size - kept.size
        if (removed > 0) {
            context.safeDataStoreEdit { it[SpotifyCanvasCacheKey] = JSON.encodeToString(kept) }
        }
        val failures = context.dataStore.data.first()[SpotifyCanvasFailureCountKey] ?: 0
        if (failures != 0) {
            context.safeDataStoreEdit { it[SpotifyCanvasFailureCountKey] = 0 }
        }
        Timber.tag(TAG).d("cleared $removed confirmed no-canvas verdict(s); failure counter zeroed")
        return removed
    }

    // ---------------------------------------------------------------- cache index

    private suspend fun cachedEntry(videoId: String): CanvasCacheEntry? = readIndex()[videoId]

    private suspend fun readIndex(): Map<String, CanvasCacheEntry> {
        val raw = context.dataStore.data.first()[SpotifyCanvasCacheKey].orEmpty()
        if (raw.isEmpty()) return emptyMap()
        return runCatching { JSON.decodeFromString<Map<String, CanvasCacheEntry>>(raw) }
            .getOrElse {
                Timber.tag(TAG).w(it, "canvas index unreadable; starting a fresh one")
                emptyMap()
            }
    }

    private suspend fun updateIndex(videoId: String, transform: (CanvasCacheEntry) -> CanvasCacheEntry) {
        val updated = readIndex().toMutableMap()
        updated[videoId] = transform(updated[videoId] ?: CanvasCacheEntry())
        context.safeDataStoreEdit { it[SpotifyCanvasCacheKey] = JSON.encodeToString(updated) }
    }

    private suspend fun applyOutcome(
        videoId: String,
        outcome: Outcome,
    ) {
        val kind = outcome.kind
        val previous = readIndex()[videoId] ?: CanvasCacheEntry()
        var decision = decideCacheUpdate(kind, previous.noCanvasAttempts)
        // Anonymous-path failures cache nothing (same as any transport failure) but also
        // must not advance the notification counter - see Outcome.Failure.
        val failure = outcome as? Outcome.Failure
        if (failure != null && !failure.countsAsFailure) {
            decision = decision.copy(failuresDelta = 0)
        }

        when (kind) {
            OutcomeKind.SUCCESS -> {
                val result = (outcome as Outcome.Success).result
                updateIndex(videoId) {
                    CanvasCacheEntry(result.canvasUrl, result.canvasThumbUrl, result.isVideo, decision.newAttempts)
                }
            }

            // A transport failure deliberately writes nothing about the track. See the policy.
            OutcomeKind.TRANSPORT_FAILURE -> Unit

            OutcomeKind.CLEAN_NEGATIVE -> {
                val attempts = decision.newAttempts
                Timber.tag(TAG).d(
                    "clean negative $attempts/$NEGATIVE_CACHE_THRESHOLD for $videoId" +
                        if (decision.confirmedNoCanvas) " - now cached as no-canvas" else "",
                )
                updateIndex(videoId) { it.copy(noCanvasAttempts = attempts) }
            }
        }

        if (decision.failuresDelta > 0) {
            val failures = (context.dataStore.data.first()[SpotifyCanvasFailureCountKey] ?: 0) + decision.failuresDelta
            context.safeDataStoreEdit { it[SpotifyCanvasFailureCountKey] = failures }
            Timber.tag(TAG).w("consecutive Spotify failures: $failures/$SPOTIFY_CANVAS_FAILURE_LIMIT")
            if (failures == SPOTIFY_CANVAS_FAILURE_LIMIT) {
                // Exactly on the threshold, not `>=`: the counter is only ever incremented one
                // failure at a time and resets on the next successful answer, so `>=` would
                // re-notify on every further failure during a long outage. The spec's original
                // wording was "one toast", so the same has to be true here - see 14.1l.
                val cause = (outcome as? Outcome.Failure)?.cause ?: FailureCause.UNREACHABLE
                SpotifyCanvasFailureNotifier.notify(context, cause)
            }
        } else if (decision.resetFailures) {
            val failures = context.dataStore.data.first()[SpotifyCanvasFailureCountKey] ?: 0
            if (failures != 0) {
                context.safeDataStoreEdit { it[SpotifyCanvasFailureCountKey] = 0 }
                Timber.tag(TAG).d("consecutive Spotify failure counter reset to 0 by a normal answer for $videoId")
            }
        }
    }
}
