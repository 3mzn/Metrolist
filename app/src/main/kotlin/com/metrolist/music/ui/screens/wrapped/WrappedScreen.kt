@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.music.ui.screens.wrapped

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.lastfm.LastFM
import com.metrolist.lastfm.models.LastFmListen
import com.metrolist.music.R
import com.metrolist.music.db.HistorySyncOutcome
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.HistoryStatGroup
import com.metrolist.music.db.refreshYouTubeHistory
import com.metrolist.music.utils.reportException
import com.metrolist.music.utils.safeDataStoreEdit
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

internal enum class WrappedChapter {
    COVER,
    TIME,
    HOURS,
    TRACKS,
    STREAK,
    ARTISTS,
    MIX,
    DAY,
    ALBUMS,
    LISTENING_AGE,
    SUMMARY,
}

private data class ListeningAgeData(
    val age: Int,
    val averageYear: Int,
    val decade: Int,
)

private fun Int?.validReleaseYear(maxYear: Int): Int? = this?.takeIf { it in 1920..maxYear }

private fun isFetchableAlbumId(albumId: String): Boolean =
    albumId.isAlbumBrowseId() || albumId.startsWith("FEmusic_library_privately_owned_release")

private fun accumulateListeningAge(
    entries: List<Pair<Int?, Double>>,
    minCount: Int,
    wrappedYear: Int,
): ListeningAgeData? {
    var weightedYearSum = 0.0
    var totalWeight = 0.0
    var validCount = 0
    val decadeWeights = LinkedHashMap<Int, Double>()
    for ((year, weight) in entries) {
        val validYear = year.validReleaseYear(wrappedYear) ?: continue
        if (weight <= 0.0) continue
        weightedYearSum += validYear * weight
        totalWeight += weight
        val decade = (validYear / 10) * 10
        decadeWeights[decade] = (decadeWeights[decade] ?: 0.0) + weight
        validCount++
    }
    if (validCount < minCount || totalWeight <= 0.0) return null
    val averageYear = (weightedYearSum / totalWeight).roundToInt().coerceIn(1920, wrappedYear)
    val dominantDecade = decadeWeights.maxByOrNull { it.value }?.key ?: (averageYear / 10) * 10
    val age = (wrappedYear - averageYear + 18).coerceIn(13, 99)
    return ListeningAgeData(
        age = age,
        averageYear = averageYear,
        decade = dominantDecade,
    )
}

private fun listeningAgeWeight(
    playTimeMs: Long,
    playCount: Int,
): Double = (if (playTimeMs > 0L) playTimeMs else playCount.toLong() * 60_000L).toDouble()

private fun computeListeningAge(
    songs: List<HistoryStatGroup>,
    albums: List<HistoryAlbumStatistic>,
    songYears: Map<String, Int>,
    albumYears: Map<String, Int>,
    songAlbumIds: Map<String, String>,
    wrappedYear: Int,
): ListeningAgeData? {
    val songEntries =
        songs.map { song ->
            val albumId = song.albumId ?: songAlbumIds[song.songId]
            val year = songYears[song.songId] ?: albumId?.let { albumYears[it] }
            year to listeningAgeWeight(song.playTimeMs, song.playCount)
        }
    return accumulateListeningAge(songEntries, minCount = 3, wrappedYear = wrappedYear)
        ?: accumulateListeningAge(
            albums.map { album ->
                val year = album.id?.let { albumYears[it] }
                year to listeningAgeWeight(album.playTimeMs, album.playCount)
            },
            minCount = 2,
            wrappedYear = wrappedYear,
        )
}

private fun StatisticsDateRange.wrappedHistoryBounds(): Pair<LocalDateTime, LocalDateTime> {
    val (since, until) = epochRange()
    val zone = ZoneId.systemDefault()
    val untilLocal = Instant.ofEpochMilli(minOf(until, System.currentTimeMillis())).atZone(zone).toLocalDateTime()
    return Instant.ofEpochMilli(since).atZone(zone).toLocalDateTime() to untilLocal
}

@Composable
internal fun WrappedScreenImpl(
    database: MusicDatabase,
    uriResolver: WrappedAudioService,
    createPlayer: () -> WrappedAudioService,
    mainPlayer: () -> androidx.media3.common.Player?,
    mainIsPlaying: kotlinx.coroutines.flow.StateFlow<Boolean>,
    lastFmUser: String?,
    syncEnabled: Boolean,
    excludeVideos: Boolean,
    homeCardPending: Boolean,
    onBack: () -> Unit,
    onExport: suspend (ImageBitmap) -> Boolean,
    exportLabel: String,
    bottomContentPadding: Dp = 0.dp,
    // Changing this reloads the data and keeps the chapter and soundtrack state.
    refreshKey: Int = 0,
    onHomeCardRetired: (message: String) -> Unit = {},
) {
    val today = LocalDate.now()
    val range =
        remember(today) {
            val end = if (today.dayOfYear == 1) today.minusDays(1) else today
            StatisticsDateRange(LocalDate.of(end.year, 1, 1), end)
        }
    var snapshot by remember(database, range, lastFmUser) { mutableStateOf<WrappedSnapshot?>(null) }
    var loadFailed by remember(database, range, lastFmUser) { mutableStateOf(false) }
    var syncFailed by remember(database, range) { mutableStateOf(false) }
    var syncPending by remember(database, range) { mutableStateOf(true) }
    var syncRevision by remember(database, range) { mutableIntStateOf(0) }
    var appliedSyncRevision by remember(database, range, lastFmUser) { mutableIntStateOf(-1) }
    var loading by remember(database, range, lastFmUser) { mutableStateOf(true) }
    var lastFm by remember(range, lastFmUser) { mutableStateOf<List<LastFmListen>>(emptyList()) }
    var appliedLastFm by remember(database, range, lastFmUser) { mutableStateOf<List<LastFmListen>?>(null) }
    var lastFmLoading by remember(range, lastFmUser) { mutableStateOf(lastFmUser != null) }
    var lastFmFailed by remember(range, lastFmUser) { mutableStateOf(false) }
    var lastFmLoaded by remember(range, lastFmUser) { mutableStateOf(false) }
    LaunchedEffect(range, lastFmUser, refreshKey) {
        if (lastFmUser.isNullOrBlank()) return@LaunchedEffect
        lastFmLoading = true
        lastFmFailed = false
        try {
            val (since, until) = range.wrappedHistoryBounds()
            val zone = ZoneId.systemDefault()
            lastFm =
                withTimeout(1_800_000) {
                    LastFM.getListeningHistory(
                        lastFmUser,
                        since.atZone(zone).toInstant().toEpochMilli(),
                        until.atZone(zone).toInstant().toEpochMilli(),
                    ).getOrThrow()
                }
            lastFmLoaded = true
        } catch (_: TimeoutCancellationException) {
            lastFmFailed = true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            lastFmFailed = true
        } finally {
            // A cancelled run was replaced, and the new run owns the flag.
            if (currentCoroutineContext().isActive) lastFmLoading = false
        }
    }
    LaunchedEffect(database, range, lastFm, lastFmUser, syncRevision, refreshKey) {
        database.historyChanges().collectLatest {
            try {
                loadFailed = false
                val (since, until) = range.wrappedHistoryBounds()
                val listens = lastFm
                val revision = syncRevision
                snapshot = database.wrappedSnapshot(since, until, excludeVideos, listens)
                appliedLastFm = listens
                appliedSyncRevision = revision
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportException(error)
                loadFailed = true
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(database, range, refreshKey) {
        syncPending = true
        syncFailed = false
        try {
            val outcome = withTimeout(30_000) { database.refreshYouTubeHistory(syncEnabled) }
            syncFailed = outcome == HistorySyncOutcome.FAILED
            if (outcome == HistorySyncOutcome.UPDATED) syncRevision++
        } catch (_: TimeoutCancellationException) {
            syncFailed = true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            syncFailed = true
        } finally {
            if (currentCoroutineContext().isActive) syncPending = false
        }
    }
    BackHandler { onBack() }
    MaterialTheme(motionScheme = MotionScheme.expressive(), typography = wrappedTypography()) {
        val title = stringResource(R.string.wrapped)
        Surface(Modifier.fillMaxSize().semantics { paneTitle = title }) {
            val result = snapshot
            // A failed refresh keeps the loaded report; its share note names the failure.
            if (result == null || result.totals.playCount == 0) {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                    IconButton(onClick = onBack, modifier = Modifier.padding(8.dp)) {
                        Icon(painterResource(R.drawable.arrow_back), stringResource(R.string.back))
                    }
                    when {
                        // Either refresh may still supply plays absent from the current snapshot.
                        (loading && result == null) ||
                            (
                                !loadFailed && (
                                    syncPending || appliedSyncRevision != syncRevision ||
                                        lastFmLoading || (lastFmLoaded && appliedLastFm !== lastFm)
                                )
                            ) -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ContainedLoadingIndicator() }
                        }

                        loadFailed -> {
                            WrappedMessage(stringResource(R.string.statistics_load_failed))
                        }

                        else -> {
                            WrappedMessage(
                                listOfNotNull(
                                    stringResource(R.string.wrapped_empty),
                                    stringResource(R.string.wrapped_sync_failed).takeIf { syncFailed },
                                    stringResource(R.string.wrapped_lastfm_failed).takeIf { lastFmFailed },
                                ).joinToString("\n\n"),
                            )
                        }
                    }
                }
            } else {
                WrappedReport(
                    result,
                    database,
                    range,
                    uriResolver,
                    createPlayer,
                    mainPlayer,
                    mainIsPlaying,
                    homeCardPending,
                    onExport,
                    exportLabel,
                    bottomContentPadding,
                    onBack,
                    listOfNotNull(
                        stringResource(R.string.wrapped_share_history_note),
                        stringResource(R.string.statistics_load_failed).takeIf { loadFailed },
                        stringResource(R.string.wrapped_share_sync_failed).takeIf { syncFailed },
                        when {
                            lastFmLoading || (lastFmLoaded && appliedLastFm !== lastFm) -> {
                                stringResource(
                                    R.string.wrapped_share_lastfm_loading,
                                )
                            }

                            lastFmFailed -> {
                                stringResource(R.string.wrapped_share_lastfm_failed)
                            }

                            lastFmLoaded -> {
                                stringResource(R.string.wrapped_share_lastfm_included)
                            }

                            else -> {
                                null
                            }
                        },
                    ).joinToString("\n"),
                    onHomeCardRetired,
                )
            }
        }
    }
}

