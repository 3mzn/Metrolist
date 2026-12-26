/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.music.constants.LyricsProviderOrderKey
import com.metrolist.music.constants.PreferWordSyncedLyricsKey
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.LyricsEntity
import com.metrolist.music.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import com.metrolist.music.db.entities.LyricsEntity.Companion.USER_PROVIDER
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.utils.NetworkConnectivityObserver
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.reportException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import javax.inject.Inject

private const val MAX_LYRICS_FETCH_MS = 25_000L
private const val PER_PROVIDER_TIMEOUT_MS = 8_000L
private const val PROVIDER_NONE = ""

// Upstream's negative-cache window: a song every source missed for the same
// lookup (title/artist/duration/album/providers/preference) is not re-asked
// for a week. Provider failures are never recorded as misses.
private const val NEGATIVE_CACHE_TTL_MS = 7 * 24 * 60 * 60_000L

/**
 * Fetches and caches the one lyrics row for a song, following upstream
 * Metrolist's `LyricsRepository.getLyrics` shape:
 *
 * - The listener's own lyrics win outright; protected rows (picked by hand,
 *   legacy-protected, carrying user lyrics) are never auto-replaced.
 * - Providers are asked **sequentially in the user's order**, stopping early
 *   once the preferred timing kind is held at a provider index no later
 *   source can beat. Each improvement is persisted immediately, so the
 *   player (which observes the row) shows the best answer so far.
 * - Which answer wins is [LyricsPriority] (the `preferWordSyncedLyrics`
 *   setting decides whether timing kind outranks provider order).
 * - A fully clean sweep of misses is cached as a miss row keyed by the
 *   lookup, expiring after [NEGATIVE_CACHE_TTL_MS]; failures cache nothing.
 */
