/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.screens.wrapped

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.Player
import com.metrolist.innertube.models.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Fork adaptation of upstream's WrappedSoundtrack, mirroring its structure: the opening
 * chapter's song is prepared alone while normal playback continues, the rest are prepared
 * in the background (2 at a time) so chapter switches are instant, a pending switch only
 * lands if its chapter is still showing, songs crossfade over 800 ms between two voices,
 * and main playback is paused/resumed around the session. Playback ownership checks that
 * upstream does with controller generations are approximated with media-id/index/position
 * comparison on the main player.
 */
@Composable
internal fun rememberWrappedSoundtrack(
    uriResolver: WrappedAudioService,
    createPlayer: () -> WrappedAudioService,
    mainPlayer: () -> Player?,
    mainIsPlaying: StateFlow<Boolean>,
    chapterSongs: List<SongItem>,
    chapter: Int,
    cycleExcerpts: Boolean,
): WrappedSoundtrack {
    val scope = rememberCoroutineScope()
    val currentSongs by rememberUpdatedState(chapterSongs)
    val currentPlayer by rememberUpdatedState(mainPlayer)
    val soundtrack =
        remember(uriResolver, createPlayer) {
            WrappedSoundtrack(uriResolver, createPlayer, currentPlayer, mainIsPlaying, { currentSongs }, scope)
        }
    LaunchedEffect(soundtrack, mainIsPlaying) {
        mainIsPlaying.collectLatest { playing -> soundtrack.onMainPlayingChanged(playing) }
    }
    LaunchedEffect(soundtrack, chapter, cycleExcerpts) { soundtrack.selectChapter(chapter, cycleExcerpts) }
    LaunchedEffect(soundtrack, chapterSongs) { soundtrack.syncChapterSongs() }
    // Main volume rides along with the soundtrack gains; the poll also notices seeks/other
    // commands on the paused main player (ownership loss).
    LaunchedEffect(soundtrack) {
        while (true) {
            delay(400)
            soundtrack.onPollMainPlayer()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { soundtrack.stop() }
    DisposableEffect(soundtrack) { onDispose { soundtrack.stop() } }
    return soundtrack
}

/** Plays one song per chapter: [songs] holds each chapter's song, in chapter order. */
internal class WrappedSoundtrack internal constructor(
    private val uriResolver: WrappedAudioService,
    private val createPlayer: () -> WrappedAudioService,
    private val mainPlayer: () -> Player?,
    private val mainIsPlaying: StateFlow<Boolean>,
    private val songs: () -> List<SongItem>,
    private val scope: CoroutineScope,
) {
    var enabled by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var allowed by mutableStateOf(false)

    private var normalWasPlaying = false
    private var normalMediaId: String? = null
    private var normalIndex = -1
    private var pausedPositionMs: Long? = null
    private var job: Job? = null
    private var player: WrappedAudioService? = null
    private var incoming: WrappedAudioService? = null
    private var downloadScope: CoroutineScope? = null
    private var slots: Semaphore? = null
    private var prepared: List<Deferred<android.net.Uri>> = emptyList()
    private var transitionJob: Job? = null
    private var excerptJob: Job? = null
    private var chapter = 0
    private var cycleExcerpts = false
    private var activeIndex = -1
    private var selectionId = 0L
    private var voiceId = 0L
    private var activeVoice = 0L
    private var pendingVoice = 0L
    private var outgoingGain = 1f
    private var incomingGain = 0f
    var playingSong by mutableStateOf<SongItem?>(null)
        private set
    private var sessionSongs: List<SongItem> = emptyList()
    private var pendingSelection: Job? = null
    private var songIndex = 0
    private var sessionId = 0L

    val available: Boolean
        get() = allowed && sessionSongsOrSongs().isNotEmpty() && currentSongOrNull() != null

    private fun sessionSongsOrSongs(): List<SongItem> = if (enabled) sessionSongs else songs()

    private fun currentSongOrNull(): SongItem? = songs().getOrNull(chapter)

    internal fun onMainPlayingChanged(playing: Boolean) {
        allowed = !playing || ownsPausedPlayback()
        if (enabled && allowed && !playing) return
        if (enabled && playing && !ownsPausedPlayback()) stop(resume = false)
    }

    /** Periodic ownership/volume poll (fork: no playback-volume/command flows on the controller). */
    internal fun onPollMainPlayer() {
        if (!enabled) return
        updateVolume()
        if (pausedPositionMs != null && !ownsPausedPlayback()) {
            stop(resume = false)
        }
    }

    private fun mainVolume(): Float = mainPlayer()?.volume ?: 1f

    private fun updateVolume() {
        val volume = mainVolume()
        player?.setVolume(volume * outgoingGain)
        incoming?.setVolume(volume * incomingGain)
    }

    internal fun selectChapter(
        value: Int,
        cycleExcerpts: Boolean,
    ) {
        chapter = value
        this.cycleExcerpts = cycleExcerpts
        pendingSelection?.cancel()
        if (enabled && prepared.isNotEmpty() && !cycleExcerpts) {
            val index = songIndexFor(value) ?: return
            if (index == songIndex) return
            selectionId++
            transitionJob?.cancel()
            transitionJob = null
            pendingVoice = 0L
            incoming?.release()
            incoming = null
            outgoingGain = 1f
            updateVolume()
            loading = player == null
            songIndex = activeIndex
            playingSong = sessionSongs.getOrNull(activeIndex)
            val pending = prepared[index]
            if (pending.isCompleted) {
                if (!pending.isCancelled) changeSong(index) else onChapterDownloadFailed()
                return
            }
            // Keep the current song while the chapter's own song prepares, then switch if still showing.
            val session = sessionId
            pendingSelection =
                scope.launch {
                    val ready =
                        try {
                            pending.await()
                            true
                        } catch (error: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            false
                        } catch (_: Exception) {
                            false
                        }
                    if (enabled && session == sessionId && chapter == value) {
                        if (ready) changeSong(index) else onChapterDownloadFailed()
                    }
                }
        }
    }

    private fun onChapterDownloadFailed() {
        failed = true
        if (player == null) fail() else loading = false
    }

    internal fun syncChapterSongs() {
        if (!enabled) return
        val knownIds = sessionSongs.map { it.id }.toSet()
        val additions =
            songs()
                .distinctBy { it.id }
                .filter { it.id !in knownIds }
                .take((12 - sessionSongs.size).coerceAtLeast(0))
        if (additions.isNotEmpty()) {
            sessionSongs = sessionSongs + additions
            if (prepared.isNotEmpty()) {
                val dlScope = downloadScope
                val slots = slots
                if (dlScope != null && slots != null) {
                    val session = sessionId
                    val extra =
                        additions.map { song ->
                            dlScope.async {
                                try {
                                    slots.withPermit { uriResolver.prepareUri(song.id) }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    if (session == sessionId) failed = true
                                    throw error
                                }
                            }
                        }
                    prepared = prepared + extra
                }
            }
        }
        if (!cycleExcerpts) selectChapter(chapter, false)
    }

    fun toggle() {
        if (enabled) {
            stop()
            return
        }
        if (!available) return
        failed = false
        val session = ++sessionId
        sessionSongs = songs().distinctBy { it.id }.take(12)
        slots = Semaphore(2)
        downloadScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        enabled = true
        loading = true
        songIndex = if (cycleExcerpts) 0 else songIndexFor(chapter) ?: 0
        job =
            scope.launch {
                try {
                    val dlScope = downloadScope ?: return@launch
                    supervisorScope {
                        // Normal playback keeps going while the opening song prepares alone, so the switch is immediate.
                        var first = dlScope.async { uriResolver.prepareUri(sessionSongs[songIndex].id) }
                        first.join()
                        if (!enabled || session != sessionId) return@supervisorScope
                        var attempts = 1
                        while (first.isCancelled && cycleExcerpts && attempts < sessionSongs.size) {
                            failed = true
                            songIndex = (songIndex + 1) % sessionSongs.size
                            first = dlScope.async { uriResolver.prepareUri(sessionSongs[songIndex].id) }
                            first.join()
                            if (!enabled || session != sessionId) return@supervisorScope
                            attempts++
                        }
                        if (first.isCancelled) {
                            fail()
                            return@supervisorScope
                        }
                        val main = mainPlayer()
                        normalWasPlaying = main?.isPlaying == true
                        normalMediaId = main?.currentMediaItem?.mediaId
                        normalIndex = main?.currentMediaItemIndex ?: -1
                        if (normalWasPlaying) {
                            main?.pause()
                            check(withTimeoutOrNull(3_000) { mainIsPlaying.first { !it } } != null)
                        }
                        if (!enabled || session != sessionId) return@supervisorScope
                        pausedPositionMs = main?.currentPosition
                        if (!ownsPausedPlayback()) {
                            stop(resume = false)
                            return@supervisorScope
                        }
                        val slots = slots ?: Semaphore(2).also { slots = it }
                        prepared =
                            sessionSongs.indices.map { index ->
                                if (index == songIndex) {
                                    first
                                } else {
                                    dlScope.async { slots.withPermit { uriResolver.prepareUri(sessionSongs[index].id) } }
                                }
                            }
                        changeSong(songIndex)
                        // The reader may have moved on while the opening song prepared.
                        if (!cycleExcerpts) selectChapter(chapter, false)
                        prepared.forEach { pending ->
                            try {
                                pending.await()
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                if (session == sessionId) failed = true
                            }
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (session == sessionId) fail()
                }
            }
    }

    private fun changeSong(
        index: Int,
        restart: Boolean = false,
    ) {
        if (!enabled || prepared.isEmpty() || (!restart && index == activeIndex && transitionJob?.isActive != true)) return
        val session = sessionId
        val selection = ++selectionId
        songIndex = index
        pendingVoice = 0L
        incoming?.release()
        incoming = null
        transitionJob?.cancel()
        outgoingGain = 1f
        updateVolume()
        excerptJob?.cancel()
        transitionJob =
            scope.launch {
                var next: WrappedAudioService? = null
                try {
                    loading = true
                    val uri =
                        try {
                            prepared[index].await()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            if (enabled && session == sessionId && selection == selectionId) {
                                failed = true
                                if (cycleExcerpts) {
                                    playNext()
                                } else if (player == null) {
                                    fail()
                                } else {
                                    loading = false
                                }
                            }
                            return@launch
                        }
                    if (!enabled || session != sessionId || selection != selectionId) return@launch
                    val voice = ++voiceId
                    val voiceTransition = currentCoroutineContext()[Job]
                    pendingVoice = voice
                    val current = createPlayer()
                    current.onEnded = {
                        scope.launch {
                            voiceTransition?.join()
                            val currentTransition = transitionJob
                            if (currentTransition !== voiceTransition) currentTransition?.join()
                            if (session == sessionId && activeVoice == voice && songIndex == index && incoming == null) {
                                if (cycleExcerpts) playNext() else changeSong(index, restart = true)
                            }
                        }
                    }
                    next = current
                    incoming = current
                    incomingGain = 0f
                    outgoingGain = 1f
                    updateVolume()
                    current.playUri(sessionSongs[index].id, uri, startPositionMs = 0L, volume = 0f)
                    playingSong = sessionSongs[index]
                    loading = false
                    val previous = player
                    if (previous != null) {
                        val start = System.currentTimeMillis()
                        do {
                            val progress = ((System.currentTimeMillis() - start) / 800f).coerceIn(0f, 1f)
                            outgoingGain = cos(progress * PI.toFloat() / 2f)
                            incomingGain = sin(progress * PI.toFloat() / 2f)
                            updateVolume()
                            if (progress == 1f) break
                            delay(20)
                        } while (true)
                        previous.release()
                    }
                    player = current
                    incoming = null
                    next = null
                    activeIndex = index
                    activeVoice = voice
                    pendingVoice = 0L
                    outgoingGain = 1f
                    incomingGain = 0f
                    updateVolume()
                    if (cycleExcerpts) {
                        excerptJob =
                            scope.launch {
                                delay(15_000)
                                if (session == sessionId) playNext()
                            }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (session == sessionId) fail()
                } finally {
                    next?.release()
                    if (session == sessionId && selection == selectionId) {
                        if (incoming === next) incoming = null
                        pendingVoice = 0L
                        outgoingGain = 1f
                        updateVolume()
                    }
                }
            }
    }

    // Read the report's current chapter songs, so chapters added by a later refresh map to their own song.
    private fun songIndexFor(chapter: Int): Int? {
        val id = songs().getOrNull(chapter)?.id ?: return null
        return sessionSongs.indexOfFirst { it.id == id }.takeIf { it >= 0 }
    }

    private fun playNext() {
        if (sessionSongs.isEmpty()) return
        // Skip songs whose preparation failed; one pass at most.
        val next =
            (1..sessionSongs.size)
                .map { (songIndex + it) % sessionSongs.size }
                .firstOrNull { index -> prepared.getOrNull(index)?.let { !(it.isCompleted && it.isCancelled) } ?: true }
                ?: return fail()
        changeSong(next, restart = true)
    }

    private fun fail() {
        if (!enabled) return
        failed = true
        stop()
    }

    private fun ownsPausedPlayback(): Boolean {
        val player = mainPlayer() ?: return false
        return !player.isPlaying &&
            player.currentMediaItem?.mediaId == normalMediaId &&
            player.currentMediaItemIndex == normalIndex &&
            (pausedPositionMs == null || abs(player.currentPosition - pausedPositionMs!!) <= 1_000L)
    }

    internal fun stop(resume: Boolean = true) {
        if (!enabled) return
        val resumeNormalPlayback = resume && normalWasPlaying && ownsPausedPlayback()
        sessionId++
        enabled = false
        loading = false
        job?.cancel()
        job = null
        transitionJob?.cancel()
        transitionJob = null
        excerptJob?.cancel()
        excerptJob = null
        prepared.forEach { it.cancel() }
        prepared = emptyList()
        downloadScope?.cancel()
        downloadScope = null
        slots = null
        incoming?.release()
        incoming = null
        runCatching { player?.release() }.onFailure { failed = true }
        player = null
        activeIndex = -1
        activeVoice = 0L
        pendingVoice = 0L
        playingSong = null
        sessionSongs = emptyList()
        pendingSelection?.cancel()
        pendingSelection = null
        normalWasPlaying = false
        normalMediaId = null
        normalIndex = -1
        pausedPositionMs = null
        // The normal player stays loaded, preserving duplicate queue entries, radio state and shuffle order.
        if (resumeNormalPlayback) mainPlayer()?.play()
    }
}