/**
 * Fork entry point for the "wrapped" route (upstream AndroidWrappedScreen equivalent):
 * wires the database, main player (for the soundtrack), preferences, immersive bars,
 * and the share-sheet export.
 */
@Composable
fun WrappedScreen(onBack: () -> Unit = {}) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val database = com.metrolist.music.LocalDatabase.current
    val playerConnection = com.metrolist.music.LocalPlayerConnection.current ?: return
    val view = androidx.compose.ui.platform.LocalView.current
    val scope = rememberCoroutineScope()
    val audioService = remember { WrappedAudioService(context.applicationContext) }

    DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        val controller = window?.let { androidx.core.view.WindowInsetsControllerCompat(it, view) }
        controller?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            controller?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }

    val (lastFmUsername) = com.metrolist.music.utils.rememberPreference(
        com.metrolist.music.constants.LastFMUsernameKey,
        "",
    )
    val (lastFmSession) = com.metrolist.music.utils.rememberPreference(
        com.metrolist.music.constants.LastFMSessionKey,
        "",
    )
    val (ytmSync) = com.metrolist.music.utils.rememberPreference(
        com.metrolist.music.constants.YtmSyncKey,
        true,
    )
    val (pauseListenHistory) = com.metrolist.music.utils.rememberPreference(
        com.metrolist.music.constants.PauseListenHistoryKey,
        false,
    )
    val (hideVideos) = com.metrolist.music.utils.rememberPreference(
        com.metrolist.music.constants.HideVideoSongsKey,
        false,
    )
    val (dismissedYear) = com.metrolist.music.utils.rememberPreference(
        com.metrolist.music.constants.WrappedCardDismissedYearKey,
        -1,
    )

    val today = LocalDate.now()
    val homeCardPending = today.month == java.time.Month.DECEMBER && today.dayOfMonth >= 3 && dismissedYear != today.year
    val shareLabel = stringResource(R.string.share)
    val lastFmUser =
        lastFmUsername.takeIf {
            it.isNotBlank() && lastFmSession.isNotBlank()
        }

    WrappedScreenImpl(
        database = database,
        uriResolver = audioService,
        createPlayer = { WrappedAudioService(context.applicationContext) },
        mainPlayer = { playerConnection.player },
        mainIsPlaying = playerConnection.isPlaying,
        lastFmUser = lastFmUser,
        syncEnabled = ytmSync && !pauseListenHistory,
        excludeVideos = hideVideos,
        homeCardPending = homeCardPending,
        onBack = onBack,
        onExport = { image -> shareImage(context, image, shareLabel) },
        exportLabel = shareLabel,
        onHomeCardRetired = { message ->
            scope.launch {
                context.safeDataStoreEdit { prefs ->
                    prefs[com.metrolist.music.constants.WrappedCardDismissedYearKey] = today.year
                }
            }
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
        },
    )
}

private const val WRAPPED_CHAPTER_MILLIS = 10_000

/** Height available to each chapter's artwork stage, sized so the headline and stats stay on screen. */
private val LocalWrappedStage = staticCompositionLocalOf { 340.dp }