class LyricsHelper
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val networkConnectivity: NetworkConnectivityObserver,
    private val database: MusicDatabase,
) {
    val preferred =
        context.dataStore.data
            .map { preferences ->
                resolveLyricsProviders(preferences)
            }.distinctUntilChanged()

    private var currentLyricsJob: Job? = null

    suspend fun getLyrics(mediaMetadata: MediaMetadata): LyricsWithProvider {
        currentLyricsJob?.cancel()

        val preferences = context.dataStore.data.first()
        val orderedProviders = resolveLyricsProviders(preferences)
        // SimpMusic's timings follow the video, so automatic lookup only asks it
        // for music videos (upstream rule); manual search still lists it.
        val enabledProviders =
            orderedProviders.filter {
                it.isEnabled(context) && (it.name != "SimpMusic" || mediaMetadata.isVideoSong)
            }
        val orderedNames = enabledProviders.map { it.name }
        val preferWordSynced = preferences[PreferWordSyncedLyricsKey] ?: true
        val preferredTiming =
            if (preferWordSynced) LyricsTimingKind.WORD_SYNCED else LyricsTimingKind.LINE_SYNCED

        val songId = mediaMetadata.id
        val existing = runCatching { database.lyricsOnce(songId) }.getOrNull()

        // The listener's own lyrics, and hand-picked/protected copies, always win.
        existing?.userLyrics?.takeIf { it.isNotBlank() }?.let { userText ->
            return LyricsWithProvider(userText, USER_PROVIDER)
        }
        if (existing != null && LyricsPriority.isProtected(existing)) {
            return LyricsWithProvider(LyricsPriority.displayText(existing), existing.provider)
        }

        val lookupKey = lyricsLookupKey(mediaMetadata, orderedNames, preferWordSynced)
        val now = System.currentTimeMillis()
        if (existing != null &&
            LyricsPriority.isMiss(existing) &&
            existing.missLookupKey == lookupKey &&
            (existing.missExpiresAt ?: 0L) > now
        ) {
            return LyricsWithProvider(LYRICS_NOT_FOUND, PROVIDER_NONE)
        }

        val cachedResult = existing?.takeIf(LyricsPriority::isSuccess)
        if (cachedResult != null &&
            LyricsPriority.providerIndex(cachedResult.provider, orderedNames) == 0 &&
            LyricsPriority.timingKind(cachedResult.lyrics) >= preferredTiming
        ) {
            return LyricsWithProvider(cachedResult.lyrics, cachedResult.provider)
        }

        // Offline (or nothing enabled): keep whatever is saved, cache no miss.
        val isNetworkAvailable =
            try {
                networkConnectivity.isCurrentlyConnected()
            } catch (e: Exception) {
                true
            }
        if (!isNetworkAvailable || enabledProviders.isEmpty()) {
            return cachedResult?.let { LyricsWithProvider(it.lyrics, it.provider) }
                ?: LyricsWithProvider(LYRICS_NOT_FOUND, PROVIDER_NONE)
        }

        var best: LyricsEntity? = cachedResult
        var bestTiming = cachedResult?.let { LyricsPriority.timingKind(it.lyrics) } ?: LyricsTimingKind.UNSYNCED
        var bestIndex = cachedResult?.let { LyricsPriority.providerIndex(it.provider, orderedNames) } ?: Int.MAX_VALUE
        var hadFailure = false

        val cleanedTitle = LyricsUtils.cleanTitleForSearch(mediaMetadata.title)
        val artist = mediaMetadata.artists.joinToString { it.name }
        Timber.tag("LyricsHelper").d("Sequential fetch for: $cleanedTitle by $artist")
        Timber.tag("LyricsHelper").d("Enabled providers in order: ${enabledProviders.joinToString { it.name }}")

        val completed =
            withTimeoutOrNull(MAX_LYRICS_FETCH_MS) {
                for ((index, provider) in enabledProviders.withIndex()) {
                    if (best != null && bestTiming >= preferredTiming && index >= bestIndex) break

                    val fetched =
                        fetchOne(
                            provider = provider,
                            title = cleanedTitle,
                            artist = artist,
                            mediaMetadata = mediaMetadata,
                        )
                    when (fetched) {
                        is ProviderFetch.Success -> {
                            val candidate = LyricsEntity(songId, fetched.text, provider.name)
                            val candidateTiming = candidateTiming(candidate)
                            val synced = candidateTiming != LyricsTimingKind.UNSYNCED
                            val bestSynced = bestTiming != LyricsTimingKind.UNSYNCED
                            val better =
                                best == null ||
                                    if (preferWordSynced && candidateTiming != bestTiming) {
                                        candidateTiming > bestTiming
                                    } else {
                                        (synced && !bestSynced) ||
                                            (
                                                synced == bestSynced &&
                                                    (
                                                        index < bestIndex ||
                                                            (index == bestIndex && candidateTiming > bestTiming)
                                                        )
                                                )
                                    }
                            if (better) {
                                best = candidate
                                bestTiming = candidateTiming
                                bestIndex = index
                                persistBest(candidate, existing)
                            }
                        }

                        ProviderFetch.CleanMiss -> Unit
                        ProviderFetch.Failed -> hadFailure = true
                    }

                    if (best != null && bestTiming >= preferredTiming && index >= bestIndex) break
                }
                true
            }

        val finalBest = best
        if (finalBest == null) {
            // Cache the miss only when the lookup actually completed: a timeout
            // or a provider failure proves nothing about the song.
            if (completed == true && !hadFailure) {
                persistMiss(songId, existing, lookupKey)
            }
            Timber.tag("LyricsHelper").w("No lyrics found after checking all providers")
            return LyricsWithProvider(LYRICS_NOT_FOUND, PROVIDER_NONE)
        }

        Timber.tag("LyricsHelper").i(
            "Got lyrics from ${finalBest.provider} (timing ${LyricsPriority.timingKind(finalBest.lyrics)})",
        )
        return LyricsWithProvider(finalBest.lyrics, finalBest.provider)
    }

    private fun candidateTiming(candidate: LyricsEntity): LyricsTimingKind =
        LyricsPriority.timingKind(candidate.lyrics)

    private sealed interface ProviderFetch {
        data class Success(val text: String) : ProviderFetch

        data object CleanMiss : ProviderFetch

        data object Failed : ProviderFetch
    }

    /** One provider attempt, capped. A clean "no lyrics" stays distinct from a failure. */
    private suspend fun fetchOne(
        provider: LyricsProvider,
        title: String,
        artist: String,
        mediaMetadata: MediaMetadata,
    ): ProviderFetch {
        val result =
            try {
                withTimeoutOrNull(PER_PROVIDER_TIMEOUT_MS) {
                    provider.getLyrics(
                        context,
                        mediaMetadata.id,
                        title,
                        artist,
                        mediaMetadata.duration,
                        mediaMetadata.album?.title,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag("LyricsHelper").w("${provider.name} threw: ${e.message}")
                null
            }
        val text = result?.getOrNull()
        return when {
            text != null -> {
                val filtered = LyricsUtils.filterLyricsCreditLines(text)
                if (LyricsPriority.isUsableLyrics(filtered)) {
                    ProviderFetch.Success(filtered)
                } else {
                    Timber.tag("LyricsHelper").w("${provider.name} returned unusable lyrics")
                    ProviderFetch.Failed
                }
            }

            result != null -> ProviderFetch.CleanMiss
            else -> ProviderFetch.Failed
        }
    }

    /**
     * Saves the current best answer as THE row for the song. Translations saved
     * with the previous text survive only while the text itself is unchanged;
     * the per-song offset and any protected/user fields are always carried over.
     */
    private suspend fun persistBest(
        best: LyricsEntity,
        existing: LyricsEntity?,
    ) {
        runCatching {
            val unchanged = existing != null && existing.lyrics == best.lyrics && existing.provider == best.provider
            database.query {
                upsert(
                    LyricsEntity(
                        id = best.id,
                        lyrics = best.lyrics,
                        provider = best.provider,
                        translatedLyrics = if (unchanged) existing.translatedLyrics else "",
                        translationLanguage = if (unchanged) existing.translationLanguage else "",
                        translationMode = if (unchanged) existing.translationMode else "",
                        translationSourceHash = if (unchanged) existing.translationSourceHash else "",
                        translationConfigKey = if (unchanged) existing.translationConfigKey else "",
                        translationNotNeeded = if (unchanged) existing.translationNotNeeded else false,
                        offsetMs = existing?.offsetMs ?: 0,
                        isUserSelected = existing?.isUserSelected ?: false,
                        isLegacyProtected = existing?.isLegacyProtected ?: false,
                        userLyrics = existing?.userLyrics,
                        userLyricsDraft = existing?.userLyricsDraft,
                        stashedUserLyrics = existing?.stashedUserLyrics,
                        stashedUserLyricsDraft = existing?.stashedUserLyricsDraft,
                    ),
                )
            }
        }.onFailure { e ->
            Timber.tag("LyricsHelper").w(e, "Failed to store lyrics from ${best.provider}")
        }
    }

    private suspend fun persistMiss(
        songId: String,
        existing: LyricsEntity?,
        lookupKey: String,
    ) {
        runCatching {
            database.query {
                upsert(
                    LyricsEntity(
                        id = songId,
                        lyrics = LYRICS_NOT_FOUND,
                        provider = LYRICS_NOT_FOUND,
                        offsetMs = existing?.offsetMs ?: 0,
                        missLookupKey = lookupKey,
                        missExpiresAt = System.currentTimeMillis() + NEGATIVE_CACHE_TTL_MS,
                    ),
                )
            }
        }.onFailure { e ->
            Timber.tag("LyricsHelper").w(e, "Failed to store lyrics miss for $songId")
        }
    }

    private fun lyricsLookupKey(
        mediaMetadata: MediaMetadata,
        orderedNames: List<String>,
        preferWordSynced: Boolean,
    ): String =
        listOf(
            mediaMetadata.id,
            mediaMetadata.title,
            mediaMetadata.artists.joinToString { it.name },
            mediaMetadata.duration.toString(),
            mediaMetadata.album?.title.orEmpty(),
            orderedNames.joinToString(","),
            mediaMetadata.isVideoSong.toString(),
            preferWordSynced.toString(),
        ).joinToString("|")

    /**
     * Every enabled provider's candidates for the search dialog, delivered as
     * they arrive. Nothing is persisted here: picking a result is what saves
     * it (as a hand-picked, protected row - see LyricsMenu).
     */
    suspend fun getAllLyrics(
        mediaId: String,
        songTitle: String,
        songArtists: String,
        duration: Int,
        album: String? = null,
        callback: (LyricsResult) -> Unit,
    ) {
        currentLyricsJob?.cancel()

        val isNetworkAvailable =
            try {
                networkConnectivity.isCurrentlyConnected()
            } catch (e: Exception) {
                true
            }
        if (!isNetworkAvailable) return

        currentLyricsJob =
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                val cleanedTitle = LyricsUtils.cleanTitleForSearch(songTitle)
                val enabledProviders =
                    context.dataStore.data.first()
                        .let { preferences ->
                            resolveLyricsProviders(preferences).filter { it.isEnabled(context) }
                        }

                coroutineScope {
                    enabledProviders
                        .map { provider ->
                            async {
                                try {
                                    provider.getAllLyrics(context, mediaId, cleanedTitle, songArtists, duration, album) { text ->
                                        val filtered = LyricsUtils.filterLyricsCreditLines(text)
                                        if (filtered.isNotBlank()) {
                                            callback(LyricsResult(provider.name, filtered))
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    reportException(e)
                                }
                            }
                        }.awaitAll()
                }
            }

        currentLyricsJob?.join()
    }

    private fun resolveLyricsProviders(preferences: androidx.datastore.preferences.core.Preferences): List<LyricsProvider> =
        LyricsProviderRegistry.getOrderedProviders(preferences[LyricsProviderOrderKey].orEmpty())
}

data class LyricsResult(
    val providerName: String,
    val lyrics: String,
)

data class LyricsWithProvider(
    val lyrics: String,
    val provider: String,
)
