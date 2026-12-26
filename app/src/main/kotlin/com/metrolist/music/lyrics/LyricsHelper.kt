/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import android.content.Context
import android.util.LruCache
import com.metrolist.music.constants.LyricsProviderOrderKey
import com.metrolist.music.constants.lyricsChoiceKey
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.LyricsEntity
import com.metrolist.music.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.utils.NetworkConnectivityObserver
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.reportException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import javax.inject.Inject

private const val MAX_LYRICS_FETCH_MS = 25000L
private const val PER_PROVIDER_TIMEOUT_MS = 8000L
private const val PROVIDER_NONE = ""

// A source that answered "no lyrics" is not asked again for a day. Network failures
// (timeouts, thrown exceptions) are never recorded, so they retry next time.
private const val MISS_TTL_MS = 86_400_000L

// Sources that can return word-by-word timings (provider.name values). Asked first
// on the download path; see getLyrics(preferWordSources).
private val WORD_CAPABLE_PROVIDER_NAMES = setOf(
    "BetterLyrics",
    "Paxsenix",
    "LyricsPlus",
    "NetEase",
    "QQ Music",
    "Bini",
    "Kugou",
    "Unison",
    "Embedded",
)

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

    private val cache = LruCache<String, List<LyricsResult>>(MAX_CACHE_SIZE)
    private var currentLyricsJob: Job? = null

    /**
     * [preferWordSources] is the download path (Prism's `download()`): word-capable
     * sources are asked first, and the rest are only asked when no word-synced (or
     * even line-synced) answer came back — the copy saved for offline should be the
     * best-timed one available, even from a low-ranked source.
     */
    suspend fun getLyrics(
        mediaMetadata: MediaMetadata,
        preferWordSources: Boolean = false,
    ): LyricsWithProvider {
        currentLyricsJob?.cancel()

        val cached = cache.get(mediaMetadata.id)?.firstOrNull()
        if (cached != null) {
            return LyricsWithProvider(cached.lyrics, cached.providerName)
        }

        val preferences = context.dataStore.data.first()
        val orderedProviders = resolveLyricsProviders(preferences)
        val enabledProviders = orderedProviders.filter { it.isEnabled(context) }
        val orderedNames = enabledProviders.map { it.name }
        val chosen = preferences[lyricsChoiceKey(mediaMetadata.id)]

        // Per-source cache: the listener's picked copy wins outright, then the best
        // saved copy when nothing better can come (already word-synced, or offline).
        val rows = runCatching { database.lyricsRowsOnce(mediaMetadata.id) }.getOrDefault(emptyList())
        val rowsBySource = rows.associateBy { it.provider }

        chosen?.let { chosenName ->
            rowsBySource[chosenName]?.takeIf(LyricsSelection::isSuccess)?.let { row ->
                return LyricsWithProvider(row.lyrics, row.provider)
            }
        }
        val savedBest = LyricsSelection.pick(rows, null, orderedNames)?.takeIf(LyricsSelection::isSuccess)
        if (savedBest != null && LyricsUtils.getLyricsQuality(savedBest.lyrics) >= 3) {
            return LyricsWithProvider(savedBest.lyrics, savedBest.provider)
        }

        val isNetworkAvailable = try {
            networkConnectivity.isCurrentlyConnected()
        } catch (e: Exception) {
            true
        }
        if (!isNetworkAvailable) {
            return savedBest?.let { LyricsWithProvider(it.lyrics, it.provider) }
                ?: LyricsWithProvider(LYRICS_NOT_FOUND, PROVIDER_NONE)
        }

        val now = System.currentTimeMillis()
        val toFetch = enabledProviders.filter { provider ->
            val row = rowsBySource[provider.name]
            !(row != null && LyricsSelection.isMiss(row) && row.fetchedAt > 0 && now - row.fetchedAt < MISS_TTL_MS)
        }
        if (toFetch.isEmpty()) {
            return savedBest?.let { LyricsWithProvider(it.lyrics, it.provider) }
                ?: LyricsWithProvider(LYRICS_NOT_FOUND, PROVIDER_NONE)
        }

        val result = withTimeoutOrNull(MAX_LYRICS_FETCH_MS) {
            val cleanedTitle = LyricsUtils.cleanTitleForSearch(mediaMetadata.title)

            Timber.tag("LyricsHelper").d("Starting parallel fetch for: $cleanedTitle by ${mediaMetadata.artists.joinToString { it.name }}")
            Timber.tag("LyricsHelper").d("Enabled providers in order: ${toFetch.joinToString { it.name }}")

            // Ask sources in parallel (each still capped per-provider) and take the best
            // answer by the shared selection rules: the user's provider order first,
            // quality only as a tiebreak (LyricsSelection). Every answer (and every
            // clean miss) is cached per
            // source, so later plays prefer the saved copies above. On the download
            // path the word-capable sources go first and the rest are only asked when
            // they produced nothing line-synced or better.
            suspend fun fetchProviders(
                indexed: List<Pair<Int, LyricsProvider>>,
            ): List<Triple<Int, String, String>> = coroutineScope {
                indexed.map { (index, provider) ->
                    async {
                        val providerResult = try {
                            withTimeoutOrNull(PER_PROVIDER_TIMEOUT_MS) {
                                provider.getLyrics(
                                    context,
                                    mediaMetadata.id,
                                    cleanedTitle,
                                    mediaMetadata.artists.joinToString { it.name },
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
                        val nowMs = System.currentTimeMillis()
                        val lyrics = providerResult?.getOrNull()
                        if (lyrics != null) {
                            val filtered = LyricsUtils.filterLyricsCreditLines(lyrics)
                            persistRow(rowsBySource[provider.name], mediaMetadata.id, filtered, provider.name, nowMs)
                            Triple(index, provider.name, filtered)
                        } else {
                            // A clean "no lyrics" from the provider is a miss worth caching;
                            // timeouts/exceptions (null result) are not recorded as one.
                            if (providerResult != null) {
                                persistRow(rowsBySource[provider.name], mediaMetadata.id, LYRICS_NOT_FOUND, provider.name, nowMs)
                            }
                            val errorMsg = providerResult?.exceptionOrNull()?.message ?: "timeout or exception"
                            Timber.tag("LyricsHelper").w("${provider.name} failed: $errorMsg")
                            null
                        }
                    }
                }.awaitAll()
            }.filterNotNull()

            fun qualityOf(text: String) = LyricsUtils.getLyricsQuality(text)

            val indexedToFetch = toFetch.mapIndexed { index, provider -> index to provider }
            val fresh = if (!preferWordSources) {
                fetchProviders(indexedToFetch)
            } else {
                val (wordProviders, otherProviders) = indexedToFetch.partition { it.second.name in WORD_CAPABLE_PROVIDER_NAMES }
                val wordFresh = fetchProviders(wordProviders)
                val savedQuality = savedBest?.let { qualityOf(it.lyrics) } ?: 0
                if (wordFresh.any { qualityOf(it.third) >= 2 } || savedQuality >= 2) {
                    // Line-synced or better already in hand: the remaining sources can
                    // only match it, never beat it. Save the requests (Prism download()).
                    wordFresh
                } else {
                    wordFresh + fetchProviders(otherProviders)
                }
            }

            // Pool fresh answers with the best saved copy and let the shared selection
            // rules decide (chosen source first, then provider order, then quality).
            val pool = fresh.map { (_, name, text) ->
                LyricsEntity(mediaMetadata.id, text, name, fetchedAt = now)
            } + listOfNotNull(savedBest)
            val picked = LyricsSelection.pick(pool, chosen, orderedNames)
            if (picked != null && LyricsSelection.isSuccess(picked)) {
                Timber.tag("LyricsHelper").i("Got lyrics from ${picked.provider} (quality ${LyricsUtils.getLyricsQuality(picked.lyrics)})")
                LyricsWithProvider(picked.lyrics, picked.provider)
            } else {
                Timber.tag("LyricsHelper").w("No lyrics found after checking all providers")
                LyricsWithProvider(LYRICS_NOT_FOUND, PROVIDER_NONE)
            }
        }

        return result ?: LyricsWithProvider(LYRICS_NOT_FOUND, PROVIDER_NONE)
    }

    suspend fun getAllLyrics(
        mediaId: String,
        songTitle: String,
        songArtists: String,
        duration: Int,
        album: String? = null,
        callback: (LyricsResult) -> Unit,
    ) {
        currentLyricsJob?.cancel()

        val cacheKey = "$songArtists-$songTitle".replace(" ", "")
        cache.get(cacheKey)?.let { results ->
            results.forEach { callback(it) }
            return
        }

        val isNetworkAvailable = try {
            networkConnectivity.isCurrentlyConnected()
        } catch (e: Exception) {
            true
        }

        if (!isNetworkAvailable) return

        val allResult = mutableListOf<LyricsResult>()
        currentLyricsJob = CoroutineScope(SupervisorJob()).launch {
            val cleanedTitle = LyricsUtils.cleanTitleForSearch(songTitle)
            val allProviders = context.dataStore.data
                .map { preferences -> resolveLyricsProviders(preferences) }
                .first()
            val enabledProviders = allProviders.filter { it.isEnabled(context) }

            // Rows already on the phone, so a re-fetched text that is unchanged keeps
            // the translation saved with it (see persistRow).
            val existingRows = runCatching { database.lyricsRowsOnce(mediaId) }
                .getOrDefault(emptyList()).associateBy { it.provider }

            val otherProviders = enabledProviders.filter { it.name != "LyricsPlus" }
            val lyricsPlusProvider = enabledProviders.find { it.name == "LyricsPlus" }

            val callbackMutex = Any()

            // Provider callbacks are plain (non-suspend) lambdas, so persistence runs
            // on its own IO scope instead of blocking delivery to the picker.
            fun deliver(providerName: String, lyrics: String) {
                val filteredLyrics = LyricsUtils.filterLyricsCreditLines(lyrics)
                val result = LyricsResult(providerName, filteredLyrics)
                synchronized(callbackMutex) {
                    allResult += result
                }
                CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
                    persistRow(existingRows[providerName], mediaId, filteredLyrics, providerName, System.currentTimeMillis())
                }
                callback(result)
            }

            val otherJobs = otherProviders.map { provider ->
                launch {
                    try {
                        provider.getAllLyrics(context, mediaId, cleanedTitle, songArtists, duration, album) { lyrics ->
                            deliver(provider.name, lyrics)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reportException(e)
                    }
                }
            }
            otherJobs.forEach { it.join() }

            val otherLyricsCount = allResult.count { it.providerName != "LyricsPlus" }
            if (lyricsPlusProvider != null && otherLyricsCount <= 2) {
                launch {
                    try {
                        lyricsPlusProvider.getAllLyrics(context, mediaId, cleanedTitle, songArtists, duration, album) { lyrics ->
                            deliver(lyricsPlusProvider.name, lyrics)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reportException(e)
                    }
                }.join()
            }

            cache.put(cacheKey, allResult)
        }

        currentLyricsJob?.join()
    }

    /**
     * Stores one source's answer. A failed write never breaks fetching. Translations
     * saved with the previous text are kept only while the text itself is unchanged.
     */
    private suspend fun persistRow(
        existing: LyricsEntity?,
        songId: String,
        lyrics: String,
        providerName: String,
        fetchedAt: Long,
    ) {
        runCatching {
            val unchanged = existing != null && existing.lyrics == lyrics
            database.query {
                upsert(
                    LyricsEntity(
                        id = songId,
                        lyrics = lyrics,
                        provider = providerName,
                        translatedLyrics = if (unchanged) existing.translatedLyrics else "",
                        translationLanguage = if (unchanged) existing.translationLanguage else "",
                        translationMode = if (unchanged) existing.translationMode else "",
                        fetchedAt = fetchedAt,
                    )
                )
            }
        }.onFailure { e ->
            Timber.tag("LyricsHelper").w(e, "Failed to store lyrics from $providerName")
        }
    }

    private fun resolveLyricsProviders(preferences: androidx.datastore.preferences.core.Preferences): List<LyricsProvider> {
        val providerOrder = preferences[LyricsProviderOrderKey].orEmpty()
        if (providerOrder.isNotBlank()) {
            return LyricsProviderRegistry.getOrderedProviders(providerOrder)
        }

        return LyricsProviderRegistry.getDefaultProviderOrder()
            .mapNotNull { LyricsProviderRegistry.getProviderByName(it) }
    }

    companion object {
        private const val MAX_CACHE_SIZE = 3
    }
}

data class LyricsResult(
    val providerName: String,
    val lyrics: String,
)

data class LyricsWithProvider(
    val lyrics: String,
    val provider: String,
)