@Composable
private fun WrappedMessage(message: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(message, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun WrappedReport(
    snapshot: WrappedSnapshot,
    database: MusicDatabase,
    range: StatisticsDateRange,
    uriResolver: WrappedAudioService,
    createPlayer: () -> WrappedAudioService,
    mainPlayer: () -> androidx.media3.common.Player?,
    mainIsPlaying: kotlinx.coroutines.flow.StateFlow<Boolean>,
    homeCardPending: Boolean,
    onExport: suspend (ImageBitmap) -> Boolean,
    exportLabel: String,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    shareFooter: String,
    onHomeCardRetired: (message: String) -> Unit,
) {
    val formatter = rememberStatisticsFormatter()
    val state =
        StatisticsUiState(
            period = StatisticsPeriod.YEAR,
            mode = StatisticsPeriodMode.CALENDAR,
            dateRange = range,
            totalPlays = snapshot.totals.playCount,
            totalTimeMs = snapshot.totals.playTimeMs,
            artistCount = snapshot.artists.size,
            albumCount = snapshot.albums.size,
            tracks =
                snapshot.songs.map {
                    StatisticsItem(it.songId, it.title, statisticsPlayCountDuration(it.playCount, it.playTimeMs), it.thumbnailUrl)
                },
            artists =
                snapshot.artists.map {
                    StatisticsItem(
                        it.id ?: it.name,
                        it.name,
                        statisticsPlayCountDuration(it.playCount, it.playTimeMs),
                        it.thumbnailUrl,
                        circularArtwork = true,
                    )
                },
            albums =
                snapshot.albums.map {
                    StatisticsItem(it.id ?: it.name, it.name, statisticsPlayCountDuration(it.playCount, it.playTimeMs), it.thumbnailUrl)
                },
        )
    val youtubeSession = YouTube.cookie
    var songYears by remember(database, range) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var albumYears by remember(database, range) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var songAlbumIds by remember(database, range) { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(database, snapshot.songs, snapshot.albums, youtubeSession) {
        if (snapshot.songs.isEmpty() && snapshot.albums.isEmpty()) {
            songYears = emptyMap()
            albumYears = emptyMap()
            songAlbumIds = emptyMap()
            return@LaunchedEffect
        }
        val resolvedSongs = LinkedHashMap<String, Int>()
        val resolvedAlbums = LinkedHashMap<String, Int>()
        val resolvedSongAlbums = LinkedHashMap<String, String>()
        val missingAlbumIds = LinkedHashSet<String>()

        val wrappedYear = range.start.year
        val localSongs =
            try {
                snapshot.songs
                    .map { it.songId }
                    .chunked(500)
                    .flatMap { database.getSongsByIds(it) }
                    .associateBy { it.id }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyMap()
            }

        for (song in localSongs.values) {
            val album = song.album ?: continue
            album.year.validReleaseYear(wrappedYear)?.let { resolvedAlbums[album.id] = it }
        }

        val candidateAlbumIds = LinkedHashSet<String>()
        val fallbackAlbumIds = LinkedHashSet<String>()
        for (entry in snapshot.songs) {
            val song = localSongs[entry.songId]
            val year = song?.song?.year.validReleaseYear(wrappedYear) ?: song?.album?.year.validReleaseYear(wrappedYear)
            if (year != null) {
                resolvedSongs[entry.songId] = year
            } else {
                val preferredAlbumId = entry.albumId ?: song?.album?.id
                val albumId = preferredAlbumId ?: song?.song?.albumId
                if (!albumId.isNullOrBlank()) {
                    resolvedSongAlbums[entry.songId] = albumId
                    if (albumId !in resolvedAlbums) {
                        if (preferredAlbumId != null) candidateAlbumIds.add(albumId) else fallbackAlbumIds.add(albumId)
                    }
                }
            }
        }
        for (album in snapshot.albums) {
            val albumId = album.id?.takeIf { it.isNotBlank() } ?: continue
            if (albumId !in resolvedAlbums) candidateAlbumIds.add(albumId)
        }
        candidateAlbumIds.addAll(fallbackAlbumIds)

        if (candidateAlbumIds.isNotEmpty()) {
            val fetchedLocalAlbums =
                try {
                    candidateAlbumIds
                        .chunked(500)
                        .flatMap { database.albumEntitiesByIds(it) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            for (album in fetchedLocalAlbums) {
                album.year.validReleaseYear(wrappedYear)?.let { resolvedAlbums[album.id] = it }
            }
            for (albumId in candidateAlbumIds) {
                if (albumId !in resolvedAlbums && isFetchableAlbumId(albumId)) {
                    missingAlbumIds.add(albumId)
                }
            }
        }

        for ((songId, albumId) in resolvedSongAlbums) {
            if (songId !in resolvedSongs) {
                resolvedAlbums[albumId]?.let { resolvedSongs[songId] = it }
            }
        }
        songYears = resolvedSongs.toMap()
        albumYears = resolvedAlbums.toMap()
        songAlbumIds = resolvedSongAlbums.toMap()

        val toFetch = missingAlbumIds.filter { it !in resolvedAlbums }.take(15)
        if (toFetch.isNotEmpty()) {
            withTimeoutOrNull(10_000L) {
                coroutineScope {
                    val fetched =
                        toFetch
                            .map { albumId ->
                                async {
                                    val year =
                                        try {
                                            withTimeoutOrNull(4_000L) {
                                                fetchAlbumYear(albumId)
                                                    .validReleaseYear(wrappedYear)
                                            }
                                        } catch (_: CancellationException) {
                                            currentCoroutineContext().ensureActive()
                                            null
                                        } catch (_: Exception) {
                                            null
                                        }
                                    if (year != null) albumId to year else null
                                }
                            }.awaitAll()
                            .filterNotNull()
                    for ((id, year) in fetched) {
                        resolvedAlbums[id] = year
                    }
                }
            }
            for ((songId, albumId) in resolvedSongAlbums) {
                if (songId !in resolvedSongs) {
                    resolvedAlbums[albumId]?.let { resolvedSongs[songId] = it }
                }
            }
            songYears = resolvedSongs.toMap()
            albumYears = resolvedAlbums.toMap()
        }
    }
    val listeningAge =
        remember(snapshot.songs, snapshot.albums, songYears, albumYears, songAlbumIds, range.start.year) {
            computeListeningAge(snapshot.songs, snapshot.albums, songYears, albumYears, songAlbumIds, range.start.year)
        }
    val chapters =
        buildList {
            val played = snapshot.daily.any { it.playCount > 0 }
            add(WrappedChapter.COVER)
            if (state.totalTimeMs > 0) add(WrappedChapter.TIME)
            if (snapshot.hourly.any { it.playCount > 0 }) add(WrappedChapter.HOURS)
            if (state.tracks.isNotEmpty()) add(WrappedChapter.TRACKS)
            if (played) add(WrappedChapter.STREAK)
            if (state.artists.isNotEmpty()) add(WrappedChapter.ARTISTS)
            if (state.artists.size >= 4) add(WrappedChapter.MIX)
            if (played) add(WrappedChapter.DAY)
            if (state.albums.isNotEmpty()) add(WrappedChapter.ALBUMS)
            if (listeningAge != null) add(WrappedChapter.LISTENING_AGE)
            add(WrappedChapter.SUMMARY)
        }
    val pager = rememberPagerState { chapters.size }
    val chapterSongs = remember(snapshot, chapters) { wrappedChapterSongs(snapshot, chapters) }
    val soundtrack = rememberWrappedSoundtrack(uriResolver, createPlayer, mainPlayer, mainIsPlaying, chapterSongs, pager.settledPage, cycleExcerpts = false)
    var soundtrackStarted by rememberSaveable { mutableStateOf(false) }
    // The soundtrack starts by itself once, as soon as playback allows it; turning it off is respected.
    LaunchedEffect(soundtrack.available) {
        if (!soundtrackStarted && soundtrack.available) {
            soundtrackStarted = true
            soundtrack.toggle()
        }
    }
    val motionEnabled = wrappedMotionEnabled()
    var sharing by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.wrapped_year, range.start.year.toString())
    val dateLabel = statisticsDateRangeLabel(range)
    val measuredPlays = snapshot.songs.sumOf { it.measuredPlayCount }
    if (sharing) {
        StatisticsShareDialog(
            state = state,
            period = dateLabel,
            summary = "",
            exportLabel = exportLabel,
            onExport = onExport,
            onDismiss = { sharing = false },
            title = title,
            timeLabel = stringResource(R.string.wrapped_measured_time),
            imageColors = wrappedShareColors(),
            logo = painterResource(R.drawable.ic_logo_oval),
            footer = shareFooter,
        )
    }
    val scope = rememberCoroutineScope()
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()

    fun moveTo(page: Int) {
        val target = page.coerceIn(0, chapters.lastIndex)
        scope.launch {
            if (motionEnabled) pager.animateScrollToPage(target, animationSpec = spatialSpec) else pager.scrollToPage(target)
        }
    }
    val current = chapters[pager.currentPage.coerceIn(0, chapters.lastIndex)]
    val palette = wrappedPalette(current)
    val foreground = palette.ink
    WrappedStatusBarAppearance(palette.background.luminance() > 0.5f)
    val settledChapter = chapters.getOrNull(pager.settledPage)
    val retiredMessage = stringResource(R.string.wrapped_home_card_dismissed, range.start.year.toString())
    LaunchedEffect(settledChapter, chapters.lastIndex) {
        // Reaching the last chapter finishes Wrapped, so its December Home card has done its job.
        if (pager.settledPage == chapters.lastIndex && homeCardPending) {
            onHomeCardRetired(retiredMessage)
        }
    }
    var held by remember { mutableStateOf(false) }
    val scrolls = remember { WrappedChapter.entries.associateWith { ScrollState(0) } }
    val pageScroll = scrolls.getValue(chapters[pager.settledPage.coerceIn(0, chapters.lastIndex)])
    val scrolling by remember(pageScroll) { derivedStateOf { pageScroll.isScrollInProgress } }
    val reading by remember(pageScroll) { derivedStateOf { pageScroll.isScrollInProgress || pageScroll.value > 0 } }
    val progress = remember { Animatable(0f) }
    var progressChapter by remember { mutableStateOf<WrappedChapter?>(null) }
    LaunchedEffect(settledChapter, chapters.lastIndex, held && !scrolling, reading, pager.isScrollInProgress, motionEnabled) {
        if (progressChapter != settledChapter) {
            progressChapter = settledChapter
            progress.snapTo(0f)
        }
        // Chapters advance on their own like stories. Holding still pauses one; scrolling through it runs 4x slower.
        if (!motionEnabled || (held && !scrolling) || pager.isScrollInProgress) return@LaunchedEffect
        val remaining = ((1f - progress.value) * WRAPPED_CHAPTER_MILLIS * if (reading) 4 else 1).toInt()
        progress.animateTo(1f, tween(remaining, easing = LinearEasing))
        if (pager.settledPage < chapters.lastIndex) moveTo(pager.settledPage + 1)
    }
    val density = LocalDensity.current
    val topInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() } + bottomContentPadding
    CompositionLocalProvider(LocalContentColor provides foreground) {
        Box(Modifier.fillMaxSize()) {
            WrappedBackdrop(
                chapters,
                { pager.currentPage + pager.currentPageOffsetFraction },
                motionEnabled,
                Modifier.matchParentSize(),
            )
            HorizontalPager(
                state = pager,
                key = { chapters[it].name },
                flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = if (motionEnabled) spatialSpec else snap()),
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.Top,
            ) { page ->
                val scroll = scrolls.getValue(chapters[page])
                val direction = LocalLayoutDirection.current
                BoxWithConstraints(
                    Modifier.fillMaxSize().pointerInput(chapters.size, direction, scroll, pager, motionEnabled) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            held = true
                            try {
                                val scrollingAtDown = scroll.isScrollInProgress || pager.isScrollInProgress
                                // A press on artwork still holds the chapter until release; it just does not navigate.
                                val consumedAtDown = down.isConsumed
                                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                                if (consumedAtDown) return@awaitEachGesture
                                if (scrollingAtDown || scroll.isScrollInProgress || pager.isScrollInProgress) return@awaitEachGesture
                                if (up.id != down.id ||
                                    up.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                                ) {
                                    return@awaitEachGesture
                                }
                                if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                                // The leading 30% goes back: the left edge in LTR, the right edge in RTL.
                                val leading =
                                    if (direction == LayoutDirection.Ltr) {
                                        down.position.x < size.width * 0.3f
                                    } else {
                                        down.position.x > size.width * 0.7f
                                    }
                                val forward = !leading
                                val target = (pager.currentPage + if (forward) 1 else -1).coerceIn(0, chapters.lastIndex)
                                if (target != pager.currentPage) {
                                    up.consume()
                                    moveTo(target)
                                }
                            } finally {
                                held = false
                            }
                        }
                    },
                ) {
                    val stage = (maxHeight - topInset - bottomInset - 360.dp).coerceIn(220.dp, 440.dp)
                    val visible = abs(pager.currentPage + pager.currentPageOffsetFraction - page) < 1f
                    CompositionLocalProvider(LocalWrappedStage provides stage) {
                        WrappedChapterContent(
                            chapters[page],
                            state,
                            snapshot,
                            listeningAge,
                            title,
                            measuredPlays,
                            visible,
                            motionEnabled,
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(scroll)
                                .heightIn(min = maxHeight)
                                .padding(start = 24.dp, top = topInset + 72.dp, end = 24.dp, bottom = bottomInset + 32.dp),
                            { page - pager.currentPage - pager.currentPageOffsetFraction },
                        ) { sharing = true }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, top = topInset + 8.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(painterResource(R.drawable.arrow_back), stringResource(R.string.back))
                }
                WrappedChapterRail(chapters.size, pager.currentPage, { progress.value }, Modifier.weight(1f)) { moveTo(it) }
                WrappedSoundtrackButton(soundtrack, foreground, palette.background)
            }
        }
    }
}

/** Picks the song that belongs to each chapter, so the soundtrack plays what the chapter is about. */
private fun wrappedChapterSongs(
    snapshot: WrappedSnapshot,
    chapters: List<WrappedChapter>,
): List<SongItem> {
    val songs =
        snapshot.songs.take(500).map { group ->
            SongItem(
                id = group.songId,
                title = group.title,
                artists =
                    group.artists.split(", ").map { com.metrolist.innertube.models.Artist(name = it.trim(), id = null) }
                        .filter { it.name.isNotBlank() },
                album = group.albumId?.let { com.metrolist.innertube.models.Album(name = group.album ?: "", id = it) },
                duration = group.duration,
                thumbnail = group.thumbnailUrl ?: "",
            )
        }
    val top = snapshot.songs.firstNotNullOfOrNull { group -> songs.firstOrNull { it.id == group.songId } } ?: songs.firstOrNull()

    fun byArtist(artist: HistoryArtistStatistic?) =
        artist?.let { wanted ->
            songs.firstOrNull { song ->
                song.artists.any { if (wanted.id != null) it.id == wanted.id else it.name.equals(wanted.name, ignoreCase = true) }
            }
        }
    val album =
        snapshot.albums.firstOrNull()?.let { wanted ->
            songs.firstOrNull { song ->
                val album = song.album ?: return@firstOrNull false
                // An ID decides alone; a name only counts together with one of the album's artists.
                if (wanted.id != null) {
                    album.id == wanted.id
                } else {
                    album.name.equals(wanted.name, ignoreCase = true) &&
                        song.artists.any { artist -> wanted.artistNames.any { it.equals(artist.name, ignoreCase = true) } }
                }
            }
        }
    val others = songs.filter { it.id != top?.id }
    return chapters.mapNotNull { chapter ->
        when (chapter) {
            WrappedChapter.COVER -> others.getOrNull(0)
            WrappedChapter.TIME -> others.getOrNull(1)
            WrappedChapter.HOURS -> others.getOrNull(2)
            WrappedChapter.STREAK -> others.getOrNull(3)
            WrappedChapter.DAY -> others.getOrNull(4)
            WrappedChapter.TRACKS, WrappedChapter.SUMMARY -> top
            WrappedChapter.ARTISTS -> byArtist(snapshot.artists.firstOrNull())
            WrappedChapter.MIX -> byArtist(snapshot.artists.getOrNull(1))
            WrappedChapter.ALBUMS -> album
            WrappedChapter.LISTENING_AGE -> others.getOrNull(5)
        } ?: top
    }
}

@Composable
private fun WrappedSoundtrackButton(
    soundtrack: WrappedSoundtrack,
    foreground: Color,
    background: Color,
) {
    val label = stringResource(R.string.wrapped_soundtrack)
    FilledIconToggleButton(
        checked = soundtrack.enabled,
        onCheckedChange = { soundtrack.toggle() },
        enabled = soundtrack.enabled || (soundtrack.available && !soundtrack.loading),
        shapes = IconButtonDefaults.toggleableShapes(),
        colors =
            IconButtonDefaults.filledIconToggleButtonColors(
                containerColor = foreground.copy(alpha = 0.14f),
                contentColor = foreground,
                checkedContainerColor = foreground,
                checkedContentColor = background,
                disabledContainerColor = foreground.copy(alpha = 0.08f),
                disabledContentColor = foreground.copy(alpha = 0.38f),
            ),
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        if (soundtrack.enabled && soundtrack.loading) {
            LoadingIndicator(Modifier.size(28.dp), color = background)
        } else {
            Icon(
                if (soundtrack.enabled) painterResource(R.drawable.volume_up) else painterResource(R.drawable.volume_off),
                null,
            )
        }
    }
}

@Composable
private fun WrappedChapterRail(
    count: Int,
    current: Int,
    progress: () -> Float,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    val formatter = rememberStatisticsFormatter()
    val ink = LocalContentColor.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { index ->
            val label = stringResource(R.string.wrapped_chapter, formatter.number((index + 1).toLong()), formatter.number(count.toLong()))
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(onClickLabel = label) { onSelect(index) }
                    .semantics {
                        contentDescription = label
                        selected = index == current
                    }.drawBehind {
                        val height = 5.dp.toPx()
                        val top = (size.height - height) / 2f
                        val radius = CornerRadius(height / 2f)
                        drawRoundRect(ink.copy(alpha = 0.28f), Offset(0f, top), Size(size.width, height), radius)
                        val fill =
                            when {
                                index < current -> 1f
                                index == current -> progress().coerceIn(0f, 1f)
                                else -> 0f
                            }
                        val start = if (layoutDirection == LayoutDirection.Rtl) size.width * (1f - fill) else 0f
                        if (fill > 0f) drawRoundRect(ink, Offset(start, top), Size(size.width * fill, height), radius)
                    },
            )
        }
    }
}

@Composable
private fun WrappedChapterContent(
    chapter: WrappedChapter,
    state: StatisticsUiState,
    snapshot: WrappedSnapshot,
    listeningAge: ListeningAgeData?,
    title: String,
    measuredPlays: Int,
    visible: Boolean,
    motionEnabled: Boolean,
    modifier: Modifier = Modifier,
    spin: () -> Float = { 0f },
    onShare: () -> Unit,
) {
    val palette = wrappedPalette(chapter)
    CompositionLocalProvider(LocalContentColor provides palette.ink) {
        // Short chapters sit in the middle of the screen like a poster; long ones scroll from the top.
        Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
            when (chapter) {
                WrappedChapter.COVER -> WrappedCover(state, palette, visible, motionEnabled, spin)
                WrappedChapter.TIME -> WrappedTime(state, palette, measuredPlays, visible, motionEnabled, spin)
                WrappedChapter.HOURS -> WrappedHours(snapshot, palette, visible, motionEnabled, spin)
                WrappedChapter.STREAK -> WrappedStreak(snapshot, checkNotNull(state.dateRange), palette, visible, motionEnabled, spin)
                WrappedChapter.DAY -> WrappedBiggestDay(snapshot, palette, visible, motionEnabled, spin)
                WrappedChapter.MIX -> WrappedMix(state, snapshot, palette, visible, motionEnabled, spin)
                WrappedChapter.LISTENING_AGE -> WrappedListeningAge(checkNotNull(listeningAge), palette, visible, motionEnabled, spin)
                WrappedChapter.SUMMARY -> WrappedSummary(state, palette, title, visible, motionEnabled, spin, onShare)
                else -> WrappedLeaders(chapter, state, snapshot, palette, visible, motionEnabled, spin)
            }
        }
    }
}

/** The stage that holds a chapter's artwork over its animated pattern; content receives the stage height. */
@Composable
private fun WrappedStage(
    pattern: WrappedPattern,
    palette: WrappedPalette,
    motionEnabled: Boolean,
    spin: () -> Float,
    bottomBleed: Dp = 56.dp,
    content: @Composable BoxScope.(side: Dp) -> Unit,
) {
    val stage = LocalWrappedStage.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val side = minOf(maxWidth, stage)
        Box(
            Modifier.fillMaxWidth().height(side).wrappedPattern(pattern, palette, motionEnabled, spin, bottomBleed = bottomBleed),
            contentAlignment = Alignment.Center,
        ) { content(side) }
    }
}

@Composable
private fun WrappedListeningAge(
    data: ListeningAgeData,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    spin: () -> Float,
) {
    WrappedSticker(
        stringResource(R.string.wrapped_listening_age_eyebrow),
        palette,
        visible,
        motionEnabled,
        Modifier.semantics { heading() },
        tilt = -2.5f,
        delayMillis = 80,
    )
    WrappedStage(WrappedPattern.RINGS, palette, motionEnabled, spin, bottomBleed = 24.dp) { side ->
        Surface(
            modifier = Modifier.size(side * 0.44f).wrappedEntrance(visible, motionEnabled, 1),
            shape = CircleShape,
            color = palette.sticker,
            contentColor = palette.onSticker,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = data.age.toString(),
                    style = MaterialTheme.typography.displayLarge,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
    WrappedHeadline(
        stringResource(R.string.wrapped_listening_age_headline, data.age),
        palette,
        Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 2),
        visible = visible,
        motionEnabled = motionEnabled,
    )
    Text(
        text = stringResource(R.string.wrapped_listening_age_detail, data.averageYear, data.decade),
        modifier = Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 3),
        style = MaterialTheme.typography.bodyLarge,
        color = palette.ink,
    )
}

@Composable
private fun WrappedCover(
    state: StatisticsUiState,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    spin: () -> Float,
) {
    val items = state.tracks.take(3)
    WrappedStage(WrappedPattern.RAYS, palette, motionEnabled, spin) { side ->
        items.getOrNull(1)?.let {
            WrappedShapedArtwork(
                it,
                MaterialShapes.Clover4Leaf,
                visible,
                motionEnabled,
                Modifier.size(side * 0.32f).align(Alignment.TopStart),
                delayMillis = 140,
                turnMillis = 18_000,
                tilt = -10f,
            )
        }
        items.getOrNull(2)?.let {
            WrappedShapedArtwork(
                it,
                MaterialShapes.Cookie6Sided,
                visible,
                motionEnabled,
                Modifier.size(side * 0.28f).align(Alignment.BottomEnd),
                delayMillis = 220,
                turnMillis = 22_000,
                tilt = 8f,
            )
        }
        items.firstOrNull()?.let {
            WrappedShapedArtwork(it, MaterialShapes.Sunny, visible, motionEnabled, Modifier.size(side * 0.6f), turnMillis = 30_000)
        }
    }
    WrappedSticker(stringResource(R.string.wrapped_cover_heading), palette, visible, motionEnabled)
    WrappedHeadline(
        checkNotNull(state.dateRange).start.year.toString(),
        palette,
        Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 1),
        maxFontSize = 168.sp,
        maxLines = 1,
        visible = visible,
        motionEnabled = motionEnabled,
    )
    WrappedPills(
        listOf(
            pluralStringResource(R.plurals.statistics_plays, state.totalPlays, state.totalPlays),
            pluralStringResource(R.plurals.n_artist, state.artistCount, state.artistCount),
            pluralStringResource(R.plurals.n_album, state.albumCount, state.albumCount),
        ),
        palette,
        visible,
        motionEnabled,
    )
}

@Composable
private fun WrappedTime(
    state: StatisticsUiState,
    palette: WrappedPalette,
    measuredPlays: Int,
    visible: Boolean,
    motionEnabled: Boolean,
    spin: () -> Float,
) {
    val formatter = rememberStatisticsFormatter()
    WrappedStage(WrappedPattern.DIAL, palette, motionEnabled, spin, bottomBleed = 0.dp) { side ->
        WrappedFigure(
            state.totalTimeMs / 60_000,
            formatter::number,
            palette,
            visible,
            motionEnabled,
            Modifier.width(side * 0.6f),
            maxFontSize = 88.sp,
            textAlign = TextAlign.Center,
        )
    }
    Text(
        stringResource(R.string.wrapped_minutes_listened),
        modifier = Modifier.fillMaxWidth(),
        style = wrappedLabelStyle(),
        textAlign = TextAlign.Center,
    )
    WrappedSticker(stringResource(R.string.wrapped_time_heading), palette, visible, motionEnabled)
    WrappedPills(listOf(statisticsDuration(state.totalTimeMs)), palette, visible, motionEnabled)
    val coverage = (measuredPlays.toFloat() / state.totalPlays.coerceAtLeast(1)).coerceIn(0f, 1f)
    val fill = rememberWrappedReveal(visible, motionEnabled, 500, Spring.StiffnessVeryLow, 0.9f)
    val stroke = Stroke(with(LocalDensity.current) { 8.dp.toPx() }, cap = StrokeCap.Round)
    LinearWavyProgressIndicator(
        progress = { coverage * fill.value.coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(20.dp),
        color = palette.ink,
        trackColor = palette.ink.copy(alpha = 0.2f),
        stroke = stroke,
        trackStroke = stroke,
    )
    Text(
        stringResource(
            R.string.wrapped_time_coverage,
            formatter.number(measuredPlays.toLong()),
            formatter.number(state.totalPlays.toLong()),
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** Days with plays in local time, oldest first. */
private fun WrappedSnapshot.playedDays(): List<Pair<LocalDate, Int>> =
    daily.filter { it.playCount > 0 }.map { LocalDate.parse(it.bucket) to it.playCount }

/** The first and last day of the longest run of consecutive [days], which must be sorted. */
private fun longestStreak(days: List<LocalDate>): Pair<LocalDate, LocalDate>? {
    var best: Pair<LocalDate, LocalDate>? = null
    var start = days.firstOrNull() ?: return null
    for (index in days.indices) {
        val day = days[index]
        if (index > 0 && days[index - 1].plusDays(1) != day) start = day
        val current = best
        if (current == null || java.time.temporal.ChronoUnit.DAYS.between(start, day) > java.time.temporal.ChronoUnit.DAYS.between(current.first, current.second)) best = start to day
    }
    return best
}

/** The card the listening-pattern chapters draw their data on, outlined so it reads over the stage pattern. */
private fun Modifier.wrappedCard(
    palette: WrappedPalette,
    shape: Shape,
): Modifier = background(palette.background, shape).border(4.dp, palette.ink, shape)

@Composable
private fun WrappedHours(
    snapshot: WrappedSnapshot,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    spin: () -> Float,
) {
    val formatter = rememberStatisticsFormatter()
    val counts =
        remember(snapshot) {
            IntArray(24).also { counts ->
                snapshot.hourly.forEach { counts[it.bucket.toInt()] += it.playCount }
            }
        }
    val peak = counts.indices.maxBy { counts[it] }
    val hours = remember(counts) { listeningWindow(counts) }
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium
    val density = LocalDensity.current
    val widest =
        remember(hours, formatter, labelStyle, density) {
            with(density) { hours.maxOf { measurer.measure(formatter.hour(it), labelStyle).size.width }.toDp() }
        }
    val grow = rememberWrappedReveal(visible, motionEnabled, 120, Spring.StiffnessLow, 0.6f)
    WrappedStage(WrappedPattern.WAVES, palette, motionEnabled, spin) { side ->
        // Labels sit centered on their bars: the edges fit half a label, and the step keeps long localized times apart.
        val edge = maxOf(24.dp, widest / 2)
        val slot = maxOf(1.dp, (side * 0.86f - edge * 2 + 3.dp) / hours.size)
        val step = ceil((widest + 8.dp) / slot).toInt().coerceAtLeast(2)
        Column(
            Modifier
                .width(side * 0.86f)
                .height(side * 0.62f)
                .wrappedCard(palette, RoundedCornerShape(28.dp))
                .clearAndSetSemantics {}
                .padding(horizontal = edge, vertical = 20.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().weight(1f).drawBehind {
                    val dash = 6.dp.toPx()
                    drawLine(
                        palette.ink.copy(alpha = 0.45f),
                        Offset.Zero,
                        Offset(size.width, 0f),
                        2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)),
                    )
                    drawLine(palette.ink, Offset(0f, size.height), Offset(size.width, size.height), 3.dp.toPx())
                },
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                val most = counts[peak].coerceAtLeast(1)
                hours.forEach { hour ->
                    val count = counts[hour]
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight(if (count > 0) max(count.toFloat() / most, 0.04f) else 0f)
                            .graphicsLayer {
                                scaleY = grow.value.coerceAtLeast(0f)
                                transformOrigin = TransformOrigin(0.5f, 1f)
                            }.background(palette.ink.copy(alpha = if (hour == peak) 1f else 0.4f)),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                hours.forEachIndexed { index, hour ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (index % step == 0) {
                            Text(
                                formatter.hour(hour),
                                Modifier.wrapContentWidth(unbounded = true),
                                color = palette.ink,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
    WrappedSticker(stringResource(R.string.wrapped_peak_hour), palette, visible, motionEnabled, Modifier.semantics { heading() })
    WrappedHeadline(
        formatter.hour(peak),
        palette,
        Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 1),
        maxLines = 1,
        visible = visible,
        motionEnabled = motionEnabled,
    )
    WrappedPills(listOf(pluralStringResource(R.plurals.statistics_plays, counts[peak], counts[peak])), palette, visible, motionEnabled)
}

/**
 * The hours to chart: the axis starts after the longest run of silent hours, so late-night listening stays in one
 * stretch, with a quiet hour or more on each side and at least nine hours shown.
 */
private fun listeningWindow(counts: IntArray): List<Int> {
    var gapStart = 0
    var gap = 0
    for (start in 0 until 24) {
        if (counts[start] > 0 || counts[(start + 23) % 24] == 0) continue
        var length = 0
        while (counts[(start + length) % 24] == 0) length++
        if (length > gap) {
            gapStart = start
            gap = length
        }
    }
    if (gap < 2) return (0 until 24).map { (gapStart + gap + it) % 24 }
    val margin = ((9 - (24 - gap) + 1) / 2).coerceIn(1, gap / 2)
    val first = gapStart + gap - margin
    return (0 until 24 - gap + margin * 2).map { (first + it) % 24 }
}

@Composable
private fun WrappedStreak(
    snapshot: WrappedSnapshot,
    range: StatisticsDateRange,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    spin: () -> Float,
) {
    val formatter = rememberStatisticsFormatter()
    val days = remember(snapshot) { snapshot.playedDays() }
    val (first, last) = remember(days) { longestStreak(days.map { it.first }) } ?: return
    val plays = remember(days) { days.toMap() }
    val most = days.maxOf { it.second }
    val pop = rememberWrappedReveal(visible, motionEnabled, 120, Spring.StiffnessLow, 0.6f)
    WrappedStage(WrappedPattern.CHEVRONS, palette, motionEnabled, spin) { side ->
        // The year as twelve small month grids, three across: each dot is a day, sized and shaded by its plays.
        Canvas(Modifier.size(side * 0.86f).wrappedCard(palette, RoundedCornerShape(28.dp))) {
            val pad = size.width * 0.07f
            val monthWidth = (size.width - pad * 2) / 3
            val monthHeight = (size.height - pad * 2) / 4
            val cell = min(monthWidth / 8, monthHeight / 6)
            for (month in 1..12) {
                val start = LocalDate.of(range.start.year, month, 1)
                val left = pad + (month - 1) % 3 * monthWidth + (monthWidth - cell * 7) / 2
                val top = pad + (month - 1) / 3 * monthHeight + (monthHeight - cell * 5) / 2
                repeat(start.until(start.plusMonths(1), java.time.temporal.ChronoUnit.DAYS).toInt()) { index ->
                    val day = start.plusDays(index.toLong())
                    val count = plays[day] ?: 0
                    val streak = day in first..last
                    val x = left + (index % 7 + 0.5f) * cell
                    drawCircle(
                        palette.ink.copy(
                            alpha =
                                when {
                                    streak -> 1f
                                    count > 0 -> 0.35f + 0.4f * count / most
                                    day > range.end -> 0.06f
                                    else -> 0.16f
                                },
                        ),
                        cell * (if (streak) 0.46f else 0.34f) * pop.value.coerceAtLeast(0f),
                        Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - x else x, top + (index / 7 + 0.5f) * cell),
                    )
                }
            }
        }
    }
    val length = java.time.temporal.ChronoUnit.DAYS.between(first, last).toInt() + 1
    WrappedSticker(stringResource(R.string.wrapped_longest_streak), palette, visible, motionEnabled, Modifier.semantics { heading() })
    WrappedHeadline(
        pluralStringResource(R.plurals.days, length, length),
        palette,
        Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 1),
        maxLines = 1,
        visible = visible,
        motionEnabled = motionEnabled,
    )
    WrappedPills(
        listOf(
            if (first == last) {
                formatter.date(first)
            } else {
                stringResource(R.string.statistics_date_range, formatter.date(first), formatter.date(last))
            },
        ),
        palette,
        visible,
        motionEnabled,
    )
    val session = snapshot.longestSession ?: return
    WrappedSticker(stringResource(R.string.wrapped_longest_session), palette, visible, motionEnabled, tilt = 2f, delayMillis = 520)
    WrappedHeadline(
        statisticsDuration(session.totalPlayTimeMs),
        palette,
        Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 4),
        maxFontSize = 72.sp,
        maxLines = 1,
        visible = visible,
        motionEnabled = motionEnabled,
    )
    WrappedPills(
        listOf(
            pluralStringResource(R.plurals.statistics_plays, session.playCount, session.playCount),
            formatter.date(
                Instant.ofEpochMilli(session.startMs).atZone(ZoneId.systemDefault()).toLocalDate(),
            ),
        ),
        palette,
        visible,
        motionEnabled,
        delayMillis = 640,
    )
}

@Composable
private fun WrappedBiggestDay(
    snapshot: WrappedSnapshot,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    spin: () -> Float,
) {
    val formatter = rememberStatisticsFormatter()
    val (day, plays) = remember(snapshot) { snapshot.playedDays().maxByOrNull { it.second } } ?: return
    val drop = rememberWrappedReveal(visible, motionEnabled, 80, Spring.StiffnessLow, 0.45f)
    WrappedStage(WrappedPattern.RAYS, palette, motionEnabled, spin) { side ->
        // A tear-off calendar page that lands with a slight tilt.
        val page = side * 0.58f
        Column(
            Modifier
                .size(page)
                .graphicsLayer {
                    rotationZ = -6f * drop.value
                    scaleX = 0.6f + 0.4f * drop.value
                    scaleY = scaleX
                    alpha = (drop.value * 3f).coerceIn(0f, 1f)
                }.wrappedCard(palette, RoundedCornerShape(page * 0.14f))
                .clearAndSetSemantics {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(formatter.month(day), style = wrappedLabelStyle(), maxLines = 1)
            Text(
                formatter.number(day.dayOfMonth.toLong()),
                style = wrappedNumberStyle().copy(fontSize = with(LocalDensity.current) { (page * 0.48f).toSp() }, lineHeight = 1.0.em),
                maxLines = 1,
            )
        }
    }
    WrappedSticker(stringResource(R.string.wrapped_biggest_day), palette, visible, motionEnabled, Modifier.semantics { heading() })
    WrappedHeadline(
        formatter.date(day),
        palette,
        Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 1),
        visible = visible,
        motionEnabled = motionEnabled,
    )
    WrappedPills(
        listOf(pluralStringResource(R.plurals.statistics_plays, plays, plays), formatter.weekday(day)),
        palette,
        visible,
        motionEnabled,
    )
}

@Composable
private fun WrappedLeaders(
    chapter: WrappedChapter,
    state: StatisticsUiState,
    snapshot: WrappedSnapshot,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    spin: () -> Float,
) {
    val formatter = rememberStatisticsFormatter()
    val items =
        when (chapter) {
            WrappedChapter.TRACKS -> state.tracks
            WrappedChapter.ARTISTS -> state.artists
            else -> state.albums
        }
    val lead = items.firstOrNull() ?: return
    val (byline, plays, timeMs) =
        when (chapter) {
            WrappedChapter.TRACKS -> snapshot.songs.first().let { Triple(it.artists, it.playCount, it.playTimeMs) }
            WrappedChapter.ARTISTS -> snapshot.artists.first().let { Triple("", it.playCount, it.playTimeMs) }
            else -> snapshot.albums.first().let { Triple(it.artists, it.playCount, it.playTimeMs) }
        }
    val sticker =
        stringResource(
            when (chapter) {
                WrappedChapter.TRACKS -> R.string.wrapped_top_song
                WrappedChapter.ARTISTS -> R.string.wrapped_top_artist
                else -> R.string.wrapped_top_album
            },
        )
    val headline = @Composable {
        WrappedHeadline(
            lead.title,
            palette,
            Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 2),
            visible = visible,
            motionEnabled = motionEnabled,
        )
    }
    // The artist chapter leads with its name; the others lead with their artwork.
    if (chapter == WrappedChapter.ARTISTS) {
        WrappedSticker(sticker, palette, visible, motionEnabled, Modifier.semantics { heading() }, tilt = 3f, delayMillis = 80)
        headline()
    }
    WrappedStage(
        when (chapter) {
            WrappedChapter.TRACKS -> WrappedPattern.GROOVES
            WrappedChapter.ARTISTS -> WrappedPattern.RINGS
            else -> WrappedPattern.STRIPES
        },
        palette,
        motionEnabled,
        spin,
        bottomBleed = if (chapter == WrappedChapter.TRACKS) 0.dp else 56.dp,
    ) { side ->
        when (chapter) {
            WrappedChapter.TRACKS -> {
                WrappedShapedArtwork(
                    lead,
                    MaterialShapes.Cookie12Sided,
                    visible,
                    motionEnabled,
                    Modifier.size(side * 0.46f),
                    turnMillis = 9_000,
                )
            }

            WrappedChapter.ARTISTS -> {
                WrappedShapedArtwork(
                    lead,
                    MaterialShapes.Cookie9Sided,
                    visible,
                    motionEnabled,
                    Modifier.size(side * 0.66f),
                    turnMillis = 24_000,
                )
            }

            else -> {
                WrappedRecordSleeve(lead, palette, visible, motionEnabled, side)
            }
        }
        WrappedRankBadge(formatter.number(1), palette, visible, motionEnabled, Modifier.size(side * 0.22f).align(Alignment.TopEnd))
    }
    if (chapter != WrappedChapter.ARTISTS) {
        WrappedSticker(sticker, palette, visible, motionEnabled, Modifier.semantics { heading() })
        headline()
    }
    WrappedPills(
        listOfNotNull(
            byline.takeIf { it.isNotBlank() },
            pluralStringResource(R.plurals.n_time, plays, plays),
            statisticsDuration(timeMs).takeIf { timeMs > 0 },
        ),
        palette,
        visible,
        motionEnabled,
    )
    WrappedRankings(items.drop(1).take(4), 2, palette, visible, motionEnabled)
}

/** An album sleeve with its record sliding out to the end side, kept inside the stage. */
@Composable
private fun BoxScope.WrappedRecordSleeve(
    item: StatisticsItem,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    side: Dp,
) {
    BoxWithConstraints(Modifier.matchParentSize()) {
        val sleeve = minOf(side * 0.84f, maxWidth * 0.6f)
        val travel = sleeve * 0.4f
        val start = (maxWidth - sleeve - travel) / 2
        val reveal = rememberWrappedReveal(visible, motionEnabled, 120, Spring.StiffnessLow, 0.6f)
        val slide = rememberWrappedReveal(visible, motionEnabled, 520, Spring.StiffnessVeryLow, 0.7f)
        val turn: State<Float>? =
            if (motionEnabled) {
                rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(4_000, easing = LinearEasing)))
            } else {
                null
            }
        val disc = sleeve * 0.94f
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset(((start + (sleeve - disc) / 2 + travel * slide.value).toPx()).roundToInt(), 0) }
                .size(disc)
                .graphicsLayer {
                    rotationZ = turn?.value ?: 0f
                    alpha = slide.value.coerceIn(0f, 1f)
                }.drawBehind {
                    drawCircle(palette.vinyl)
                    var r = size.minDimension * 0.22f
                    while (r < size.minDimension / 2f - 3.dp.toPx()) {
                        drawCircle(palette.background.copy(alpha = 0.18f), r, style = Stroke(1.dp.toPx()))
                        r += 4.dp.toPx()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            WrappedArtwork(item, Modifier.size(disc * 0.36f), CircleShape)
        }
        WrappedArtwork(
            item,
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset(start.roundToPx(), 0) }
                .size(sleeve)
                .graphicsLayer {
                    val v = reveal.value
                    scaleX = 0.4f + 0.6f * v
                    scaleY = scaleX
                    rotationZ = -3f - 20f * (1f - v)
                    alpha = (v * 3f).coerceIn(0f, 1f)
                },
            RoundedCornerShape(6.dp),
        )
    }
}

private val WrappedMixShapes =
    listOf(
        MaterialShapes.Cookie9Sided,
        MaterialShapes.Sunny,
        MaterialShapes.Clover4Leaf,
        MaterialShapes.Cookie6Sided,
        MaterialShapes.Puffy,
        MaterialShapes.Cookie4Sided,
        MaterialShapes.Clover8Leaf,
        MaterialShapes.Cookie12Sided,
        MaterialShapes.Bun,
        MaterialShapes.Cookie7Sided,
        MaterialShapes.SoftBurst,
        MaterialShapes.Circle,
    )

/** How wide the year's listening was: a collage of top artists, each in its own shape. */
@Composable
private fun WrappedMix(
    state: StatisticsUiState,
    snapshot: WrappedSnapshot,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    spin: () -> Float,
) {
    val artists = state.artists.take(12)
    val columns = 4
    val rows = (artists.size + columns - 1) / columns
    WrappedStage(WrappedPattern.CHEVRONS, palette, motionEnabled, spin) { side ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Alternate columns drop by half a cell, and higher-ranked artists are larger.
            val drop = if (artists.size > 1) 0.5f else 0f
            val cell = minOf(maxWidth / columns, side / (rows + drop))
            val left = (maxWidth - cell * columns) / 2
            val top = (side - cell * (rows + drop)) / 2
            artists.forEachIndexed { index, artist ->
                val column = index % columns
                val row = index / columns
                val scale = 1f - 0.22f * index / artists.size
                val size = cell * scale
                WrappedShapedArtwork(
                    artist,
                    WrappedMixShapes[index % WrappedMixShapes.size],
                    visible,
                    motionEnabled,
                    Modifier
                        .offset(
                            x = left + cell * column + (cell - size) / 2,
                            y = top + cell * (row + if (column % 2 == 1) drop else 0f) + (cell - size) / 2,
                        ).size(size)
                        .padding(3.dp),
                    delayMillis = index * 55L,
                    turnMillis = 12_000 + (index % 5) * 3_000,
                    tilt = ((index % 3) - 1) * 9f,
                )
            }
        }
    }
    WrappedSticker(stringResource(R.string.wrapped_artist_mix), palette, visible, motionEnabled, Modifier.semantics { heading() })
    WrappedHeadline(
        pluralStringResource(R.plurals.n_artist, state.artistCount, state.artistCount),
        palette,
        Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 1),
        maxLines = 1,
        visible = visible,
        motionEnabled = motionEnabled,
    )
    WrappedPills(
        listOf(
            pluralStringResource(R.plurals.n_song, snapshot.songs.size, snapshot.songs.size),
            pluralStringResource(R.plurals.n_album, state.albumCount, state.albumCount),
        ),
        palette,
        visible,
        motionEnabled,
    )
}

@Composable
private fun WrappedRankings(
    items: List<StatisticsItem>,
    startRank: Int,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
) {
    val formatter = rememberStatisticsFormatter()
    Column {
        items.forEachIndexed { index, item ->
            Row(
                Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, index + 5).padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    formatter.number((startRank + index).toLong()),
                    Modifier.widthIn(min = 32.dp),
                    style = wrappedNumberStyle().copy(fontSize = 28.sp),
                )
                WrappedArtwork(
                    item,
                    Modifier.size(52.dp),
                    if (item.circularArtwork) statisticsArtworkShape(item, startRank + index - 1) else RoundedCornerShape(10.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(item.subtitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (index < items.lastIndex) HorizontalDivider(thickness = 2.dp, color = palette.ink.copy(alpha = 0.18f))
        }
    }
}

@Composable
private fun WrappedSummary(
    state: StatisticsUiState,
    palette: WrappedPalette,
    title: String,
    visible: Boolean,
    motionEnabled: Boolean,
    spin: () -> Float,
    onShare: () -> Unit,
) {
    val formatter = rememberStatisticsFormatter()
    val trio =
        listOfNotNull(
            state.artists.firstOrNull()?.to(MaterialShapes.Cookie9Sided),
            state.tracks.firstOrNull()?.to(MaterialShapes.Sunny),
            state.albums.firstOrNull()?.to(MaterialShapes.Cookie4Sided),
        )
    WrappedStage(WrappedPattern.WAVES, palette, motionEnabled, spin, bottomBleed = 0.dp) { side ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val art = minOf((maxWidth - 24.dp) / 3, side * 0.62f)
            Row(
                Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                trio.forEachIndexed { index, (item, shape) ->
                    WrappedShapedArtwork(
                        item,
                        shape,
                        visible,
                        motionEnabled,
                        Modifier.size(art),
                        delayMillis = index * 90L,
                        turnMillis = 20_000 + index * 4_000,
                        tilt = (index - 1) * 8f,
                    )
                }
            }
        }
    }
    WrappedSticker(stringResource(R.string.wrapped_summary), palette, visible, motionEnabled, Modifier.semantics { heading() })
    WrappedHeadline(
        title,
        palette,
        Modifier.fillMaxWidth().wrappedEntrance(visible, motionEnabled, 1),
        maxFontSize = 72.sp,
        visible = visible,
        motionEnabled = motionEnabled,
    )
    Column {
        WrappedFigure(state.totalPlays.toLong(), formatter::number, palette, visible, motionEnabled, maxFontSize = 72.sp)
        Text(stringResource(R.string.statistics_plays_label), style = wrappedLabelStyle(), maxLines = 1)
    }
    WrappedPills(
        listOfNotNull(statisticsDuration(state.totalTimeMs).takeIf { state.totalTimeMs > 0 }) + trio.map { it.first.title },
        palette,
        visible,
        motionEnabled,
    )
    Button(
        onClick = onShare,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.background),
    ) {
        Icon(painterResource(R.drawable.share), null)
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.wrapped_share_summary), style = wrappedLabelStyle(), maxLines = 1)
    }
}
