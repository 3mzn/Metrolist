/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:Suppress("DEPRECATION")

package com.metrolist.music.playback

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.SQLException
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import com.metrolist.music.playback.audio.VolumeNormalizationAudioProcessor
import com.metrolist.music.utils.safeDataStoreEdit
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.datastore.preferences.core.Preferences
import androidx.core.app.ServiceCompat
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Player.EVENT_POSITION_DISCONTINUITY
import androidx.media3.common.Player.EVENT_TIMELINE_CHANGED
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.media3.common.Player.STATE_IDLE
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStats
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.MoreExecutors
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.strategy.ContentHints
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint
import com.metrolist.lastfm.LastFM
import com.metrolist.music.MainActivity
import com.metrolist.music.R
import com.metrolist.music.constants.AndroidAutoTargetPlaylistKey
import com.metrolist.music.constants.AudioNormalizationKey
import com.metrolist.music.constants.AudioOffload
import com.metrolist.music.constants.AudioQualityKey
import com.metrolist.music.constants.AudioTrackPlaybackParamsKey
import com.metrolist.music.constants.AutoDownloadOnLikeKey
import com.metrolist.music.constants.AutoLoadMoreKey
import com.metrolist.music.constants.AutoSkipNextOnErrorKey
import com.metrolist.music.constants.StreamSourceAndroidVRKey
import com.metrolist.music.constants.StreamSourceTVHTML5Key
import com.metrolist.music.constants.StreamSourceVisionOSKey
import com.metrolist.music.constants.StreamSourceWebCreatorKey
import com.metrolist.music.constants.BeatStreamEnabledKey
import com.metrolist.music.constants.BeatStreamHostKey
import com.metrolist.music.constants.BeatStreamPortKey
import com.metrolist.music.constants.MusicMembershipKey
import com.metrolist.music.ui.player.BeatStreamer
import com.metrolist.music.constants.StreamSourceWebRemixKey
import com.metrolist.music.constants.AutoplayKey
import com.metrolist.music.constants.CrossfadeDurationKey
import com.metrolist.music.constants.CrossfadeEnabledKey
import com.metrolist.music.constants.CrossfadeGaplessKey
import com.metrolist.music.constants.DisableLoadMoreWhenRepeatAllKey
import com.metrolist.music.constants.DiscordActivityNameKey
import com.metrolist.music.constants.DiscordActivityTypeKey
import com.metrolist.music.constants.DiscordAdvancedModeKey
import com.metrolist.music.constants.DiscordButton1EnabledKey
import com.metrolist.music.constants.DiscordButton1LabelKey
import com.metrolist.music.constants.DiscordButton1UrlKey
import com.metrolist.music.constants.DiscordButton2EnabledKey
import com.metrolist.music.constants.DiscordButton2LabelKey
import com.metrolist.music.constants.DiscordButton2UrlKey
import com.metrolist.music.constants.DiscordDetailsTemplateKey
import com.metrolist.music.constants.DiscordStateTemplateKey
import com.metrolist.music.constants.DiscordUserStatusKey
import com.metrolist.music.constants.EnableDiscordRPCKey
import com.metrolist.music.discord.DiscordActivity
import com.metrolist.music.discord.DiscordDefaults
import com.metrolist.music.discord.DiscordRpcManager
import com.metrolist.music.discord.DiscordActivityBuilder
import com.metrolist.music.discord.DiscordTemplateRenderer
import com.metrolist.music.discord.PresenceStatus
import com.metrolist.music.constants.EnableLastFMScrobblingKey
import com.metrolist.music.constants.CacheWholeSongOnCellularKey
import com.metrolist.music.constants.CacheWholeSongWhilePlayingKey
import com.metrolist.music.constants.EnableSongCacheKey
import com.metrolist.music.constants.HideExplicitKey
import com.metrolist.music.constants.HideVideoSongsKey
import com.metrolist.music.constants.HistoryDuration
import com.metrolist.music.constants.LastFMUseNowPlaying
import com.metrolist.music.constants.MediaSessionConstants
import com.metrolist.music.constants.AudioQuality
import com.metrolist.music.constants.MixBeatMatchKey
import com.metrolist.music.constants.MixAutoLengthKey
import com.metrolist.music.constants.MixCurveKey
import com.metrolist.music.constants.MixDjFlowKey
import com.metrolist.music.constants.MixDjMovesKey
import com.metrolist.music.constants.MixScanOnCellularKey
import com.metrolist.music.playback.mix.CrossfadeCurve
import com.metrolist.music.playback.mix.MixCounters
import com.metrolist.music.playback.mix.MixEngine
import com.metrolist.music.playback.mix.MixState
import com.metrolist.music.playback.mix.MixTempo
import com.metrolist.music.playback.mix.mixStreamsFor
import com.metrolist.music.playback.mix.ShiftProcessor
import com.metrolist.music.playback.mix.mixWhyHeld
import com.metrolist.music.playback.mix.mixWhyNot
import com.metrolist.music.playback.mix.MixStreams
import com.metrolist.music.playback.mix.MusicKey
import com.metrolist.music.playback.mix.TransitionFx
import com.metrolist.music.playback.mix.SoundAligner
import com.metrolist.music.playback.mix.SoundProbe
import com.metrolist.music.playback.mix.SoundWatch
import com.metrolist.music.playback.mix.BackgroundBudget
import com.metrolist.music.playback.mix.EdgeSilenceProcessor
import com.metrolist.music.playback.mix.blendsAcrossAlbum
import com.metrolist.music.playback.mix.toSong
import com.metrolist.music.playback.mix.videoModeId
import com.metrolist.music.playback.mix.MixPreview
import com.metrolist.music.playback.mix.SongShape
import com.metrolist.music.playback.mix.Tempo
import com.metrolist.music.playback.mix.Transition
import com.metrolist.music.playback.mix.DjBlend
import com.metrolist.music.playback.mix.DjFlow
import com.metrolist.music.playback.mix.DjMode
import com.metrolist.music.playback.mix.DjPrescanWorker
import com.metrolist.music.playback.mix.DjProgress
import com.metrolist.music.playback.mix.DjSequencer
import com.metrolist.music.playback.mix.DjTrack
import com.metrolist.music.playback.mix.TransitionStore
import com.metrolist.music.constants.MediaSessionConstants.CommandAddToTargetPlaylist
import com.metrolist.music.constants.MediaSessionConstants.CommandToggleLike
import com.metrolist.music.constants.MediaSessionConstants.CommandToggleRepeatMode
import com.metrolist.music.constants.MediaSessionConstants.CommandToggleShuffle
import com.metrolist.music.constants.MediaSessionConstants.CommandToggleStartRadio
import com.metrolist.music.constants.PauseListenHistoryKey
import com.metrolist.music.constants.PauseOnMute
import com.metrolist.music.constants.PersistentQueueKey
import com.metrolist.music.constants.PersistentShuffleAcrossQueuesKey
import com.metrolist.music.constants.PlayerVolumeKey
import com.metrolist.music.constants.PreventDuplicateTracksInQueueKey
import com.metrolist.music.constants.RememberShuffleAndRepeatKey
import com.metrolist.music.constants.RepeatModeKey
import com.metrolist.music.constants.ResumeOnBluetoothConnectKey
import com.metrolist.music.constants.ScrobbleDelayPercentKey
import com.metrolist.music.constants.ScrobbleDelaySecondsKey
import com.metrolist.music.constants.ScrobbleMinSongDurationKey
import com.metrolist.music.constants.ShowLyricsKey
import com.metrolist.music.constants.ShuffleModeKey
import com.metrolist.music.constants.ShufflePlaylistFirstKey
import com.metrolist.music.constants.SimilarContent
import com.metrolist.music.constants.SkipSilenceEpisodesKey
import com.metrolist.music.constants.SkipSilenceInstantKey
import com.metrolist.music.constants.SkipSilenceKey
import com.metrolist.music.constants.StopMusicOnTaskClearKey
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.Event
import com.metrolist.music.db.entities.FormatEntity
import com.metrolist.music.db.entities.LyricsEntity
import com.metrolist.music.db.entities.PlaylistEntity
import com.metrolist.music.db.entities.RelatedSongMap
import com.metrolist.music.db.entities.Song
import com.metrolist.music.di.DownloadCache
import com.metrolist.music.di.PlayerCache
import com.metrolist.music.eq.EqualizerService
import com.metrolist.music.eq.audio.CustomEqualizerAudioProcessor
import com.metrolist.music.eq.data.EQProfileRepository
import com.metrolist.music.extensions.SilentHandler
import com.metrolist.music.extensions.collect
import com.metrolist.music.extensions.collectLatest
import com.metrolist.music.extensions.currentMetadata
import com.metrolist.music.extensions.findNextMediaItemById
import com.metrolist.music.extensions.mediaItems
import com.metrolist.music.extensions.metadata
import com.metrolist.music.extensions.setOffloadEnabled
import com.metrolist.music.extensions.toEnum
import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.extensions.toPersistQueue
import com.metrolist.music.extensions.toQueue
import com.metrolist.music.lyrics.LyricsHelper
import com.metrolist.music.models.PersistPlayerState
import com.metrolist.music.models.PersistQueue
import com.metrolist.music.models.toMediaMetadata
import com.metrolist.music.playback.alarm.MusicAlarmScheduler
import com.metrolist.music.playback.alarm.MusicAlarmStore
import com.metrolist.music.playback.audio.PlaybackStabilityAudioProcessor
import com.metrolist.music.playback.audio.SilenceDetectorAudioProcessor
import com.metrolist.music.playback.queues.EmptyQueue
import com.metrolist.music.playback.queues.ListQueue
import com.metrolist.music.playback.queues.Queue
import com.metrolist.music.playback.queues.YouTubeQueue
import com.metrolist.music.playback.queues.YouTubePlaylistQueue
import com.metrolist.music.playback.queues.filterExplicit
import com.metrolist.music.playback.queues.filterVideoSongs
import com.metrolist.music.services.DeviceGuard
import com.metrolist.music.services.NowPlayingBridge
import com.metrolist.music.constants.LoudnessLevel
import com.metrolist.music.constants.LoudnessLevelKey
import com.metrolist.music.utils.CoilBitmapLoader
import com.metrolist.music.utils.NetworkConnectivityObserver
import com.metrolist.music.utils.ScrobbleManager
import com.metrolist.music.utils.SyncUtils
import com.metrolist.music.utils.getArtistSeparator
import com.metrolist.music.utils.joinToArtistString
import com.metrolist.music.utils.YTPlayerUtils
import com.metrolist.music.utils.cipher.CipherDeobfuscator
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import com.metrolist.music.utils.reportException
import com.metrolist.music.wallpaper.HomeRingAudioState
import com.metrolist.music.widget.MetrolistWidgetManager
import com.metrolist.music.widget.MusicWidgetReceiver
import com.metrolist.music.widget.PartnerWidgetManager
import com.metrolist.music.widget.PlaylistWidgetReceiver
import com.metrolist.music.ui.utils.resize
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.time.LocalDateTime
import javax.inject.Inject
import kotlin.random.Random
import java.util.Collections

private const val INSTANT_SILENCE_SKIP_STEP_MS = 15_000L
private const val INSTANT_SILENCE_SKIP_SETTLE_MS = 350L

/** Marks a copy the listener lined up themselves (Play next, Add to queue, queue drags); DJ mode leaves these alone (Prism I111). */
private const val DJ_QUEUED_EXTRA = "metrolist.djQueued"

private fun MediaItem.withDjQueuedMark(): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply { putBoolean(DJ_QUEUED_EXTRA, true) }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

private val MediaItem.djQueuedMark: Boolean
    get() = mediaMetadata.extras?.getBoolean(DJ_QUEUED_EXTRA) == true

/**
 * Marks a song the app added by itself at the queue's end (auto load-more). DJ ordering never crosses the first such
 * song: the listener's own queue and the added songs are ordered separately (Prism's autoplay boundary, adapted:
 * here the mark travels with the songs, so queue edits can't stale it).
 */
private const val DJ_AUTOPLAY_EXTRA = "metrolist.autoplay"

private fun MediaItem.withDjAutoplayMark(): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply { putBoolean(DJ_AUTOPLAY_EXTRA, true) }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

private val MediaItem.djAutoplayMark: Boolean
    get() = mediaMetadata.extras?.getBoolean(DJ_AUTOPLAY_EXTRA) == true

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@androidx.annotation.OptIn(UnstableApi::class)
@AndroidEntryPoint
class MusicService :
    MediaLibraryService(),
    Player.Listener,
    PlaybackStatsListener.Callback {
    @Inject
    lateinit var database: MusicDatabase

    @Inject
    lateinit var lyricsHelper: LyricsHelper

    @Inject
    lateinit var syncUtils: SyncUtils

    @Inject
    lateinit var mediaLibrarySessionCallback: MediaLibrarySessionCallback

    @Inject
    lateinit var equalizerService: EqualizerService

    @Inject
    lateinit var eqProfileRepository: EQProfileRepository

    @Inject
    lateinit var widgetManager: MetrolistWidgetManager

    @Inject
    lateinit var listenTogetherManager: com.metrolist.music.listentogether.ListenTogetherManager

    @Inject
    lateinit var playbackProgressTracker: com.metrolist.music.playback.PlaybackProgressTracker

    @Inject
    lateinit var songSharingRepository: com.metrolist.music.social.SongSharingRepository

    @Inject
    lateinit var partnerResolver: com.metrolist.music.social.PartnerResolver

    @Inject
    lateinit var partnerWidgetManager: com.metrolist.music.widget.PartnerWidgetManager

    private lateinit var audioManager: AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var lastAudioFocusState = AudioManager.AUDIOFOCUS_NONE
    private var wasPlayingBeforeAudioFocusLoss = false
    private var hasAudioFocus = false
    private var reentrantFocusGain = false
    private var wasPlayingBeforeVolumeMute = false
    private var isPausedByVolumeMute = false

    // The Mix engine IS the crossfade (Phase 6): this gates engine creation.
    // Listen-Together-gated: false while a room is active (see its collector).
    private var crossfadeEnabled = false

    private var mixEngine: MixEngine? = null

    /** The app screen is up (set from MainActivity): scans pace themselves by where the listener is. */
    @Volatile
    internal var mixAppVisible = false

    private val mixState = MixState()
    private val mixTransitionFx = TransitionFx()
    private val mixEdgeSilence = EdgeSilenceProcessor()
    private val mixSoundProbe = SoundProbe()
    private val mixSoundAligner: SoundAligner by lazy { SoundAligner(mixSoundProbe.ring, scope) }
    private val mixSoundWatch: SoundWatch by lazy { SoundWatch(mixSoundProbe.ring, mixSoundAligner) }

    @Volatile
    private var mixBeatMatchEnabled = false

    @Volatile
    private var mixDjMovesEnabled = false

    internal val mixDj = DjMode()
    private var mixDjJob: Job? = null
    private var mixDjSoonJob: Job? = null
    private var mixDjLead: String? = null

    /** Ids of copies the listener queued themselves; DJ reordering leaves those songs in place (see [djQueuedTest]). */
    private val djUserQueuedIds = mutableSetOf<String>()
    private var mixDjMoving = false
    @Volatile
    private var mixDjFlow = DjFlow.STEADY
    private val djWindow = 40

    @Volatile
    private var mixAutoLengthEnabled = true

    @Volatile
    private var mixCurve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER

    private var mixScanJob: Job? = null

    private val mixTempo: MixTempo by lazy {
        MixTempo(
            context = this,
            dao = database.mixAnalysisDao,
            scope = scope,
            streams = mixStreams,
            local = { id, scratch -> mixLocalAudio(id, scratch) },
            playing = { ::player.isInitialized && player.isPlaying },
            onPhone = { id -> mixCachedWhole(id) },
            cacheBusy = { id -> wholeCachePlanned.contains(id) },
        )
    }

    private val mixTransitionStore: TransitionStore by lazy {
        TransitionStore(database.mixTransitionDao, scope)
    }

    private val mixStreams: MixStreams by lazy { mixStreamsFor(this) }

    private var lastMixTailEq: CustomEqualizerAudioProcessor? = null
    private var crossfadeDuration = 5000f
    private var crossfadeGapless = true
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    /** Dedicated scope for heartbeat broadcasts â€” network awaits here must never block widget updates. */
    /** Dedupe: updateWidgetUI can fire many times per second; broadcast each state change once.
     * Key includes playing-state: resuming the SAME song after launch must still broadcast. */
    @Volatile
    private var lastBroadcastKey: String? = null

    private val heartbeatScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val binder = MusicBinder()

    inner class MusicBinder : Binder() {
        val service: MusicService
            get() = this@MusicService
    }

    private lateinit var connectivityManager: ConnectivityManager
    lateinit var connectivityObserver: NetworkConnectivityObserver
    val waitingForNetworkConnection = MutableStateFlow(false)
    private val isNetworkConnected = MutableStateFlow(false)
    val currentStreamClient = MutableStateFlow<String?>(null)

    private lateinit var audioQuality: com.metrolist.music.constants.AudioQuality

    private var currentQueue: Queue = EmptyQueue
    var queueTitle: String? = null

    /**
     * The local playlist ID of the currently playing queue, if it was built from a local playlist.
     * Used by social playback tracking to detect "To Listen" playlist playback.
     */
    val currentPlaylistId: String?
        get() = currentQueue.sourcePlaylistId

    val currentMediaMetadata = MutableStateFlow<com.metrolist.music.models.MediaMetadata?>(null)
    private val currentSong =
        currentMediaMetadata
            .flatMapLatest { mediaMetadata ->
                database.song(mediaMetadata?.id)
            }.stateIn(scope, SharingStarted.Lazily, null)
    private val currentFormat =
        currentMediaMetadata.flatMapLatest { mediaMetadata ->
            database.format(mediaMetadata?.id)
        }

    lateinit var playerVolume: MutableStateFlow<Float>
    val isMuted = MutableStateFlow(false)
    private val sleepTimerVolumeMultiplier = MutableStateFlow(1f)
    private val audioFocusVolumeMultiplier = MutableStateFlow(1f)

    // True while the Mix engine owns player.volume writes during a blend.
    private val mixOwnsVolume: Boolean
        get() = mixEngine?.ownsVolume == true

    fun toggleMute() {
        val newMutedState = !isMuted.value
        isMuted.value = newMutedState
        applyEffectiveVolume()
    }

    fun setMuted(muted: Boolean) {
        isMuted.value = muted
        applyEffectiveVolume()
    }

    internal fun calculateEffectiveVolume(
        volume: Float = playerVolume.value,
        muted: Boolean = isMuted.value,
        sleepTimerMultiplier: Float = sleepTimerVolumeMultiplier.value,
        focusMultiplier: Float = audioFocusVolumeMultiplier.value,
    ): Float {
        if (muted) return 0f
        return (volume * sleepTimerMultiplier * focusMultiplier).coerceIn(0f, 1f)
    }

    private fun applyEffectiveVolume() {
        if (!::player.isInitialized || mixOwnsVolume) return
        player.volume = calculateEffectiveVolume()
    }

    var sleepTimer: SleepTimer? = null

    @Inject
    @PlayerCache
    lateinit var playerCache: Cache

    @Inject
    @DownloadCache
    lateinit var downloadCache: Cache

    @Inject
    lateinit var downloadUtil: DownloadUtil

    @Inject
    lateinit var beatTransferManager: com.metrolist.music.beattransfer.BeatTransferManager

    lateinit var player: ExoPlayer
        private set
    private var isRunning = false
    private var mediaSession: MediaLibrarySession? = null
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    private val playerInitialized = MutableStateFlow(false)
    val isPlayerReady: kotlinx.coroutines.flow.StateFlow<Boolean> = playerInitialized.asStateFlow()

    // Single batch-read of all DataStore preferences needed during onCreate().
    // Populated once at the very top of onCreate() to replace 15+ individual
    // runBlocking reads that were each blocking the main thread.
    @Volatile
    private var startupPrefs: Preferences? = null

    private val _playerFlow = MutableStateFlow<ExoPlayer?>(null)
    val playerFlow = _playerFlow.asStateFlow()

    private val playerSilenceProcessors = HashMap<Player, SilenceDetectorAudioProcessor>()

    private val instantSilenceSkipEnabled = MutableStateFlow(false)

    private var isAudioEffectSessionOpened = false
    private var openedAudioEffectSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private val playerNormalizationProcessors = HashMap<Player, VolumeNormalizationAudioProcessor>()
    private val playerEqualizerProcessors = HashMap<Player, CustomEqualizerAudioProcessor>()

    private var loudnessSetupJob: Job? = null
    private var loudnessSetupGeneration: Long = 0L

    @Volatile
    private var normalizationEnabledCached: Boolean = false

    @Volatile
    private var loudnessLevelCached: LoudnessLevel = LoudnessLevel.BALANCED

    private var cachedNormalizationGainMb: Int? = null
    private var cachedNormalizationEnabled: Boolean = false

    @Volatile private var discordRpcEnabled = false
    @Volatile private var lastDiscordReconnectAttemptAtMs: Long = 0L
    @Volatile private var discordIntentionalDisconnect = false
    @Volatile private var isScreenOff = false
    private val screenOffHandler = Handler(Looper.getMainLooper())
    private val screenOffTimeout = Runnable {
        Timber.tag("DiscordSvc").i("screenOffTimeout: isPlaying=%s, isReady=%s",
            player.isPlaying, DiscordRpcManager.isReady())
        if (!player.isPlaying && DiscordRpcManager.isReady()) {
            Timber.tag("DiscordSvc").i("screenOffTimeout: disconnecting after long idle")
            discordIntentionalDisconnect = true
            DiscordRpcManager.disconnect()
        }
    }
    private val pauseTimeout = Runnable {
        Timber.tag("DiscordSvc").i("pauseTimeout: isPlaying=%s, isReady=%s",
            player.isPlaying, DiscordRpcManager.isReady())
        if (!player.isPlaying && DiscordRpcManager.isReady()) {
            Timber.tag("DiscordSvc").i("pauseTimeout: disconnecting after 1m paused")
            discordIntentionalDisconnect = true
            DiscordRpcManager.disconnect()
        }
    }
    private var lastPlaybackSpeed = 1.0f

    @Volatile
    private var latestMediaNotification: Notification? = null
    private var foregroundStartCleanupJob: Job? = null

    private var scrobbleManager: ScrobbleManager? = null

    val automixItems = MutableStateFlow<List<MediaItem>>(emptyList())

    // Tracks the original queue size to distinguish original items from auto-added ones
    private var originalQueueSize: Int = 0

    private var consecutivePlaybackErr = 0
    private var retryJob: Job? = null
    private var retryCount = 0
    private var initialBufferRecoveryJob: Job? = null
    private var initialBufferRecoveryAttemptedMediaId: String? = null
    // True only when stopOnError() paused playback purely because of a network outage
    // (waitOnNetworkError exhausting its attempts). Lets triggerRetry() know it's safe â€”
    // and necessary â€” to explicitly resume playback once connectivity returns, rather than
    // leaving the player "prepared but paused" forever.
    private var pausedDueToNetworkError = false
    private var silenceSkipJob: Job? = null

    // Network-wait bookkeeping (upstream #7 gives up waiting: 2 min for a song that never
    // started, 10 min for one that was already playing, then pauses with retry controls).
    private var networkWaitJob: Job? = null
    private var networkWaitStartedAtMs = 0L
    private var networkWaitHadProgress = false

    // Retry counters re-arm only after 30 s of healthy playback of the same song (upstream #7),
    // not on the first STATE_READY — a song that plays 2 s and errors cannot loop forever.
    private var healthyPlaybackResetJob: Job? = null
    private var healthyPlaybackResetMediaId: String? = null

    // Armed by an error handler for the next resolver fetch: from the 2nd retry on, resolve
    // tokenless and exclude the client whose stream just failed. Read and cleared by the
    // resolver's fresh-fetch path; untouched by normal resolution and whole-song prefetch.
    @Volatile
    private var streamRetryTokenless = false
    @Volatile
    private var streamRetryExcludeClient: String? = null

    // Cached preferences to avoid runBlocking DataStore reads in hot paths
    @Volatile
    private var cachedPersistentQueue = true
    @Volatile
    private var cachedAutoplay = true
    @Volatile
    private var cachedDisableLoadMoreWhenRepeatAll = false
    @Volatile
    private var cachedHideExplicit = false
    @Volatile
    private var cachedHideVideoSongs = false
    @Volatile
    private var cachedShufflePlaylistFirst = false
    @Volatile
    private var cachedAutoLoadMore = true
    // Player-construction prefs: read by createExoPlayer() on the main thread during
    // crossfade start, where runBlocking on DataStore would stall audio callbacks.
    @Volatile
    private var cachedAudioOffload = false
    @Volatile
    private var cachedSkipSilence = false
    @Volatile
    private var cachedSkipSilenceEpisodes = false
    @Volatile
    private var cachedSkipSilenceInstant = false
    @Volatile
    private var cachedAudioTrackPlaybackParams = true
    // Resolver hot-path pref: read per resolve per chunk on the loader thread.
    @Volatile
    private var cachedSongCacheEnabled = true
    @Volatile
    private var cachedCacheWholeSong = true
    @Volatile
    private var cachedCacheWholeSongOnCellular = false
    // contentLength memo for the resolver's cache-completeness probe, keyed by
    // songUrlCache generation so any invalidate() auto-misses. Nulls are never
    // memoized (falls back to the Room read and self-heals after a fetch).
    private val contentLengthMemo = HashMap<String, Pair<Long, Long>>()

    // URL cache for stream URLs - class-level so it can be invalidated on errors
    private val songUrlCache = StreamUrlCache()

    // Next-track stream prefetch job. Warms songUrlCache for upcoming items on
    // Dispatchers.IO only — sequential, low-bandwidth (player-API JSON, no audio
    // bytes), and never touches player state, so it cannot disturb the playing song.
    // Cancelled and restarted on every track change; only the latest run survives.
    private var streamWarmJob: Job? = null

    // Whole-song caching while playing: per-track job that finishes the current song into the
    // player cache after it has played a third, and pre-caches the next two. [wholeCachePlanned]
    // holds the ids this session still intends to fetch (pending or in flight) so DJ/Mix scans
    // wait for that one fetch instead of downloading the same song again for a scan.
    private var wholeCacheJob: Job? = null
    private val wholeCachePlanned = Collections.synchronizedSet(mutableSetOf<String>())
    private val wholeCacheInFlight = Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile
    private var activeWholeCacheWriter: CacheWriter? = null

    // Tracks mediaIds for which a recoverSong() coroutine is currently in flight.
    //
    // resolveDataSpec() (createDataSourceFactory()) calls recoverSong() on every
    // dataSpec/chunk resolution, not just once per song. For a song cached a long
    // time ago the cache index can be fragmented into many small CacheSpans
    // (interrupted downloads, LeastRecentlyUsedCacheEvictor reclaiming arbitrary
    // spans), so a single playback can re-resolve dozens or hundreds of times in a
    // very short window. Without this guard, every single resolve would launch its
    // own coroutine doing a Room read + a hop to Dispatchers.Main + a Room
    // transaction â€” all redundant, since they all converge on the same mediaId and
    // mostly no-op. If those launches outpace how fast they can drain (e.g. the
    // Main thread is busy with playback/UI work), dozens of them pile up in memory
    // at once, which is enough to blow past this app's heap limit on low-RAM
    // devices and surface as an OutOfMemoryError that looks like a leak.
    //
    // This set makes recoverSong() effectively a no-op while a call for the same
    // mediaId is already running, so at most one is ever in flight per song.
    private val recoveringSongs = Collections.synchronizedSet(mutableSetOf<String>())

    private val sessionKey
        get() = YouTube.dataSyncId.takeIf { !it.isNullOrBlank() }
            ?: YouTube.visitorData.takeIf { !it.isNullOrBlank() }
            ?: ""

    private fun cacheKey(mediaId: String) = "${sessionKey}:$mediaId"

    private val playbackUrlCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(0, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean {
                return size > 500
            }
        }
    )

    // Flag to bypass cache when quality changes - forces fresh stream fetch
    private val bypassCacheForQualityChange = Collections.synchronizedSet(mutableSetOf<String>())

    private var currentMediaIdRetryCount = mutableMapOf<String, Int>()
    private val MAX_RETRY_PER_SONG = 3
    private val RETRY_DELAY_MS = 1000L

    // Track failed songs to prevent infinite retry loops
    private val recentlyFailedSongs = mutableSetOf<String>()
    private var failedSongsClearJob: Job? = null

    var castConnectionHandler: CastConnectionHandler? = null
        private set

    private val screenStateReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        isScreenOff = true
                        Timber.tag("DiscordSvc").i("SCREEN_OFF: cancelling pause timeout, delaying disconnect 10m")
                        screenOffHandler.removeCallbacks(pauseTimeout)
                        screenOffHandler.postDelayed(screenOffTimeout, 600_000)
                    }

                    Intent.ACTION_SCREEN_ON -> {
                        isScreenOff = false
                        Timber.tag("DiscordSvc").i("SCREEN_ON: removing disconnect delay")
                        screenOffHandler.removeCallbacks(screenOffTimeout)
                        screenOffHandler.removeCallbacks(pauseTimeout)
                        discordIntentionalDisconnect = false
                        syncDiscordState()
                    }
                }
            }
        }

    private val audioDeviceCallback =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                super.onAudioDevicesAdded(addedDevices)
                val hasBluetooth =
                    addedDevices?.any {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    } == true

                if (hasBluetooth) {
                    if (dataStore.get(ResumeOnBluetoothConnectKey, false)) {
                        if (player.playbackState == Player.STATE_READY && !player.isPlaying) {
                            player.play()
                        }
                    }
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        shutdownDeferred = kotlinx.coroutines.CompletableDeferred<Unit>()
        NowPlayingBridge.refresh(this)

        setListener(
            object : MediaSessionService.Listener {
                override fun onForegroundServiceStartNotAllowedException() {
                    handleForegroundServiceStartNotAllowed(null)
                }
            },
        )

        playerInitialized.value = false

        // Call startForeground() as early as possible to satisfy the
        // 5-second timeout imposed by Context.startForegroundService().
        // On some OEMs (e.g. MIUI), even a DataStore read can be slow
        // enough to miss the window, so we promote before any I/O.
        ensureForegroundChannelExists()
        if (!ensureStartedAsForegroundOrStop()) {
            return
        }

        // Read ALL startup preferences in one shot so that subsequent code
        // never calls dataStore.get() (which does runBlocking internally).
        // This consolidates ~15 main-thread-blocking DataStore reads into 1.
        startupPrefs = runBlocking(Dispatchers.IO) { dataStore.data.first() }

        // 3. Connect the processor to the service
        // handled in createExoPlayer

        seedLoudnessCacheFromPrefs()

        // An idle session with a restored queue but no current song renders as a blank "is running" card.
        setShowNotificationForIdlePlayer(MediaSessionService.SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)

        val defaultMediaNotificationProvider =
            DefaultMediaNotificationProvider(
                this,
                { NOTIFICATION_ID },
                CHANNEL_ID,
                R.string.music_player,
            ).apply {
                setSmallIcon(R.drawable.small_icon)
            }

        setMediaNotificationProvider(
            object : MediaNotification.Provider {
                override fun createNotification(
                    mediaSession: MediaSession,
                    mediaButtonPreferences: ImmutableList<CommandButton>,
                    actionFactory: MediaNotification.ActionFactory,
                    onNotificationChangedCallback: MediaNotification.Provider.Callback,
                ): MediaNotification {
                    val trackingCallback =
                        MediaNotification.Provider.Callback { notification ->
                            val promoted = notification.promoteIfPlaying(mediaSession)
                            latestMediaNotification = promoted.notification
                            onNotificationChangedCallback.onNotificationChanged(promoted)
                        }

                    return defaultMediaNotificationProvider
                        .createNotification(
                            mediaSession,
                            mediaButtonPreferences,
                            actionFactory,
                            trackingCallback,
                        ).promoteIfPlaying(mediaSession)
                        .also { mediaNotification ->
                            latestMediaNotification = mediaNotification.notification
                        }
                }

                override fun handleCustomCommand(
                    session: MediaSession,
                    action: String,
                    extras: Bundle,
                ): Boolean = defaultMediaNotificationProvider.handleCustomCommand(session, action, extras)

                override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
                    defaultMediaNotificationProvider.notificationChannelInfo
            },
        )
        player = createExoPlayer(prefs = startupPrefs!!)
        player.addListener(this@MusicService)
        sleepTimer =
            SleepTimer(scope, player) { multiplier ->
                sleepTimerVolumeMultiplier.value = multiplier
            }
        player.addListener(sleepTimer!!)

        playerInitialized.value = true
        Timber.tag(TAG).d("Player successfully initialized")

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        setupAudioFocusRequest()

        mediaLibrarySessionCallback.apply {
            service = this@MusicService
            toggleLike = ::toggleLike
            toggleStartRadio = ::toggleStartRadio
            toggleLibrary = ::toggleLibrary
            addToTargetPlaylist = ::addToTargetPlaylist
        }
        mediaSession =
            MediaLibrarySession
                .Builder(this, player, mediaLibrarySessionCallback)
                .setSessionActivity(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        },
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).setBitmapLoader(CoilBitmapLoader(this, scope))
                .build()
                .also(::addSession)
        player.repeatMode = startupPrefs!![RepeatModeKey] ?: REPEAT_MODE_OFF

        if (startupPrefs!![RememberShuffleAndRepeatKey] ?: true) {
            player.shuffleModeEnabled = startupPrefs!![ShuffleModeKey] ?: false
        }
        applySkipSilence()

        // Scan pacing ([BackgroundBudget], Prism #373): how much processor scans may take depends on where the
        // listener is — full on screen, a core's worth while music plays out of sight, then waiting.
        BackgroundBudget.where = {
            when {
                mixAppVisible -> BackgroundBudget.Where.ON_SCREEN
                player.isPlaying -> BackgroundBudget.Where.PLAYING
                else -> BackgroundBudget.Where.AWAY
            }
        }
        val mixLowRam =
            (getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
        MixTempo.slowPhone = {
            MixTempo.isSlowPhone(Runtime.getRuntime().availableProcessors(), mixLowRam, false)
        }

        // Keep a connected controller so that notification works
        val sessionToken = SessionToken(this, ComponentName(this, MusicService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture?.addListener({
            try {
                controllerFuture?.get()
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Failed to initialize MediaController")
                controllerFuture = null
                stopSelf()
            }
        }, MoreExecutors.directExecutor())

        connectivityManager = getSystemService()!!
        connectivityObserver = NetworkConnectivityObserver(this)

        val screenStateFilter =
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
        registerReceiver(screenStateReceiver, screenStateFilter)

        audioManager.registerAudioDeviceCallback(audioDeviceCallback, null)

        audioQuality = startupPrefs!![AudioQualityKey]?.let { value ->
            if (value == "VERY_HIGH") com.metrolist.music.constants.AudioQuality.HIGH
            else com.metrolist.music.constants.AudioQuality.entries.find { it.name == value }
        } ?: com.metrolist.music.constants.AudioQuality.AUTO
        playerVolume = MutableStateFlow((startupPrefs!![PlayerVolumeKey] ?: 1f).coerceIn(0f, 1f))

        initializeCast()

        // Collecting this flow activates the internal map that updates lyricsProviders in LyricsHelper
        lyricsHelper.preferred.collectLatest(scope) {}

        // 4. Watch for EQ profile changes
        scope.launch {
            eqProfileRepository.activeProfile.collect { profile ->
                if (profile != null) {
                    val result = equalizerService.applyProfile(profile)
                    if (result.isSuccess && player.playbackState == Player.STATE_READY && player.isPlaying) {
                        // Instant update: flush buffers and seek slightly to re-process audio
                        player.seekTo(player.currentPosition)
                    }
                } else {
                    equalizerService.disable()
                    if (player.playbackState == Player.STATE_READY && player.isPlaying) {
                        player.seekTo(player.currentPosition)
                    }
                }
            }
        }

        scope.launch {
            connectivityObserver.networkStatus.collect { isConnected ->
                isNetworkConnected.value = isConnected
                if (isConnected && waitingForNetworkConnection.value) {
                    triggerRetry()
                }
                if (isConnected && DiscordRpcManager.isReady()) {
                    Timber.tag("DiscordSvc").i("Network reconnected, syncing RPC")
                    syncDiscordState()
                }
            }
        }

        // Watch for audio quality setting changes
        var isFirstQualityEmit = true
        scope.launch {
            dataStore.data
                .map {
                    it[AudioQualityKey]?.let { value ->
                        if (value == "VERY_HIGH") com.metrolist.music.constants.AudioQuality.HIGH
                        else com.metrolist.music.constants.AudioQuality.entries.find { it.name == value }
                    } ?: com.metrolist.music.constants.AudioQuality.AUTO
                }.distinctUntilChanged()
                .collect { newQuality ->
                    val oldQuality = audioQuality
                    audioQuality = newQuality

                    if (isFirstQualityEmit) {
                        isFirstQualityEmit = false
                        Timber.tag(TAG).i("QUALITY INIT: $newQuality")
                        return@collect
                    }

                    Timber.tag(TAG).i("QUALITY CHANGED: $oldQuality -> $newQuality")

                    val mediaId = player.currentMediaItem?.mediaId ?: return@collect
                    val currentPosition = player.currentPosition
                    val wasPlaying = player.isPlaying
                    val currentIndex = player.currentMediaItemIndex

                    Timber.tag(TAG).i("RELOADING STREAM: $mediaId at position ${currentPosition}ms")

                    songUrlCache.invalidate(mediaId)

                    // CRITICAL: Clear caches synchronously to prevent format parsing errors
                    runBlocking(Dispatchers.IO) {
                        try {
                            playerCache.removeResource(mediaId)
                            downloadCache.removeResource(mediaId)
                            Timber.tag(TAG).d("Cleared player and download cache for $mediaId")
                        } catch (e: Exception) {
                            Timber.tag(TAG).e(e, "Failed to clear cache for $mediaId")
                        }
                    }

                    // Set bypass flag so resolver skips cache checks
                    bypassCacheForQualityChange.add(mediaId)
                    Timber.tag(TAG).d("Set bypass cache flag for $mediaId")

                    player.stop()
                    player.seekTo(currentIndex, currentPosition)
                    player.prepare()
                    if (wasPlaying) {
                        player.play()
                    }
                }
        }

        combine(
            playerVolume,
            isMuted,
            sleepTimerVolumeMultiplier,
            audioFocusVolumeMultiplier,
        ) { volume, muted, timerMultiplier, focusMultiplier ->
            calculateEffectiveVolume(
                volume = volume,
                muted = muted,
                sleepTimerMultiplier = timerMultiplier,
                focusMultiplier = focusMultiplier,
            )
        }.collectLatest(scope) {
            if (!mixOwnsVolume) {
                player.volume = it
            }
        }

        playerVolume.debounce(1000).collect(scope) { volume ->
            safeDataStoreEdit { settings ->
                settings[PlayerVolumeKey] = volume
            }
        }

        currentSong.debounce(1000).collect(scope) { song ->
            // Guarded per-emission: any throw here would cancel this collector PERMANENTLY,
            // silently freezing widgets and the partner heartbeat for the rest of the session.
            runCatching {
                updateNotification()
                updateWidgetUI(player.isPlaying)
            }.onFailure { Timber.e(it, "song-change widget/status update failed") }
        }

        combine(
            currentMediaMetadata.distinctUntilChangedBy { it?.id },
            dataStore.data.map { it[ShowLyricsKey] ?: false }.distinctUntilChanged(),
        ) { mediaMetadata, showLyrics ->
            mediaMetadata to showLyrics
        }.collectLatest(scope) { (mediaMetadata, showLyrics) ->
            if (showLyrics && mediaMetadata != null && database
                    .lyricsOnce(mediaMetadata.id) == null
            ) {
                // LyricsHelper persists the song's one lyrics row itself; nothing to upsert here.
                lyricsHelper.getLyrics(mediaMetadata)
            }
        }

        dataStore.data
            .map {
                Triple(
                    it[SkipSilenceKey] ?: false,
                    it[SkipSilenceInstantKey] ?: false,
                    // Episodes follow the song switch until their own is ever set (the one switch used to cover both).
                    it[SkipSilenceEpisodesKey] ?: it[SkipSilenceKey] ?: false,
                )
            }
            .distinctUntilChanged()
            .collectLatest(scope) { (skipSilence, instantSkip, episodesSkip) ->
                cachedSkipSilence = skipSilence
                cachedSkipSilenceEpisodes = episodesSkip
                applySkipSilence()

                val enableInstant = skipSilence && instantSkip
                instantSilenceSkipEnabled.value = enableInstant

                playerSilenceProcessors.values.forEach { processor ->
                    processor.instantModeEnabled = enableInstant
                    if (!enableInstant) {
                        processor.resetTracking()
                    }
                }

                if (!enableInstant) {
                    silenceSkipJob?.cancel()
                }
            }

        // Joining/leaving a Listen Together room turns song trimming off/on (the others must hear the same song).
        scope.launch { listenTogetherManager.roomState.collect { applySkipSilence() } }

        combine(
            currentFormat,
            dataStore.data
                .map { it[AudioNormalizationKey] ?: true }
                .distinctUntilChanged(),
            dataStore.data
                .map { prefs -> prefs[LoudnessLevelKey].toEnum(LoudnessLevel.BALANCED) }
                .distinctUntilChanged(),
        ) { format, normalizeAudio, loudnessLevel ->
            Triple(format, normalizeAudio, loudnessLevel)
        }.collectLatest(scope) { (format, normalizeAudio, loudnessLevel) ->
            normalizationEnabledCached = normalizeAudio
            loudnessLevelCached = loudnessLevel
            setupAudioNormalization()
        }

        combine(
            dataStore.data.map { it[AudioOffload] ?: false },
            dataStore.data.map { it[CrossfadeEnabledKey] ?: false },
        ) { offloadPref, crossfadeEnabled ->
            // Force disable offload while crossfades are on to prevent volume ramp issues
            if (crossfadeEnabled) false else offloadPref
        }.distinctUntilChanged()
            .collectLatest(scope) { useOffload ->
                player.setOffloadEnabled(useOffload)
            }

        dataStore.data
            .map { it[MixBeatMatchKey] ?: false }
            .distinctUntilChanged()
            .collectLatest(scope) { mixBeatMatchEnabled = it }

        dataStore.data
            .map { it[MixDjMovesKey] ?: false }
            .distinctUntilChanged()
            .collectLatest(scope) { mixDjMovesEnabled = it }

        scope.launch { mixDj.rescan.drop(1).collect { if (mixDj.onNow) djAhead() } }
        scope.launch { mixDj.newSets.drop(1).collect { djNewSet() } }

        // Beat-stream relay config (CoverBassPulse outputs -> Linux beatbridge over UDP).
        // Registered BEFORE the long-running onCreate collectors below (Discord, Last.fm,
        // crossfade): several of those suspend indefinitely inside their collect handlers
        // (e.g. waiting out a blend before recreating the player), which would otherwise
        // starve this collector and leave streaming permanently unconfigured.
        scope.launch {
            dataStore.data
                .map {
                    Triple(
                        it[BeatStreamEnabledKey] ?: false,
                        it[BeatStreamHostKey],
                        it[BeatStreamPortKey] ?: BeatStreamer.DEFAULT_PORT,
                    )
                }
                .distinctUntilChanged()
                .collect { (enabled, host, port) -> BeatStreamer.configure(enabled, host, port) }
        }

        // Beat transfer (phone-to-phone): receive-service eligibility while enabled.
        // Registered beside BeatStreamer so a suspended collector cannot starve it.
        beatTransferManager.host = com.metrolist.music.beattransfer.BeatMetrolistHost(this)
        scope.launch {
            dataStore.data
                .map { it[com.metrolist.music.constants.BeatTransferEnabledKey] ?: false }
                .distinctUntilChanged()
                .collect { enabled ->
                    if (enabled) {
                        com.metrolist.music.beattransfer.BeatReceiveService.start(this@MusicService)
                    } else {
                        beatTransferManager.closePairingWindow()
                        com.metrolist.music.beattransfer.BeatReceiveService.stop(this@MusicService)
                    }
                }
        }

        dataStore.data
            .map { it[MixAutoLengthKey] ?: true }
            .distinctUntilChanged()
            .collectLatest(scope) { mixAutoLengthEnabled = it }

        dataStore.data
            .map { it[MixCurveKey] ?: 0 }
            .distinctUntilChanged()
            .collectLatest(scope) { ordinal ->
                mixCurve = CrossfadeCurve.entries.getOrElse(ordinal) { CrossfadeCurve.EQUAL_POWER }
            }

        dataStore.data
            .map { it[MixDjFlowKey] }
            .distinctUntilChanged()
            .collectLatest(scope) { name ->
                // No immediate re-order: the new flow applies from the next song on.
                mixDjFlow = name?.let { runCatching { DjFlow.valueOf(it) }.getOrNull() } ?: DjFlow.STEADY
            }

        var isFirstAudioTrackParamsEmit = true
        dataStore.data
            .map { it[AudioTrackPlaybackParamsKey] ?: true }
            .distinctUntilChanged()
            .collectLatest(scope) { useAudioTrackParams ->
                if (isFirstAudioTrackParamsEmit) {
                    isFirstAudioTrackParamsEmit = false
                    return@collectLatest
                }

                Timber.tag("MusicService").i("AudioTrackPlaybackParams changed to: $useAudioTrackParams")

                // Recreating the player mid-blend orphans the tail player; wait it out.
                while (mixEngine?.blending == true) {
                    delay(200)
                }
                recreateMainPlayer()
            }

        DjPrescanWorker.schedule(this)

        // Leftover Mix scan scratch files from a killed process (Prism has no sweep; fork addition).
        cacheDir.listFiles()?.filter { it.name.startsWith("mix_") || it.name.startsWith("djq_") }?.forEach { it.delete() }

        // Initialize Discord RPC manager (rehydrates token, reconnects gateway)
        if (!DiscordRpcManager.isInitialized()) {
            DiscordRpcManager.init(this@MusicService)
        }

        dataStore.data
            .map { it[EnableDiscordRPCKey] ?: true }
            .debounce(300)
            .distinctUntilChanged()
            .collect(scope) { enabled ->
                Timber.tag("DiscordSvc").i("RPC toggle: enabled=%s, isReady=%s, hasToken=%s",
                    enabled, DiscordRpcManager.isReady(), DiscordRpcManager.getAccessToken() != null)
                discordRpcEnabled = enabled
                if (enabled) {
                    discordIntentionalDisconnect = false
                    if (DiscordRpcManager.isReady()) {
                        Timber.tag("DiscordSvc").i("RPC toggle: already ready, syncing RPC")
                        syncDiscordState()
                    } else if (DiscordRpcManager.getAccessToken() != null) {
                        Timber.tag("DiscordSvc").i("RPC toggle: not ready but has token, reconnecting")
                        scope.launch(Dispatchers.IO) {
                            if (!DiscordRpcManager.isInitialized()) {
                                Timber.tag("DiscordSvc").i("RPC toggle: initializing")
                                DiscordRpcManager.init(this@MusicService)
                            }
                            DiscordRpcManager.reconnectWithToken(DiscordRpcManager.getAccessToken()!!)
                        }
                    } else {
                        Timber.tag("DiscordSvc").w("RPC toggle: enabled but no token and not ready")
                    }
                } else if (DiscordRpcManager.isReady()) {
                    Timber.tag("DiscordSvc").i("RPC toggle: disabled, disconnecting")
                    scope.launch(Dispatchers.IO) {
                        DiscordRpcManager.disconnect()
                    }
                }
            }

        DiscordRpcManager.accessTokenFlow.collectLatest(scope) { token ->
                Timber.tag("DiscordSvc").i("Token change: hasToken=%s, initialized=%s, authorized=%s, enabled=%s",
                    token != null, DiscordRpcManager.isInitialized(), DiscordRpcManager.isAuthorized(), discordRpcEnabled)
                if (token == null) {
                    if (DiscordRpcManager.isReady()) {
                        Timber.tag("DiscordSvc").i("Token change: empty token, disconnecting")
                        DiscordRpcManager.disconnect()
                    }
                    return@collectLatest
                }
                if (!discordRpcEnabled) {
                    Timber.tag("DiscordSvc").i("Token change: RPC disabled, skipping reconnect")
                    return@collectLatest
                }
                if (!DiscordRpcManager.isInitialized()) {
                    Timber.tag("DiscordSvc").i("Token change: initializing")
                    DiscordRpcManager.init(this@MusicService)
                }
                if (!DiscordRpcManager.isAuthorized()) {
                    Timber.tag("DiscordSvc").i("Token change: reconnecting with token")
                    DiscordRpcManager.reconnectWithToken(token)
                } else {
                    Timber.tag("DiscordSvc").i("Token change: already authorized, skipping reconnect")
                }
            }

        scope.launch {
            DiscordRpcManager.connectionStatus.collect { status ->
                Timber.tag("DiscordSvc").i("Status change: %s (discordRpcEnabled=%s, playing=%s)",
                    status, discordRpcEnabled, player.isPlaying)
                if (status == DiscordRpcManager.Status.Connected && discordRpcEnabled) {
                    Timber.tag("DiscordSvc").i("Status change: connected, syncing RPC")
                    syncDiscordState()
                }
            }
        }

        scope.launch {
            DiscordRpcManager.settingsChanged.collect {
                if (discordRpcEnabled && DiscordRpcManager.isReady()) {
                    Timber.tag("DiscordSvc").i("Settings changed, syncing RPC")
                    syncDiscordState()
                }
            }
        }

        scope.launch {
            while (isActive) {
                delay(5_000)
                Timber.tag("DiscordSvc").v("polling: periodic syncDiscordState tick")
                syncDiscordState()
            }
        }

        dataStore.data
            .map { it[EnableLastFMScrobblingKey] ?: false }
            .debounce(300)
            .distinctUntilChanged()
            .collect(scope) { enabled ->
                if (enabled && scrobbleManager == null) {
                    val delayPercent = dataStore.get(ScrobbleDelayPercentKey, LastFM.DEFAULT_SCROBBLE_DELAY_PERCENT)
                    val minSongDuration =
                        dataStore.get(ScrobbleMinSongDurationKey, LastFM.DEFAULT_SCROBBLE_MIN_SONG_DURATION)
                    val delaySeconds = dataStore.get(ScrobbleDelaySecondsKey, LastFM.DEFAULT_SCROBBLE_DELAY_SECONDS)
                    scrobbleManager =
                        ScrobbleManager(
                            scope,
                            minSongDuration = minSongDuration,
                            scrobbleDelayPercent = delayPercent,
                            scrobbleDelaySeconds = delaySeconds,
                        )
                    scrobbleManager?.useNowPlaying = dataStore.get(LastFMUseNowPlaying, false)
                } else if (!enabled && scrobbleManager != null) {
                    scrobbleManager?.destroy()
                    scrobbleManager = null
                }
            }

        dataStore.data
            .map { it[LastFMUseNowPlaying] ?: false }
            .distinctUntilChanged()
            .collectLatest(scope) {
                scrobbleManager?.useNowPlaying = it
            }

        dataStore.data
            .map { prefs ->
                Triple(
                    prefs[ScrobbleDelayPercentKey] ?: LastFM.DEFAULT_SCROBBLE_DELAY_PERCENT,
                    prefs[ScrobbleMinSongDurationKey] ?: LastFM.DEFAULT_SCROBBLE_MIN_SONG_DURATION,
                    prefs[ScrobbleDelaySecondsKey] ?: LastFM.DEFAULT_SCROBBLE_DELAY_SECONDS,
                )
            }.distinctUntilChanged()
            .collect(scope) { (delayPercent, minSongDuration, delaySeconds) ->
                scrobbleManager?.let {
                    it.scrobbleDelayPercent = delayPercent
                    it.minSongDuration = minSongDuration
                    it.scrobbleDelaySeconds = delaySeconds
                }
            }

        var firstCrossfadeEmit = true
        combine(
            dataStore.data.map { prefs ->
                Triple(
                    prefs[CrossfadeEnabledKey] ?: false,
                    prefs[CrossfadeDurationKey] ?: 5f,
                    prefs[CrossfadeGaplessKey] ?: true,
                )
            },
            listenTogetherManager.roomState,
        ) { (enabled, duration, gapless), roomState ->
            Triple(enabled && roomState == null, duration, gapless)
        }.distinctUntilChanged()
            .collect(scope) { (enabled, duration, gapless) ->
                val wasEnabled = crossfadeEnabled
                crossfadeEnabled = enabled
                crossfadeDuration = duration * 1000f // Convert to ms
                crossfadeGapless = gapless
                if (!enabled) {
                    if (wasEnabled) {
                        releaseMixEngine()
                        // The running player was built for the engine (AudioTrack params
                        // off); rebuild it so the hardware-audio setting applies again.
                        // Skipped when a Listen Together room caused this flip (there the
                        // local player isn't in charge) or the setting itself is already off.
                        if (
                            listenTogetherManager.roomState.value == null &&
                            cachedAudioTrackPlaybackParams
                        ) {
                            recreateMainPlayer()
                        }
                    }
                } else if (!wasEnabled && !firstCrossfadeEmit) {
                    // Crossfade just turned on (pref flip, or Listen Together ended):
                    // the running player predates the engine, so its AudioTrack
                    // params setting is wrong for blends (see createExoPlayer).
                    // Recreate it; recreateMainPlayer also restarts the engine.
                    // The first emission is exempt: the startup player already
                    // used these prefs.
                    while (mixEngine?.blending == true) {
                        delay(200)
                    }
                    recreateMainPlayer()
                } else {
                    ensureMixEngine()
                }
                firstCrossfadeEmit = false
            }

        // Observe and cache common preferences to avoid runBlocking reads in playback callbacks
        scope.launch {
            dataStore.data.map { it[PersistentQueueKey] ?: true }.distinctUntilChanged().collect { cachedPersistentQueue = it }
        }
        scope.launch {
            dataStore.data.map { it[AutoplayKey] ?: true }.distinctUntilChanged().collect { cachedAutoplay = it }
        }
        scope.launch {
            dataStore.data.map { it[DisableLoadMoreWhenRepeatAllKey] ?: false }.distinctUntilChanged().collect { cachedDisableLoadMoreWhenRepeatAll = it }
        }
        scope.launch {
            dataStore.data.map { it[HideExplicitKey] ?: false }.distinctUntilChanged().collect { cachedHideExplicit = it }
        }
        scope.launch {
            dataStore.data.map { it[HideVideoSongsKey] ?: false }.distinctUntilChanged().collect { cachedHideVideoSongs = it }
        }
        scope.launch {
            dataStore.data.map { it[ShufflePlaylistFirstKey] ?: false }.distinctUntilChanged().collect { cachedShufflePlaylistFirst = it }
        }
        scope.launch {
            dataStore.data.map { it[AutoLoadMoreKey] ?: true }.distinctUntilChanged().collect { cachedAutoLoadMore = it }
        }
        scope.launch {
            dataStore.data.map { it[AudioOffload] ?: false }.distinctUntilChanged().collect { cachedAudioOffload = it }
        }
        scope.launch {
            dataStore.data.map { it[SkipSilenceKey] ?: false }.distinctUntilChanged().collect { cachedSkipSilence = it }
        }
        scope.launch {
            dataStore.data.map { it[SkipSilenceInstantKey] ?: false }.distinctUntilChanged().collect { cachedSkipSilenceInstant = it }
        }
        scope.launch {
            dataStore.data.map { it[AudioTrackPlaybackParamsKey] ?: true }.distinctUntilChanged().collect { cachedAudioTrackPlaybackParams = it }
        }
        scope.launch {
            dataStore.data.map { it[EnableSongCacheKey] ?: true }.distinctUntilChanged().collect { cachedSongCacheEnabled = it }
        }
        scope.launch {
            dataStore.data.map { it[CacheWholeSongWhilePlayingKey] ?: true }.distinctUntilChanged().collect { cachedCacheWholeSong = it }
        }
        scope.launch {
            dataStore.data.map { it[CacheWholeSongOnCellularKey] ?: false }.distinctUntilChanged().collect { cachedCacheWholeSongOnCellular = it }
        }
        // Keep YTPlayerUtils in sync with the stream source toggles (Settings â†’ Stream sources).
        // Map to the derived set + distinctUntilChanged so an unrelated preference write doesn't
        // rebuild the set and rewrite the @Volatile field on every DataStore emission.
        scope.launch {
            dataStore.data
                .map { prefs ->
                    buildSet {
                        if (prefs[StreamSourceWebRemixKey] == false) add("WEB_REMIX")
                        if (prefs[StreamSourceTVHTML5Key] == false) add("TVHTML5")
                        if (prefs[StreamSourceAndroidVRKey] == false) add("ANDROID_VR")
                        if (prefs[StreamSourceVisionOSKey] == false) add("VISIONOS")
                        if (prefs[StreamSourceWebCreatorKey] == false) add("WEB_CREATOR")
                    }
                }
                .distinctUntilChanged()
                .collect { YTPlayerUtils.disabledStreamClients = it }
        }

        // Membership read from the last account-menu refresh (upstream #6790); YTPlayerUtils
        // matches its session fingerprint before trusting it.
        scope.launch {
            dataStore.data
                .map { it[MusicMembershipKey] }
                .distinctUntilChanged()
                .collect { YTPlayerUtils.musicMembershipState = it }
        }

        if (startupPrefs!![PersistentQueueKey] ?: true) {
            val queueFile = filesDir.resolve(PERSISTENT_QUEUE_FILE)
            if (queueFile.exists()) {
                runCatching {
                    queueFile.inputStream().use { fis ->
                        ObjectInputStream(fis).use { oos ->
                            oos.readObject() as PersistQueue
                        }
                    }
                }.onSuccess { queue ->
                    runCatching {
                        val restoredQueue = queue.toQueue()
                        scope.launch {
                            playerInitialized.first { it }
                            if (isActive) {
                                playQueue(
                                    queue = restoredQueue,
                                    playWhenReady = false,
                                    restoringQueue = true,
                                )
                            }
                        }
                    }.onFailure { error ->
                        Timber.tag(TAG).w(error, "Failed to restore persisted queue, clearing data")
                        clearPersistedQueueFiles()
                    }
                }.onFailure { error ->
                    Timber.tag(TAG).w(error, "Failed to read persisted queue, clearing data")
                    clearPersistedQueueFiles()
                }
            }

            val automixFile = filesDir.resolve(PERSISTENT_AUTOMIX_FILE)
            if (automixFile.exists()) {
                runCatching {
                    automixFile.inputStream().use { fis ->
                        ObjectInputStream(fis).use { oos ->
                            oos.readObject() as PersistQueue
                        }
                    }
                }.onSuccess { queue ->
                    runCatching {
                        automixItems.value = queue.items.map { it.toMediaItem() }
                    }.onFailure { error ->
                        Timber.tag(TAG).w(error, "Failed to restore automix queue, clearing data")
                        clearPersistedQueueFiles()
                    }
                }.onFailure { error ->
                    Timber.tag(TAG).w(error, "Failed to read automix queue, clearing data")
                    clearPersistedQueueFiles()
                }
            }

            val playerStateFile = filesDir.resolve(PERSISTENT_PLAYER_STATE_FILE)
            if (playerStateFile.exists()) {
                runCatching {
                    playerStateFile.inputStream().use { fis ->
                        ObjectInputStream(fis).use { oos ->
                            oos.readObject() as PersistPlayerState
                        }
                    }
                }.onSuccess { playerState ->
                    scope.launch {
                        delay(1000) // Wait for queue to be loaded
                        // Don't restore repeat/shuffle from playerState as they are already set from DataStore (source of truth)
                        // player.repeatMode = playerState.repeatMode
                        // player.shuffleModeEnabled = playerState.shuffleModeEnabled
                        playerVolume.value = playerState.volume

                        if (playerState.currentMediaItemIndex < player.mediaItemCount) {
                            player.seekTo(playerState.currentMediaItemIndex, playerState.currentPosition)
                        }
                    }
                }.onFailure { error ->
                    Timber.tag(TAG).w(error, "Failed to read player state, clearing data")
                    clearPersistedQueueFiles()
                }
            }
        }

        // Save queue periodically to prevent queue loss from crash or force kill
        scope.launch {
            while (isActive) {
                delay(15.seconds)
                if (cachedPersistentQueue) {
                    saveQueueToDisk()
                }
                val currentMetadata = player.currentMediaItem?.metadata
                if (currentMetadata?.isEpisode == true && player.isPlaying && player.currentPosition > 0) {
                    previousEpisodePosition = player.currentPosition
                    saveEpisodePosition(currentMetadata.id, player.currentPosition)
                }
            }
        }

        scope.launch {
            while (isActive) {
                delay(10.seconds)
                if (cachedPersistentQueue && player.isPlaying) {
                    saveQueueToDisk()
                }
            }
        }

        // Social playback tracking: poll progress every second for To Listen milestone handling
        scope.launch {
            while (isActive) {
                delay(1000)
                NowPlayingBridge.refresh(this@MusicService)
                // Skip social playback tracking during Listen Together sessions to avoid conflicts
                if (!listenTogetherManager.isInRoom) {
                    playbackProgressTracker.trackProgress(player, scope, currentPlaylistId)
                }
            }
        }
    }

    /**
     * Skip silence for what's playing: songs only lose the silence at their very start and end (the edge trimmer in
     * the chain, Prism #210); podcast episodes keep Media3's skipper, which shortens pauses inside them.
     * Neither runs in a Listen Together room (what's skipped here would put this player ahead of the others).
     */
    private fun applySkipSilence() {
        if (!::player.isInitialized) return
        val alone = !::listenTogetherManager.isInitialized || listenTogetherManager.roomState.value == null
        mixEdgeSilence.enabled = cachedSkipSilence && alone
        val isEpisode = player.currentMediaItem?.toSong()?.isEpisode == true
        val on = alone && EdgeSilenceProcessor.pausesSkipped(isEpisode, cachedSkipSilenceEpisodes)
        if (player.skipSilenceEnabled != on) player.skipSilenceEnabled = on
    }

    private fun createExoPlayer(
        prefs: Preferences? = null,
    ): ExoPlayer {
        val normalizationProcessor = VolumeNormalizationAudioProcessor().also {
            it.enabled = cachedNormalizationEnabled
            cachedNormalizationGainMb?.let { gain -> it.setTargetGain(gain) }
        }
        val eqProcessor = CustomEqualizerAudioProcessor()

        val silenceProcessor = SilenceDetectorAudioProcessor { handleLongSilenceDetected() }

        // Set initial state — use pre-read prefs when available, otherwise the cached
        // values (never runBlocking here: this runs on the main thread at crossfade start).
        val useAudioTrackPlaybackParams = if (prefs != null) {
            val skipSilence = prefs[SkipSilenceKey] ?: false
            val instantSkip = prefs[SkipSilenceInstantKey] ?: false
            silenceProcessor.instantModeEnabled = skipSilence && instantSkip
            cachedSkipSilence = skipSilence
            cachedSkipSilenceEpisodes = prefs[SkipSilenceEpisodesKey] ?: skipSilence
            mixEdgeSilence.enabled = skipSilence
            // With crossfade (the Mix engine) on, AudioTrack params make the tail repeat
            // the ending at hand-over (verified on device); engine players never use them.
            (prefs[AudioTrackPlaybackParamsKey] ?: true) && !(prefs[CrossfadeEnabledKey] ?: false)
        } else {
            silenceProcessor.instantModeEnabled = cachedSkipSilence && cachedSkipSilenceInstant
            mixEdgeSilence.enabled = cachedSkipSilence
            cachedAudioTrackPlaybackParams && !crossfadeEnabled
        }

        val player =
            ExoPlayer
                .Builder(this)
                .setMediaSourceFactory(createMediaSourceFactory())
                .setRenderersFactory(createRenderersFactory(normalizationProcessor, eqProcessor, silenceProcessor, useAudioTrackPlaybackParams, fxProcessor = mixTransitionFx, soundProbe = mixSoundProbe, edgeSilenceProcessor = mixEdgeSilence))
                .setLoadControl(
                    // Start playback once ~750ms is buffered (media3's default is 1000ms) so first
                    // audio is audible a touch sooner. min/max/after-rebuffer match the media3 1.x
                    // defaults (50s / 50s / 2000ms) so buffering and post-stall recovery are unchanged.
                    DefaultLoadControl
                        .Builder()
                        .setBufferDurationsMs(50_000, 50_000, 750, 2_000)
                        .build(),
                )
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    false,
                ).setSeekBackIncrementMs(5000)
                .setSeekForwardIncrementMs(5000)
                .setDeviceVolumeControlEnabled(true)
                // Media3 1.11 enables dynamic scheduling by default, which batches playback
                // position updates. Word-synced lyrics read player.currentPosition every
                // frame, so batched updates make the highlight step instead of wipe smoothly.
                // Keep the static work loop (pre-1.11 behaviour).
                .experimentalSetDynamicSchedulingEnabled(false)
                .build()

        playerNormalizationProcessors[player] = normalizationProcessor
        playerSilenceProcessors[player] = silenceProcessor
        playerEqualizerProcessors[player] = eqProcessor
        equalizerService.addAudioProcessor(eqProcessor)

        if (prefs != null) {
            val offload = prefs[AudioOffload] ?: false
            val crossfade = prefs[CrossfadeEnabledKey] ?: false
            player.setOffloadEnabled(if (crossfade) false else offload)
            // Media3's skipper is only switched on for podcast episodes (see applySkipSilence).
            player.skipSilenceEnabled = false
        } else {
            // crossfadeEnabled is the live cached value (kept in sync by its collector).
            player.apply {
                setOffloadEnabled(if (crossfadeEnabled) false else cachedAudioOffload)
                skipSilenceEnabled = false
            }
        }
        player.addAnalyticsListener(PlaybackStatsListener(false, this@MusicService))

        _playerFlow.value = player
        return player
    }

    /**
     * Recreates the main player in place, preserving queue/position/state, then
     * restarts the Mix engine on it. Used when creation-time prefs change
     * (AudioTrack params, crossfade on/off): those are baked in at creation, and
     * the Mix engine's players must never use AudioTrack params (see createExoPlayer).
     * Callers wait out any running blend first, since recreating mid-blend orphans
     * the tail player.
     */
    private fun recreateMainPlayer() {
        val currentIndex = player.currentMediaItemIndex
        val currentPosition = player.currentPosition
        val playWhenReady = player.playWhenReady
        val repeatMode = player.repeatMode
        val shuffleModeEnabled = player.shuffleModeEnabled
        val playbackParameters = player.playbackParameters
        val volume = player.volume
        val mediaItems = List(player.mediaItemCount) { index ->
            player.getMediaItemAt(index)
        }

        releaseMixEngine()

        player.removeListener(this)
        sleepTimer?.let { player.removeListener(it) }
        releaseExoPlayer(player)

        val newPlayer = createExoPlayer()
        newPlayer.addListener(this@MusicService)
        sleepTimer?.let { newPlayer.addListener(it) }

        sleepTimer?.player = newPlayer

        try {
            mediaSession?.let { (it as MediaSession).player = newPlayer }
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to swap player in MediaSession")
        }

        newPlayer.setMediaItems(mediaItems, currentIndex, currentPosition)

        // Publish before restoring repeat/shuffle: this service is already listening on
        // the new player, and its handlers read the `player` field — restored after the
        // assignment they would act on the released old player (shuffle order lost).
        player = newPlayer
        _playerFlow.value = newPlayer
        applySkipSilence()

        newPlayer.repeatMode = repeatMode
        newPlayer.shuffleModeEnabled = shuffleModeEnabled
        newPlayer.playbackParameters = playbackParameters
        newPlayer.volume = volume
        newPlayer.playWhenReady = playWhenReady
        newPlayer.prepare()

        ensureMixEngine()
    }

    // --- Mix engine: it IS the crossfade, gated on the crossfade pref (Phase 6) ---

    /** Whether [id]'s whole copy is in a cache (the cheap check [MixTempo.playersCopy] polls; callers are on IO threads). */
    private fun mixCachedWhole(id: String): Boolean {
        if (id.startsWith("file:") || id.startsWith("/")) return true
        val length = runBlocking { database.song(id).first()?.format?.contentLength }
        if (length == null || length <= 0) return false
        for (cache in listOf(downloadCache, playerCache)) {
            val spans = cache.getCachedSpans(id).sortedBy { it.position }
            if (spans.isEmpty() || spans.first().position != 0L) continue
            var expected = 0L
            var complete = true
            for (span in spans) {
                if (span.position > expected) {
                    complete = false
                    break
                }
                expected = span.position + span.length
            }
            if (complete && expected >= length) return true
        }
        return false
    }

    private fun mixLocalAudio(id: String, scratch: File): Uri? {
        if (id.startsWith("file:") || id.startsWith("/")) return Uri.parse(id)
        // Only a whole copy may be scanned: a partly cached song decodes fine up to where it stops,
        // and its early "last sound" would be saved as the real one. Callers are on IO threads.
        val length = runBlocking { database.song(id).first()?.format?.contentLength }
        if (length == null || length <= 0) return null
        for (cache in listOf(downloadCache, playerCache)) {
            val spans = cache.getCachedSpans(id).sortedBy { it.position }
            if (spans.isEmpty() || spans.first().position != 0L) continue
            var expected = 0L
            var complete = true
            scratch.outputStream().use { out ->
                for (span in spans) {
                    if (span.position > expected) {
                        complete = false
                        break
                    }
                    val spanFile = span.file ?: continue
                    spanFile.inputStream().use { input ->
                        var remaining = span.length
                        val buf = ByteArray(64 * 1024)
                        while (remaining > 0) {
                            val read = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                            if (read < 0) break
                            out.write(buf, 0, read)
                            remaining -= read
                        }
                    }
                    expected = span.position + span.length
                }
            }
            if (complete && expected >= length) return Uri.fromFile(scratch)
            scratch.delete()
        }
        return null
    }

    private fun isUnmeteredNetwork(): Boolean {
        if (!::connectivityManager.isInitialized) return false
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun scheduleMixScans() {
        if (!crossfadeEnabled || !::player.isInitialized) return
        mixScanJob?.cancel()
        val targetId = player.currentMediaItem?.mediaId ?: return
        mixScanJob = scope.launch {
            while (isActive && player.currentMediaItem?.mediaId == targetId && player.currentPosition < 5_000) {
                delay(250)
            }
            if (!isActive || player.currentMediaItem?.mediaId != targetId) return@launch
            val network = isUnmeteredNetwork() ||
                (dataStore.data.first()[MixScanOnCellularKey] ?: false)
            val ahead = mutableListOf<String>()
            var index = player.nextMediaItemIndex
            var taken = 0
            while (index != C.INDEX_UNSET && taken < 3) {
                player.getMediaItemAt(index).mediaId.takeIf { it.isNotBlank() }?.let { ahead += it }
                index = player.currentTimeline.getNextWindowIndex(index, player.repeatMode, player.shuffleModeEnabled)
                taken++
            }
            // The playing song's scan waits for the player's own copy to be whole ([MixTempo.playersCopy]); with this
            // player's 50 s buffer that can take most of the song, so it runs alongside the ahead scans instead of
            // ahead of them (decodes and fetches still serialize on their own locks).
            val currentScan = async { mixTempo.measure(targetId, network = false, upNext = true) }
            for (id in ahead) {
                if (!isActive || player.currentMediaItem?.mediaId != targetId) break
                mixTempo.measure(id, network = network, ahead = true)
            }
            if (!isActive || player.currentMediaItem?.mediaId != targetId) {
                currentScan.cancel()
            }
            currentScan.await()
        }
    }

    internal fun setMixDj(on: Boolean) {
        mixDj.setOn(on)
        if (on) {
            if (::player.isInitialized && player.shuffleModeEnabled) player.shuffleModeEnabled = false
            djAhead()
        } else {
            mixDjJob?.cancel()
            mixDjSoonJob?.cancel()
        }
    }

    internal fun mixDjRescan(allowData: Boolean) {
        mixDj.rescan(allowData)
        if (mixDj.onNow) djAhead()
    }

    internal fun mixDjNewSet() = djNewSet()

    private fun djTrackOf(item: MediaItem, id: String = item.mediaId): DjTrack? {
        val tagged = item.metadata ?: return null
        if (tagged.duration <= 0 || tagged.isEpisode || tagged.isVideoSong) return null
        return DjTrack(id, mixTempo.key(tagged.id), mixTempo.djBpm(tagged.id), mixTempo.djLoudness(tagged.id), tagged.artists.firstOrNull()?.name)
    }

    private fun djAhead() {
        mixDjJob?.cancel()
        if (!mixDj.onNow) return
        if (::player.isInitialized && player.shuffleModeEnabled) player.shuffleModeEnabled = false
        mixDjJob = scope.launch {
            val cellular = dataStore.data.first()[MixScanOnCellularKey] ?: false
            val network = mixDj.dataAllowed || cellular || isUnmeteredNetwork()
            resequence()
            val cur = player.currentMediaItemIndex
            if (cur < 0) return@launch
            val ahead = (cur + 1 until minOf(player.mediaItemCount, cur + 2 + djWindow))
                .map { player.getMediaItemAt(it) }.filter { djTrackOf(it) != null }.map { it.mediaId }
            val ids = (ahead + listOfNotNull(player.currentMediaItem?.takeIf { djTrackOf(it) != null }?.mediaId)).distinct()
            var looked = 0
            var keyed = 0
            var needNetwork = 0
            fun publish() = mixDj.setProgress(DjProgress(looked, ids.size, keyed, needNetwork))
            for (id in ids) if (mixTempo.keyed(id)) { looked++; keyed++ }
            publish()
            val started = SystemClock.elapsedRealtime()
            coroutineScope {
                for (id in ids.filter { !mixTempo.keyed(it) }) launch {
                    val r = mixTempo.quickScan(id, network)
                    looked++
                    when (r) {
                        MixTempo.QuickResult.KEYED -> keyed++
                        MixTempo.QuickResult.NEEDS_NETWORK -> needNetwork++
                        MixTempo.QuickResult.FAILED -> {}
                    }
                    publish()
                    mixDj.bump()
                    if (r == MixTempo.QuickResult.KEYED) resequenceSoon()
                }
            }
            Timber.tag("MixDj").i("looked at ${ids.size} songs in ${SystemClock.elapsedRealtime() - started} ms: $keyed keyed, $needNetwork waiting for Wi-Fi")
        }
    }

    /** Drops queued ids whose marked copies are no longer ahead (played, removed, or a new queue). */
    private fun pruneDjUserQueued() {
        val markedAhead = HashSet<String>()
        for (i in (player.currentMediaItemIndex + 1).coerceAtLeast(0) until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            if (item.djQueuedMark) markedAhead += item.mediaId
        }
        djUserQueuedIds.retainAll(markedAhead)
    }

    /**
     * Which ahead indices are the listener's own queued songs (Prism I111): the id is registered and either this copy
     * carries the mark, or no marked copy of it is ahead (the registered id outlived its copy's mark).
     */
    private fun djQueuedTest(): (Int) -> Boolean {
        val ahead = (player.currentMediaItemIndex + 1).coerceAtLeast(0) until player.mediaItemCount
        val markedAhead = ahead.map { player.getMediaItemAt(it) }.filter { it.djQueuedMark }.mapTo(HashSet()) { it.mediaId }
        return { i ->
            val item = player.getMediaItemAt(i)
            item.mediaId in djUserQueuedIds && (item.djQueuedMark || item.mediaId !in markedAhead)
        }
    }

    /**
     * Where a DJ window starting at [base] may reach: within the listener's own queue, or within the app-added
     * songs (auto load-more) once past them, so neither list gets the other's songs (Prism's autoplay boundary).
     */
    private fun djAutoplayLimit(base: Int): Int {
        val firstAdded = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).djAutoplayMark } ?: Int.MAX_VALUE
        val auto = firstAdded.takeIf { it > 0 } ?: Int.MAX_VALUE
        return if (base < auto) minOf(auto, player.mediaItemCount) else player.mediaItemCount
    }

    private fun resequenceSoon() {
        mixDjSoonJob?.cancel()
        mixDjSoonJob = scope.launch {
            delay(300)
            resequence()
        }
    }

    private fun resequence() {
        if (!mixDj.onNow || player.shuffleModeEnabled) return
        val cur = player.currentMediaItemIndex
        if (cur == C.INDEX_UNSET || cur + 1 >= player.mediaItemCount) return
        pruneDjUserQueued()
        val isQueued = djQueuedTest()
        var base = cur + 2
        // Songs the listener queued themselves stay: the block right after the next song,
        // and any of theirs deeper in the window (pinned to their place below).
        while (base < player.mediaItemCount && isQueued(base)) base++
        if (base < player.mediaItemCount && player.getMediaItemAt(base).mediaId == mixDjLead) base++
        val end = minOf(djAutoplayLimit(base), base + djWindow)
        if (end - base < 2) return
        val anchor = djTrackOf(player.getMediaItemAt(base - 1)) ?: return
        val items = (base until end).map { player.getMediaItemAt(it) }
        val pinned = items.indices.filter { isQueued(base + it) }.toSet()
        val tracks = items.mapIndexed { i, item ->
            if (i in pinned || !mixTempo.keyed(item.mediaId)) null else djTrackOf(item, id = i.toString())
        }
        val known = tracks.filterNotNull()
        if (known.size < 2) return
        val set = DjSequencer.order(anchor, known, mixDjFlow)
        val unscannedFree = items.indices.filter { tracks[it] == null && it !in pinned }
        Timber.tag("MixDj").d(
            "set after ${anchor.id}: " + (listOf(anchor) + set).joinToString(" → ") { t ->
                (t.key?.takeIf { it.sure }?.camelot ?: "?") + "/" + (t.bpm?.toInt() ?: "?")
            } + " (+${unscannedFree.size} not scanned, ${pinned.size} queued-by-you kept)",
        )
        val freeOrdered = set.map { it.id.toInt() } + unscannedFree
        var freePos = 0
        val desired = items.indices.map { i -> if (i in pinned) i else freeOrdered[freePos++] }
        if (desired == items.indices.toList()) return
        mixDjMoving = true
        try {
            player.replaceMediaItems(base, end, desired.map { items[it] })
        } finally {
            mixDjMoving = false
        }
    }

    private fun djNewSet() {
        if (!mixDj.onNow || player.shuffleModeEnabled) return
        val cur = player.currentMediaItemIndex
        if (cur == C.INDEX_UNSET) return
        pruneDjUserQueued()
        val isQueued = djQueuedTest()
        var base = cur + 1
        while (base < player.mediaItemCount && isQueued(base)) base++
        val end = minOf(djAutoplayLimit(base), base + 1 + djWindow)
        if (end - base < 2) return
        val items = (base until end).map { player.getMediaItemAt(it) }
        val pinned = items.indices.filter { isQueued(base + it) }.toSet()
        val freeIdx = items.indices.filter { it !in pinned }
        if (freeIdx.size < 2) return
        val window = freeIdx.map { i ->
            val item = items[i]
            if (mixTempo.keyed(item.mediaId)) djTrackOf(item, id = i.toString()) else null
        }
        val start = djTrackOf(player.getMediaItemAt(base - 1))
        val freeDesired = DjSequencer.newSet(start, window, mixDjFlow, java.util.Random()) ?: return
        val freeOrderedIdx = freeDesired.map { freeIdx[it] }
        var freePos = 0
        val desired = items.indices.map { i -> if (i in pinned) i else freeOrderedIdx[freePos++] }
        if (desired == items.indices.toList()) return
        Timber.tag("MixDj").d(
            "new set: ${items[freeOrderedIdx.first()].mediaId} next (was ${items[freeIdx.first()].mediaId})",
        )
        mixDjLead = items[freeOrderedIdx.first()].mediaId
        mixDjMoving = true
        try {
            player.replaceMediaItems(base, end, desired.map { items[it] })
        } finally {
            mixDjMoving = false
        }
        scheduleMixScans()
    }

    private fun mayMixBlend(from: MediaItem, to: MediaItem): Boolean {
        val a = from.toSong()
        val b = to.toSong()
        // Not live streams or music videos, and not podcast episodes: talk doesn't blend (Prism mayBlend).
        if (a?.isLive == true || b?.isLive == true) return false
        if (from.videoModeId != null || to.videoModeId != null) return false
        if (a?.isEpisode == true || b?.isEpisode == true) return false
        if (castConnectionHandler?.isCasting?.value == true) return false
        if (::listenTogetherManager.isInitialized && listenTogetherManager.isInRoom) return false
        if (sleepTimer?.pauseWhenSongEnd == true) return false
        // Same-album pairs stay gapless only when the gapless setting is on (the fork's "keep albums whole" switch,
        // [blendsAcrossAlbum] with no album-playing clause at the owner's request); off blends everywhere.
        return blendsAcrossAlbum(a?.album?.id, b?.album?.id, albumPlaying = false, keepAlbums = crossfadeGapless, dj = mixDj.onNow)
    }

    private fun mixTailLoadControl(): DefaultLoadControl {
        val aheadMs = MixEngine.TAIL_BUFFER_MS.toInt()
        val tailBytes = (Runtime.getRuntime().maxMemory() / 8)
            .coerceIn(2 * 1024 * 1024L, DefaultLoadControl.DEFAULT_AUDIO_BUFFER_SIZE.toLong()).toInt()
        return DefaultLoadControl
            .Builder()
            .setBufferDurationsMs(aheadMs, aheadMs, 1_500, 1_500)
            .setTargetBufferBytes(tailBytes)
            .build()
    }

    private fun createMixTailPlayer(shift: ShiftProcessor, fx: TransitionFx? = null): ExoPlayer {
        val tailNormalization = VolumeNormalizationAudioProcessor().also {
            it.enabled = cachedNormalizationEnabled
            cachedNormalizationGainMb?.let { gain -> it.setTargetGain(gain) }
        }
        val tailEq = CustomEqualizerAudioProcessor()
        lastMixTailEq?.let { equalizerService.removeAudioProcessor(it) }
        equalizerService.addAudioProcessor(tailEq)
        lastMixTailEq = tailEq
        return ExoPlayer
            .Builder(this)
            .setMediaSourceFactory(createMediaSourceFactory())
            .setRenderersFactory(
                createRenderersFactory(
                    normalizationProcessor = tailNormalization,
                    eqProcessor = tailEq,
                    silenceProcessor = null,
                    // Tails never use AudioTrack params (see createExoPlayer).
                    useAudioTrackPlaybackParams = false,
                    shiftProcessor = shift,
                    fxProcessor = fx,
                ),
            )
            .setLoadControl(mixTailLoadControl())
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                false,
            )
            // Same reasoning as the main player: stepped positions break tail sync checks.
            .experimentalSetDynamicSchedulingEnabled(false)
            .build()
            .also {
                it.skipSilenceEnabled = false
                it.setOffloadEnabled(false)
                // As Prism does: the tail plays on the main player's audio session, so it gets
                // the same device effects and routing.
                it.audioSessionId = player.audioSessionId
                android.util.Log.i("MixEngine", "tail on audio session ${player.audioSessionId}")
                mixSoundWatch.made(shift)
                it.addAnalyticsListener(
                    object : AnalyticsListener {
                        override fun onPlayerReleased(eventTime: AnalyticsListener.EventTime) =
                            mixSoundWatch.released(shift)
                    },
                )
            }
    }

    private fun ensureMixEngine() {
        if (mixEngine != null || !crossfadeEnabled || !::player.isInitialized) return
        mixEngine = MixEngine(
            main = player,
            scope = scope,
            tempo = mixTempo,
            mixMs = {
                if (crossfadeEnabled && castConnectionHandler?.isCasting?.value != true) {
                    crossfadeDuration.toLong()
                } else {
                    null
                }
            },
            auto = { DjBlend.automatic(crossfadeEnabled, mixAutoLengthEnabled, mixDj.onNow) },
            beatMatch = { mixBeatMatchEnabled || mixDj.onNow },
            harmonic = { from, to ->
                if (!DjBlend.keysSetLength(mixDj.onNow, DjBlend.automatic(crossfadeEnabled, mixAutoLengthEnabled, mixDj.onNow))) {
                    null
                } else {
                    val a = mixTempo.key(from)
                    val b = mixTempo.key(to)
                    if (a?.sure == true && b?.sure == true) MusicKey.clash(a, b) else null
                }
            },
            allowed = ::mayMixBlend,
            whyNot = { from, to ->
                mixWhyNot(
                    from,
                    to,
                    mixWhyHeld(
                        false,
                        castConnectionHandler?.isCasting?.value == true,
                        listenTogetherManager.isInRoom,
                    ),
                )
            },
            scanFromPhone = { id ->
                scope.launch {
                    MixTempo.urgently { mixTempo.measure(id, network = false) }
                }
            },
            buildTail = { shift -> createMixTailPlayer(shift) },
            playlist = { currentPlaylistId },
            custom = { playlistId, from, to -> mixTransitionStore.cached(playlistId, from, to) },
            customPlayed = { playlistId, from, to -> mixTransitionStore.used(playlistId, from, to) },
            automix = { mixDjMovesEnabled },
            mainFx = mixTransitionFx,
            buildFxTail = { shift, fx -> createMixTailPlayer(shift, fx) },
            shapeOf = { id -> mixTempo.shape(id) },
            soundApart = { shift -> mixSoundAligner.apart(shift.heard) },
            effectiveVolume = { calculateEffectiveVolume() },
            state = mixState,
            curve = { mixCurve },
        ).also { it.start() }
        Timber.tag(TAG).i("Mix engine started")
        scope.launch { runCatching { mixTempo.preload() } }
        currentPlaylistId?.let { mixTransitionStore.follow(it) }
        scheduleMixScans()
    }

    internal val mixPreview: MixPreview by lazy {
        MixPreview(scope) { _, fx -> runCatching { createMixTailPlayer(ShiftProcessor(), fx) }.getOrNull() }
    }

    internal fun mixCurveValue(): CrossfadeCurve = mixCurve

    internal fun mixTempoCached(id: String): Tempo? = mixTempo.cached(id)

    internal fun mixTempoKey(id: String): MusicKey? = mixTempo.key(id)

    internal fun mixTempoShape(id: String): SongShape? = mixTempo.shape(id)

    internal suspend fun mixMeasureSong(id: String, network: Boolean) {
        mixTempo.measure(id, network = network, edges = true, key = true)
    }

    internal suspend fun mixGetTransition(playlistId: String, from: String, to: String) =
        mixTransitionStore.get(playlistId, from, to)

    internal suspend fun mixSaveTransition(playlistId: String, from: String, to: String, t: Transition) =
        mixTransitionStore.save(playlistId, from, to, t)

    internal suspend fun mixResetTransition(playlistId: String, from: String, to: String) =
        mixTransitionStore.reset(playlistId, from, to)

    private fun releaseMixEngine() {
        mixEngine?.release()
        mixEngine = null
        mixScanJob?.cancel()
        mixScanJob = null
        Timber.tag(TAG).i(MixCounters.snapshot())
    }

    private fun setupAudioFocusRequest() {
        audioFocusRequest =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    android.media.AudioAttributes
                        .Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                ).setOnAudioFocusChangeListener { focusChange ->
                    handleAudioFocusChange(focusChange)
                }.setAcceptsDelayedFocusGain(true)
                .build()
    }

    private fun handleAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            -> {
                hasAudioFocus = true
                audioFocusVolumeMultiplier.value = 1f

                if (wasPlayingBeforeAudioFocusLoss && !player.isPlaying && !reentrantFocusGain) {
                    reentrantFocusGain = true
                    scope.launch {
                        delay(300)
                        if (hasAudioFocus && wasPlayingBeforeAudioFocusLoss && !player.isPlaying) {
                            if (castConnectionHandler?.isCasting?.value != true) {
                                player.play()
                            }
                            wasPlayingBeforeAudioFocusLoss = false
                        }
                        reentrantFocusGain = false
                    }
                }

                applyEffectiveVolume()
                lastAudioFocusState = focusChange
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                audioFocusVolumeMultiplier.value = 1f
                wasPlayingBeforeAudioFocusLoss = player.isPlaying
                if (player.isPlaying) {
                    player.pause()
                }
                abandonAudioFocus()
                lastAudioFocusState = focusChange
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                audioFocusVolumeMultiplier.value = 1f
                wasPlayingBeforeAudioFocusLoss = player.isPlaying
                if (player.isPlaying) {
                    player.pause()
                }
                lastAudioFocusState = focusChange
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                hasAudioFocus = false
                audioFocusVolumeMultiplier.value = 0.2f
                wasPlayingBeforeAudioFocusLoss = player.isPlaying
                if (player.isPlaying) {
                    applyEffectiveVolume()
                }
                lastAudioFocusState = focusChange
            }

            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK -> {
                hasAudioFocus = true
                audioFocusVolumeMultiplier.value = 1f
                applyEffectiveVolume()
                lastAudioFocusState = focusChange
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        if (hasAudioFocus) return true

        audioFocusRequest?.let { request ->
            val result = audioManager.requestAudioFocus(request)
            hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            return hasAudioFocus
        }
        return false
    }

    private fun abandonAudioFocus() {
        if (hasAudioFocus) {
            audioFocusRequest?.let { request ->
                audioManager.abandonAudioFocusRequest(request)
                hasAudioFocus = false
            }
        }
    }

    private fun clearPersistedQueueFiles() {
        runCatching { filesDir.resolve(PERSISTENT_QUEUE_FILE).delete() }
        runCatching { filesDir.resolve(PERSISTENT_AUTOMIX_FILE).delete() }
        runCatching { filesDir.resolve(PERSISTENT_PLAYER_STATE_FILE).delete() }
    }

    fun hasAudioFocusForPlayback(): Boolean = hasAudioFocus

    private fun waitOnNetworkError() {
        if (waitingForNetworkConnection.value) return

        // Always arm the reconnect listener (connectivityObserver.networkStatus.collect)
        // before anything else can return early. Previously, hitting MAX_RETRY_COUNT while
        // still offline called stopOnError() and returned WITHOUT setting
        // waitingForNetworkConnection = true. That meant the "isConnected && waitingFor...
        // -> triggerRetry()" listener never fired once the network actually came back â€”
        // the player was left paused in a post-error state, and since ExoPlayer requires an
        // explicit prepare() after a fatal error before play() does anything, no song would
        // play again until the app was killed and relaunched (which recreates the player).
        waitingForNetworkConnection.value = true
        pausedDueToNetworkError = false
        networkWaitStartedAtMs = SystemClock.elapsedRealtime()
        networkWaitHadProgress = runCatching { player.currentPosition > 0 }.getOrDefault(false)

        if (retryCount >= MAX_RETRY_COUNT) {
            Timber.tag(TAG).w("Max retry count ($MAX_RETRY_COUNT) reached, pausing until network returns")
            pausedDueToNetworkError = true
            stopOnError()
            retryCount = 0
            // Stay "waiting" so the connectivity listener can still auto-resume on reconnect —
            // but only until the wait limit below; after that we pause with retry controls
            // instead of resuming unprompted much later.
        }

        networkWaitJob?.cancel()
        networkWaitJob =
            scope.launch {
                while (isActive && waitingForNetworkConnection.value) {
                    val waitedMs = SystemClock.elapsedRealtime() - networkWaitStartedAtMs
                    if (shouldGiveUpWaitingForNetwork(waitedMs, networkWaitHadProgress)) {
                        Timber.tag(TAG).w("Stopped waiting for network after ${waitedMs}ms (hadProgress=$networkWaitHadProgress)")
                        giveUpWaitingForNetwork()
                        return@launch
                    }
                    // Exponential backoff: 3s, 6s, 12s, 24s... max 30s, clipped to the wait limit.
                    val backoffMs = minOf(3000L * (1 shl retryCount), 30000L)
                    val delayMs =
                        minOf(backoffMs, networkWaitLimitMs(networkWaitHadProgress) - waitedMs).coerceAtLeast(1)
                    Timber.tag(TAG).d("Waiting ${delayMs}ms before retry attempt ${retryCount + 1}/$MAX_RETRY_COUNT")
                    delay(delayMs)

                    if (isNetworkConnected.value && waitingForNetworkConnection.value) {
                        retryCount++
                        triggerRetry()
                        return@launch
                    }
                    // Still offline: loop keeps the backoff (and the give-up deadline) alive
                    // instead of ending and relying solely on the connectivity listener.
                }
            }
    }

    /** The network never came back within the wait limit: pause and leave the retry controls up. */
    private fun giveUpWaitingForNetwork() {
        waitingForNetworkConnection.value = false
        pausedDueToNetworkError = false
        retryCount = 0
        networkWaitJob = null
        stopOnError()
    }

    /**
     * Re-arms the retry counters after [HEALTHY_REARM_MS] of actual playback of [mediaId]
     * (upstream #7), instead of on the first STATE_READY. Paused/buffering time doesn't count;
     * a track change or a new error cancels the countdown.
     */
    private fun scheduleHealthyPlaybackReset(mediaId: String) {
        if (healthyPlaybackResetJob?.isActive == true && healthyPlaybackResetMediaId == mediaId) return
        healthyPlaybackResetJob?.cancel()
        healthyPlaybackResetMediaId = mediaId
        healthyPlaybackResetJob =
            scope.launch {
                var healthyMs = 0L
                while (isActive && healthyMs < HEALTHY_REARM_MS) {
                    delay(1_000)
                    if (player.currentMediaItem?.mediaId != mediaId) return@launch
                    if (player.isPlaying) healthyMs += 1_000
                }
                if (!isActive || player.currentMediaItem?.mediaId != mediaId) return@launch
                consecutivePlaybackErr = 0
                retryCount = 0
                resetRetryCount(mediaId)
                Timber.tag(TAG).d("Re-armed retry counters after healthy playback of $mediaId")
            }
    }

    private fun cancelHealthyPlaybackReset() {
        healthyPlaybackResetJob?.cancel()
        healthyPlaybackResetJob = null
        healthyPlaybackResetMediaId = null
    }

    private fun isInListenTogetherRoom(): Boolean =
        ::listenTogetherManager.isInitialized && listenTogetherManager.isInRoom

    private fun triggerRetry() {
        waitingForNetworkConnection.value = false
        retryJob?.cancel()
        networkWaitJob?.cancel()
        networkWaitJob = null
        val shouldResumePlayback = pausedDueToNetworkError
        pausedDueToNetworkError = false

        if (player.currentMediaItem != null) {
            // After 3+ failed retries, try to refresh the stream URL by seeking to current position
            // This forces ExoPlayer to re-resolve the data source and get a fresh URL
            if (retryCount > 3) {
                Timber.tag(TAG).d("Retry count > 3, attempting to refresh stream URL")
                val currentPosition = player.currentPosition
                player.seekTo(player.currentMediaItemIndex, currentPosition)
            }
            player.prepare()
            if (shouldResumePlayback) {
                // We explicitly paused this ourselves (stopOnError) purely because of the
                // network outage â€” playWhenReady is now false, so prepare() alone would just
                // sit there "ready but paused" until the user manually pressed play again on
                // this exact item. Resume explicitly so reconnecting actually resumes audio.
                player.playWhenReady = true
            }
            // Otherwise (we never force-paused), leave playWhenReady as-is and let the
            // player auto-resume on its own â€” this avoids stealing audio focus on ordinary
            // mid-stream retries where the user never lost the "should be playing" intent.
        }
    }

    /**
     * The error screen's Retry button: a bare prepare() would re-serve the same cached URL and
     * cache entry that just failed. This forces the full fresh-resolve path instead — drop the
     * URL and player-cache entry, exclude the failed client, go tokenless if this song already
     * burned 2+ retries, and give the user explicit retry a fresh attempt budget. Same position.
     * Called from the UI thread.
     */
    fun retryFromError() {
        if (!::player.isInitialized || !playerInitialized.value) return
        val mediaId = player.currentMediaItem?.mediaId
        if (mediaId == null) {
            player.prepare()
            return
        }
        val failedClient = songUrlCache.clientName(mediaId)
        val attempt = currentMediaIdRetryCount[mediaId] ?: 0

        cancelHealthyPlaybackReset()
        waitingForNetworkConnection.value = false
        pausedDueToNetworkError = false
        networkWaitJob?.cancel()
        networkWaitJob = null
        retryJob?.cancel()
        retryJob = null
        resetRetryCount(mediaId)
        consecutivePlaybackErr = 0
        retryCount = 0

        performAggressiveCacheClear(mediaId)
        if (!failedClient.isNullOrBlank()) {
            YTPlayerUtils.markClientFailed(mediaId, failedClient)
        }
        streamRetryTokenless = attempt >= 2
        streamRetryExcludeClient = if (streamRetryTokenless) failedClient else null

        val index = player.currentMediaItemIndex
        if (index == C.INDEX_UNSET) return
        player.seekTo(index, player.currentPosition)
        player.prepare()
        player.playWhenReady = true
        Timber.tag(TAG).d("Manual retry for $mediaId (attempt=$attempt, tokenless=${streamRetryTokenless})")
    }

    private fun skipOnError() {
        /**
         * Auto skip to the next media item on error.
         *
         * To prevent a "runaway diesel engine" scenario, force the user to take action after
         * too many errors come up too quickly. Pause to show player "stopped" state
         */
        consecutivePlaybackErr += 1
        val nextWindowIndex = player.nextMediaItemIndex

        if (consecutivePlaybackErr <= MAX_CONSECUTIVE_ERR && nextWindowIndex != C.INDEX_UNSET) {
            player.seekTo(nextWindowIndex, C.TIME_UNSET)
            player.prepare()
            if (castConnectionHandler?.isCasting?.value != true) {
                player.play()
            }
            return
        }

        player.pause()
        consecutivePlaybackErr = 0
    }

    private fun stopOnError() {
        player.pause()
    }

    private fun updateNotification(isLiked: Boolean? = currentSong.value?.song?.let { if (it.isEpisode) it.inLibrary != null else it.liked }) {
        mediaSession?.setCustomLayout(
            listOf(
                CommandButton
                    .Builder()
                    .setDisplayName(
                        getString(
                            if (isLiked == true) {
                                R.string.action_remove_like
                            } else {
                                R.string.action_like
                            },
                        ),
                    ).setIconResId(if (isLiked == true) R.drawable.ic_heart else R.drawable.ic_heart_outline)
                    .setSessionCommand(CommandToggleLike)
                    .setEnabled(currentSong.value != null)
                    .build(),
                CommandButton
                    .Builder()
                    .setDisplayName(
                        getString(
                            when (player.repeatMode) {
                                REPEAT_MODE_OFF -> R.string.repeat_mode_off
                                REPEAT_MODE_ONE -> R.string.repeat_mode_one
                                REPEAT_MODE_ALL -> R.string.repeat_mode_all
                                else -> throw IllegalStateException()
                            },
                        ),
                    ).setIconResId(
                        when (player.repeatMode) {
                            REPEAT_MODE_OFF -> R.drawable.repeat
                            REPEAT_MODE_ONE -> R.drawable.repeat_one_on
                            REPEAT_MODE_ALL -> R.drawable.repeat_on
                            else -> throw IllegalStateException()
                        },
                    ).setSessionCommand(CommandToggleRepeatMode)
                    .build(),
                CommandButton
                    .Builder()
                    .setDisplayName(getString(if (player.shuffleModeEnabled) R.string.action_shuffle_off else R.string.action_shuffle_on))
                    .setIconResId(if (player.shuffleModeEnabled) R.drawable.shuffle_on else R.drawable.shuffle)
                    .setSessionCommand(CommandToggleShuffle)
                    .build(),
                CommandButton
                    .Builder()
                    .setDisplayName(getString(R.string.start_radio))
                    .setIconResId(R.drawable.radio)
                    .setSessionCommand(CommandToggleStartRadio)
                    .setEnabled(currentSong.value != null)
                    .build(),
                CommandButton
                    .Builder()
                    .setDisplayName(getString(R.string.android_auto_target_playlist))
                    .setIconResId(R.drawable.playlist_add)
                    .setSessionCommand(CommandAddToTargetPlaylist)
                    .setEnabled(currentSong.value != null)
                    .build(),
            ),
        )
    }

    /**
     * Registers / refreshes song metadata (title, duration, isVideo, related songs)
     * for [mediaId]. Pure metadata bookkeeping only â€” does NOT touch [dateDownload].
     *
     * Looks the item up on the main player.
     *
     * Safe to call frequently (e.g. on every dataSpec resolution) since it no longer
     * has any side effect tied to caching completeness.
     */
    private suspend fun recoverSong(
        mediaId: String,
        playbackData: YTPlayerUtils.PlaybackData? = null,
    ) {
        val song = database.song(mediaId).first()
        val mediaMetadata =
            withContext(Dispatchers.Main) {
                player.findNextMediaItemById(mediaId)?.metadata
            }

        if (mediaMetadata == null && song == null) return

        val duration =
            song?.song?.duration?.takeIf { it != -1 }
                ?: mediaMetadata?.duration?.takeIf { it != -1 }
                ?: (
                    playbackData?.videoDetails ?: YTPlayerUtils
                        .playerResponseForMetadata(mediaId)
                        .getOrNull()
                        ?.videoDetails
                )?.lengthSeconds?.toInt()
                ?: -1

        database.query {
            if (mediaMetadata != null && (song == null || song.orderedArtists.isEmpty())) {
                insert(mediaMetadata.copy(duration = duration))
            }
            if (song != null) {
                var updatedSong = song.song
                if (song.song.duration == -1) {
                    updatedSong = updatedSong.copy(duration = duration)
                }
                if (mediaMetadata != null && song.song.isVideo != mediaMetadata.isVideoSong) {
                    updatedSong = updatedSong.copy(isVideo = mediaMetadata.isVideoSong)
                }
                if (updatedSong != song.song) {
                    update(updatedSong)
                }
            }
        }

        if (!database.hasRelatedSongs(mediaId)) {
            val relatedEndpoint =
                YouTube.next(WatchEndpoint(videoId = mediaId)).getOrNull()?.relatedEndpoint
                    ?: return
            val relatedPage = YouTube.related(relatedEndpoint).getOrNull() ?: return
            database.query {
                relatedPage.songs
                    .map(SongItem::toMediaMetadata)
                    .onEach(::insert)
                    .map {
                        RelatedSongMap(
                            songId = mediaId,
                            relatedSongId = it.id,
                        )
                    }.forEach(::insert)
            }
        }
    }

    /**
     * Launches [recoverSong] for [mediaId] unless a call for the same mediaId is
     * already in flight, in which case this is a no-op.
     *
     * recoverSong() is called from resolveDataSpec() on every dataSpec/chunk
     * resolution rather than once per song, so without this guard a heavily
     * fragmented (e.g. long-cached) file can fan out dozens of redundant,
     * concurrent recoverSong() coroutines â€” each doing a Room read, a hop to
     * Dispatchers.Main, and a Room transaction â€” for work that's already done
     * after the first one completes. Always call this instead of launching
     * recoverSong() directly.
     */
    private fun recoverSongDeduped(
        mediaId: String,
        playbackData: YTPlayerUtils.PlaybackData? = null,
    ) {
        if (!recoveringSongs.add(mediaId)) return
        scope.launch(Dispatchers.IO) {
            try {
                recoverSong(mediaId, playbackData)
            } finally {
                recoveringSongs.remove(mediaId)
            }
        }
    }

    /**
     * Fast path for the resolver's cache-completeness probe. Falls back to null
     * (caller does the Room read) on any miss, expiry, or invalidation.
     */
    private fun contentLengthMemoized(mediaId: String): Long? {
        val generation = songUrlCache.generation(mediaId)
        synchronized(contentLengthMemo) {
            val (memoGen, length) = contentLengthMemo[mediaId] ?: return null
            if (memoGen != generation) {
                contentLengthMemo.remove(mediaId)
                return null
            }
            return length
        }
    }

    private fun memoizeContentLength(
        mediaId: String,
        generation: Long,
        contentLength: Long,
    ) {
        synchronized(contentLengthMemo) {
            if (contentLengthMemo.size > 2000) contentLengthMemo.clear()
            contentLengthMemo[mediaId] = generation to contentLength
        }
    }

    /**
     * Prefetch stream URLs for up to [STREAM_WARM_COUNT] upcoming timeline items so
     * a skip (or auto-advance) finds a warm [songUrlCache] entry and starts audio
     * without the InnerTube player-API round trip.
     *
     * Zero-interference rules (this must never lag the playing song):
     * - Returns immediately while the current song is still buffering, so a song
     *   fighting for its own first byte never competes with prefetch traffic.
     * - Runs strictly on Dispatchers.IO, strictly sequential (no parallel burst).
     * - Reads player state only on the calling (main) thread before launching.
     * - Never writes player state, volumes, UI flows, or tracking caches.
     * - Skips silently when offline.
     */
    private fun warmUpcomingStreams() {
        if (player.playbackState == Player.STATE_BUFFERING) return
        // Never steal bandwidth mid-blend: prefetch resolves would contend with the
        // tail player's buffering. The next track transition re-fires this.
        if (mixEngine?.blending == true) return
        if (!isNetworkConnected.value) return
        val count = player.mediaItemCount
        val current = player.currentMediaItemIndex
        if (count == 0 || current == C.INDEX_UNSET) return

        val wrap = player.repeatMode == REPEAT_MODE_ALL
        val ids =
            (1..STREAM_WARM_COUNT)
                .mapNotNull { offset ->
                    val idx = current + offset
                    val resolved =
                        when {
                            idx < count -> idx
                            wrap -> idx % count
                            else -> null
                        }
                    resolved?.let {
                        try {
                            player.getMediaItemAt(it).mediaId
                        } catch (_: Exception) {
                            null
                        }
                    }
                }.distinct()
        if (ids.isEmpty()) return

        streamWarmJob?.cancel()
        streamWarmJob =
            scope.launch(Dispatchers.IO) {
                for (mediaId in ids) {
                    if (!isActive) return@launch
                    try {
                        fetchAndCacheStreamUrl(mediaId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.tag(TAG).w(e, "Stream warm failed for $mediaId")
                    }
                }
            }
    }

    /**
     * Resolve one song's stream URL into [songUrlCache] (+ its [FormatEntity] row),
     * mirroring the resolver's fetch sequence in createDataSourceFactory().
     *
     * Deliberately NOT copied from the resolver: currentStreamClient (UI indicator
     * for the playing song), playbackUrlCache (tracking URL for the playing song),
     * and recoverSongDeduped (metadata recovery runs on actual playback anyway).
     * Returns false when there is nothing to warm or warming was skipped.
     */
    private suspend fun fetchAndCacheStreamUrl(mediaId: String): Boolean {
        if (!isNetworkConnected.value) return false
        if (songUrlCache[mediaId] != null) return true
        if (bypassCacheForQualityChange.contains(mediaId)) return false

        val full = database.song(mediaId).first()
        if (full?.song?.isLocal == true) return false

        // Fully cached audio needs no URL — the resolver serves it from disk.
        val knownLength = full?.format?.contentLength
        if (knownLength != null &&
            (downloadCache.isCached(mediaId, 0, knownLength) ||
                (cachedSongCacheEnabled && playerCache.isCached(mediaId, 0, knownLength)))
        ) {
            return true
        }

        val generation = songUrlCache.generation(mediaId)
        val playbackData =
            YTPlayerUtils.playerResponseForPlayback(
                mediaId,
                audioQuality = audioQuality,
                connectivityManager = connectivityManager,
                contentHints =
                    ContentHints(
                        isExplicit = full?.song?.explicit,
                        isUploaded = full?.song?.isUploaded,
                    ),
            ).getOrNull() ?: return false

        val format = playbackData.format
        val loudnessDb = playbackData.audioConfig?.loudnessDb
        val perceptualLoudnessDb = playbackData.audioConfig?.perceptualLoudnessDb
        format.contentLength?.let { contentLength ->
            database.query {
                upsert(
                    FormatEntity(
                        id = mediaId,
                        itag = format.itag,
                        mimeType = format.mimeType.substringBefore(";"),
                        codecs =
                            format.mimeType
                                .substringAfter("codecs=", missingDelimiterValue = "")
                                .substringBefore(";")
                                .trim()
                                .removeSurrounding("\""),
                        bitrate = format.bitrate,
                        sampleRate = format.audioSampleRate,
                        contentLength = contentLength,
                        loudnessDb = loudnessDb,
                        perceptualLoudnessDb = perceptualLoudnessDb,
                        playbackUrl = playbackData.playbackTracking?.videostatsPlaybackUrl?.baseUrl,
                    ),
                )
            }
            memoizeContentLength(mediaId, generation, contentLength)
        }

        return songUrlCache.put(
            mediaId = mediaId,
            url = playbackData.streamUrl,
            requestHeaders = playbackData.streamHeaders,
            clientName = playbackData.streamClient,
            expiresInSeconds = playbackData.streamExpiresInSeconds,
            expectedGeneration = generation,
        )
    }

    /** Whether [item] may be whole-cached in the background: songs only — no locals, episodes, or live streams. */
    private fun isWholeCacheCandidate(item: MediaItem): Boolean {
        val id = item.mediaId
        if (id.isBlank() || id.startsWith("file:") || id.startsWith("/")) return false
        val song = item.toSong() ?: return false
        return !song.isEpisode && !song.isLive
    }

    /** Whether an explicit download of [mediaId] is in flight (it owns the download cache; don't duplicate into the player cache). */
    private fun isDownloadInFlight(mediaId: String): Boolean {
        val download = downloadUtil.downloads.value[mediaId] ?: return false
        return download.state != Download.STATE_COMPLETED &&
            download.state != Download.STATE_STOPPED &&
            download.state != Download.STATE_FAILED &&
            download.state != Download.STATE_REMOVING
    }

    /**
     * Whole-song caching while playing: once the current song has played a third, finish downloading
     * it fully into the player cache in the background; the next two songs pre-cache shortly after
     * playback starts. One fetch at a time; from the current song's third on, it outranks the
     * upcoming fetches. Gate failures (paused, buffering a blend, metered network without the
     * cellular toggle) just delay — the per-track job re-checks every poll.
     *
     * Marks nothing: Cache-playlist marking stays on the AUTO-transition path
     * ([markCachedIfFullyDownloaded]), so a song finished here but skipped never joins that list.
     * Planned ids stay in [wholeCachePlanned] until their attempt is done, so Mix scans wait for
     * this one fetch instead of downloading the same song again.
     */
    private fun scheduleWholeSongCache(mediaItem: MediaItem?) {
        wholeCacheJob?.cancel()
        activeWholeCacheWriter?.cancel()
        if (mediaItem == null || !::player.isInitialized) return
        if (!cachedCacheWholeSong || !cachedSongCacheEnabled) return
        if (::listenTogetherManager.isInitialized && listenTogetherManager.isInRoom) return

        val targetId = mediaItem.mediaId
        if (targetId.isBlank()) return

        // Next two songs in play order (shuffle/repeat-aware, deduplicated), captured on this
        // thread before launching, like warmUpcomingStreams.
        val upcomingItems = mutableListOf<MediaItem>()
        runCatching {
            var index = player.nextMediaItemIndex
            var taken = 0
            while (index != C.INDEX_UNSET && upcomingItems.size < WHOLE_CACHE_UPCOMING_COUNT && taken < 6) {
                val item = player.getMediaItemAt(index)
                if (item.mediaId.isNotBlank() && item.mediaId != targetId &&
                    upcomingItems.none { it.mediaId == item.mediaId }
                ) {
                    upcomingItems += item
                }
                index = player.currentTimeline.getNextWindowIndex(index, player.repeatMode, player.shuffleModeEnabled)
                taken++
            }
        }

        val plannedIds = mutableListOf<String>()
        if (isWholeCacheCandidate(mediaItem)) plannedIds += targetId
        upcomingItems.forEach { if (isWholeCacheCandidate(it)) plannedIds += it.mediaId }
        if (plannedIds.isEmpty()) return
        wholeCachePlanned.addAll(plannedIds)

        val startedAt = SystemClock.elapsedRealtime()
        wholeCacheJob =
            scope.launch {
                try {
                    var currentAttempted = false
                    val upcomingAttempted = mutableSetOf<String>()
                    while (isActive && player.currentMediaItem?.mediaId == targetId) {
                        if (!cachedCacheWholeSong || !cachedSongCacheEnabled) break
                        if (::listenTogetherManager.isInitialized && listenTogetherManager.isInRoom) break
                        val gated = !player.playWhenReady ||
                            mixEngine?.blending == true ||
                            !isNetworkConnected.value ||
                            (!cachedCacheWholeSongOnCellular && !isUnmeteredNetwork())
                        if (gated) {
                            delay(WHOLE_CACHE_POLL_MS)
                            continue
                        }

                        // Current song first once it has played a third (before that, the upcoming
                        // fetches below may already be running — that's the upstream staging).
                        if (!currentAttempted && isWholeCacheCandidate(mediaItem)) {
                            val durationMs =
                                player.duration.takeIf { it > 0 && it != C.TIME_UNSET }
                                    ?: mediaItem.toSong()?.durationSec?.times(1000L)?.takeIf { it > 0 }
                            if (durationMs != null && player.currentPosition >= durationMs / 3) {
                                currentAttempted = true
                                fetchWholeSongToCache(targetId)
                                continue
                            }
                        }

                        val nextItem =
                            upcomingItems.firstOrNull {
                                it.mediaId !in upcomingAttempted && isWholeCacheCandidate(it)
                            }
                        if (nextItem != null && SystemClock.elapsedRealtime() - startedAt >= WHOLE_CACHE_UPCOMING_DELAY_MS) {
                            upcomingAttempted += nextItem.mediaId
                            fetchWholeSongToCache(nextItem.mediaId)
                            continue
                        }

                        val currentPending = isWholeCacheCandidate(mediaItem) && !currentAttempted
                        val upcomingPending =
                            upcomingItems.any { it.mediaId !in upcomingAttempted && isWholeCacheCandidate(it) }
                        if (!currentPending && !upcomingPending) break
                        delay(WHOLE_CACHE_POLL_MS)
                    }
                } finally {
                    wholeCachePlanned.removeAll(plannedIds.toSet())
                }
            }
    }

    /**
     * Downloads [mediaId]'s whole file (byte 0 through its known contentLength) into the player
     * cache without a player, via [CacheWriter] keyed by the bare mediaId — the same key playback
     * writes under. Fails silently (returns false; the song just streams as before): an expired
     * URL is invalidated and retried once with a fresh one. Completion is verified gap-free
     * ([mixCachedWhole]), never trusted from "no exception".
     */
    private suspend fun fetchWholeSongToCache(mediaId: String) {
        if (wholeCacheInFlight.contains(mediaId)) return
        wholeCacheInFlight += mediaId
        try {
            withContext(Dispatchers.IO) {
                if (mixCachedWhole(mediaId) || isDownloadInFlight(mediaId)) return@withContext
                var attempt = 0
                while (attempt < WHOLE_CACHE_MAX_ATTEMPTS && isActive) {
                    attempt++
                    // Resolves + stores the stream URL and FormatEntity; false when there is
                    // nothing to fetch (local, quality-change bypass, offline, no stream).
                    if (!fetchAndCacheStreamUrl(mediaId)) return@withContext
                    if (mixCachedWhole(mediaId)) return@withContext
                    val length =
                        database.song(mediaId).first()?.format?.contentLength?.takeIf { it > 0 }
                            ?: return@withContext
                    val stream = songUrlCache[mediaId] ?: return@withContext
                    val writer =
                        CacheWriter(
                            CacheDataSource
                                .Factory()
                                .setCache(playerCache)
                                .setUpstreamDataSourceFactory(cacheUpstreamDataSourceFactory())
                                .createDataSource(),
                            DataSpec
                                .Builder()
                                .setUri(stream.url.toUri())
                                .setKey(mediaId)
                                .setPosition(0L)
                                .setLength(length)
                                .setHttpRequestHeaders(stream.requestHeaders)
                                .build(),
                            null,
                            null,
                        )
                    activeWholeCacheWriter = writer
                    val failure =
                        try {
                            writer.cache()
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            e
                        } finally {
                            if (activeWholeCacheWriter === writer) activeWholeCacheWriter = null
                        }
                    if (failure == null && mixCachedWhole(mediaId)) return@withContext
                    songUrlCache.invalidate(mediaId)
                    Timber.tag(TAG).d(
                        "Whole-song cache fetch incomplete for $mediaId (attempt $attempt): ${failure?.message ?: "holes remain"}",
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Whole-song cache fetch failed for $mediaId")
        } finally {
            wholeCacheInFlight -= mediaId
        }
    }

    /**
     * Marks [mediaId] as belonging to the Cache Playlist by setting [dateDownload],
     * but ONLY if the full file (byte 0 through contentLength) is actually present
     * in playerCache. This must only be called from a genuine "track finished
     * naturally" signal (see onMediaItemTransition's AUTO-reason handling) â€”
     * never from raw dataSpec/chunk resolution, since the player's background
     * prefetch can finish downloading a short file in seconds, long before the
     * user has actually listened to it (or even if they skipped away early).
     *
     * No-op if already marked downloaded, or if we don't yet know the file's
     * contentLength (FormatEntity not fetched yet).
     */
    private suspend fun markCachedIfFullyDownloaded(mediaId: String) {
        val song = database.song(mediaId).first() ?: return
        if (song.song.dateDownload != null || song.song.isDownloaded) return
        val contentLength = song.format?.contentLength ?: return
        if (!playerCache.isCached(mediaId, 0, contentLength)) return
        database.query {
            update(song.song.copy(dateDownload = java.time.LocalDateTime.now()))
        }
    }

    fun playQueue(
        queue: Queue,
        playWhenReady: Boolean = true,
        restoringQueue: Boolean = false,
    ) {
        if (!playerInitialized.value) {
            Timber.tag(TAG).w("playQueue called before player initialization, queuing request")
            scope.launch {
                playerInitialized.first { it }
                playQueue(queue, playWhenReady)
            }
            return
        }

        currentQueue = queue
        queueTitle = null
        if (!restoringQueue && mixDj.onNow) {
            mixDj.setOn(false)
            mixDjJob?.cancel()
            mixDjSoonJob?.cancel()
        }
        djUserQueuedIds.clear()
        val persistShuffleAcrossQueues = dataStore.get(PersistentShuffleAcrossQueuesKey, false)
        if (!persistShuffleAcrossQueues && !restoringQueue) {
            player.shuffleModeEnabled = false
        }
        originalQueueSize = 0
        if (queue.preloadItem != null) {
            player.setMediaItem(queue.preloadItem!!.toMediaItem())
            player.prepare()
            player.playWhenReady = playWhenReady
        }
        scope.launch(SilentHandler) {
            val initialStatus =
                withContext(Dispatchers.IO) {
                    queue
                        .getInitialStatus()
                        .filterExplicit(dataStore.get(HideExplicitKey, false))
                        .filterVideoSongs(dataStore.get(HideVideoSongsKey, false))
                }
            if (queue.preloadItem != null && player.playbackState == STATE_IDLE) return@launch
            if (initialStatus.title != null) {
                queueTitle = initialStatus.title
            }
            if (initialStatus.items.isEmpty()) return@launch
            // Track original queue size for shuffle playlist first feature
            originalQueueSize = initialStatus.items.size
            if (queue.preloadItem != null) {
                player.addMediaItems(
                    0,
                    initialStatus.items.subList(0, initialStatus.mediaItemIndex),
                )
                player.addMediaItems(
                    initialStatus.items.subList(
                        initialStatus.mediaItemIndex + 1,
                        initialStatus.items.size,
                    ),
                )
            } else {
                player.setMediaItems(
                    initialStatus.items,
                    if (initialStatus.mediaItemIndex >
                        0
                    ) {
                        initialStatus.mediaItemIndex
                    } else {
                        0
                    },
                    initialStatus.position,
                )
                player.prepare()
                player.playWhenReady = playWhenReady
            }

            if (player.shuffleModeEnabled) {
                val shufflePlaylistFirst = dataStore.get(ShufflePlaylistFirstKey, false)
                applyShuffleOrder(player.currentMediaItemIndex, player.mediaItemCount, shufflePlaylistFirst)
            }
        }
    }

    fun adoptQueue(queue: Queue, title: String? = null, initialQueueSize: Int = 0) {
        currentQueue = queue
        queueTitle = title
        originalQueueSize = initialQueueSize
    }

    fun startRadioSeamlessly() {
        if (!playerInitialized.value) {
            Timber.tag(TAG).w("startRadioSeamlessly called before player initialization")
            return
        }

        val currentMediaMetadata = player.currentMetadata ?: return

        val currentIndex = player.currentMediaItemIndex
        val currentMediaId = currentMediaMetadata.id

        scope.launch(SilentHandler) {
            // Use simple videoId to let YouTube personalize recommendations
            val radioQueue =
                YouTubeQueue(
                    endpoint =
                        WatchEndpoint(
                            videoId = currentMediaId,
                        ),
                )

            try {
                val initialStatus =
                    withContext(Dispatchers.IO) {
                        radioQueue
                            .getInitialStatus()
                            .filterExplicit(dataStore.get(HideExplicitKey, false))
                            .filterVideoSongs(dataStore.get(HideVideoSongsKey, false))
                    }

                if (initialStatus.title != null) {
                    queueTitle = initialStatus.title
                }

                val radioItems =
                    initialStatus.items.filter { item ->
                        item.mediaId != currentMediaId
                    }

                if (radioItems.isNotEmpty()) {
                    val itemCount = player.mediaItemCount

                    if (itemCount > currentIndex + 1) {
                        player.removeMediaItems(currentIndex + 1, itemCount)
                    }

                    player.addMediaItems(currentIndex + 1, radioItems)
                    if (player.shuffleModeEnabled) {
                        val shufflePlaylistFirst = dataStore.get(ShufflePlaylistFirstKey, false)
                        applyShuffleOrder(player.currentMediaItemIndex, player.mediaItemCount, shufflePlaylistFirst)
                    }
                }

                currentQueue = radioQueue
            } catch (e: Exception) {
                try {
                    val nextResult =
                        withContext(Dispatchers.IO) {
                            YouTube.next(WatchEndpoint(videoId = currentMediaId)).getOrNull()
                        }
                    nextResult?.relatedEndpoint?.let { relatedEndpoint ->
                        val relatedPage =
                            withContext(Dispatchers.IO) {
                                YouTube.related(relatedEndpoint).getOrNull()
                            }
                        relatedPage?.songs?.let { songs ->
                            val radioItems =
                                songs
                                    .filter { it.id != currentMediaId }
                                    .map { it.toMediaItem() }
                                    .filterExplicit(cachedHideExplicit)
                                    .filterVideoSongs(cachedHideVideoSongs)

                            if (radioItems.isNotEmpty()) {
                                val itemCount = player.mediaItemCount
                                if (itemCount > currentIndex + 1) {
                                    player.removeMediaItems(currentIndex + 1, itemCount)
                                }
                                player.addMediaItems(currentIndex + 1, radioItems)
                                if (player.shuffleModeEnabled) {
                                    applyShuffleOrder(
                                        player.currentMediaItemIndex,
                                        player.mediaItemCount,
                                        cachedShufflePlaylistFirst,
                                    )
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    fun getAutomixAlbum(albumId: String) {
        scope.launch(SilentHandler) {
            YouTube
                .album(albumId)
                .onSuccess {
                    getAutomix(it.album.playlistId)
                }
        }
    }

    fun getAutomix(playlistId: String) {
        if (dataStore.get(SimilarContent, true) &&
            !(dataStore.get(DisableLoadMoreWhenRepeatAllKey, false) && player.repeatMode == REPEAT_MODE_ALL)
        ) {
            scope.launch(SilentHandler) {
                try {
                    YouTube
                        .next(WatchEndpoint(playlistId = playlistId))
                        .onSuccess { firstResult ->
                            YouTube
                                .next(WatchEndpoint(playlistId = firstResult.endpoint.playlistId))
                                .onSuccess { secondResult ->
                                    automixItems.value =
                                        secondResult.items.map { song ->
                                            song.toMediaItem()
                                        }
                                }.onFailure {
                                    if (firstResult.items.isNotEmpty()) {
                                        automixItems.value =
                                            firstResult.items.map { song ->
                                                song.toMediaItem()
                                            }
                                    }
                                }
                        }.onFailure {
                            val currentSong = player.currentMetadata
                            if (currentSong != null) {
                                // Use simple videoId for better personalized recommendations
                                YouTube
                                    .next(
                                        WatchEndpoint(
                                            videoId = currentSong.id,
                                        ),
                                    ).onSuccess { radioResult ->
                                        val filteredItems =
                                            radioResult.items
                                                .filter { it.id != currentSong.id }
                                                .map { it.toMediaItem() }
                                        if (filteredItems.isNotEmpty()) {
                                            automixItems.value = filteredItems
                                        }
                                    }.onFailure {
                                        YouTube
                                            .next(WatchEndpoint(videoId = currentSong.id))
                                            .getOrNull()
                                            ?.relatedEndpoint
                                            ?.let { relatedEndpoint ->
                                                YouTube.related(relatedEndpoint).onSuccess { relatedPage ->
                                                    val relatedItems =
                                                        relatedPage.songs
                                                            .filter { it.id != currentSong.id }
                                                            .map { it.toMediaItem() }
                                                    if (relatedItems.isNotEmpty()) {
                                                        automixItems.value = relatedItems
                                                    }
                                                }
                                            }
                                    }
                            }
                        }
                } catch (_: Exception) {
                }
            }
        }
    }

    fun addToQueueAutomix(
        item: MediaItem,
        position: Int,
    ) {
        automixItems.value =
            automixItems.value.toMutableList().apply {
                removeAt(position)
            }
        addToQueue(listOf(item))
    }

    fun playNextAutomix(
        item: MediaItem,
        position: Int,
    ) {
        automixItems.value =
            automixItems.value.toMutableList().apply {
                removeAt(position)
            }
        playNext(listOf(item))
    }

    fun clearAutomix() {
        automixItems.value = emptyList()
    }

    fun playNext(items: List<MediaItem>) {
        val markedItems = items.map { it.withDjQueuedMark() }
        // If queue is empty or player is idle, play immediately instead
        if (player.mediaItemCount == 0 || player.playbackState == STATE_IDLE) {
            djUserQueuedIds.clear()
            djUserQueuedIds.addAll(markedItems.map { it.mediaId })
            player.setMediaItems(markedItems)
            player.prepare()
            if (castConnectionHandler?.isCasting?.value != true) {
                player.play()
            }
            return
        }

        if (dataStore.get(PreventDuplicateTracksInQueueKey, false)) {
            val itemIds = items.map { it.mediaId }.toSet()
            val indicesToRemove = mutableListOf<Int>()
            val currentIndex = player.currentMediaItemIndex

            for (i in 0 until player.mediaItemCount) {
                if (i != currentIndex && player.getMediaItemAt(i).mediaId in itemIds) {
                    indicesToRemove.add(i)
                }
            }

            // Remove from highest index to lowest to maintain index stability
            indicesToRemove.sortedDescending().forEach { index ->
                player.removeMediaItem(index)
            }
        }

        val insertIndex = player.currentMediaItemIndex + 1
        val shuffleEnabled = player.shuffleModeEnabled

        djUserQueuedIds.addAll(markedItems.map { it.mediaId })
        // Insert items immediately after the current item in the window/index space
        player.addMediaItems(insertIndex, markedItems)
        player.prepare()

        if (shuffleEnabled) {
            // Rebuild shuffle order so that newly inserted items are played next
            val timeline = player.currentTimeline
            if (!timeline.isEmpty) {
                val size = timeline.windowCount
                val currentIndex = player.currentMediaItemIndex

                // Newly inserted indices are a contiguous range [insertIndex, insertIndex + items.size)
                val newIndices = (insertIndex until (insertIndex + items.size)).toSet()

                // Collect existing shuffle traversal order excluding current index
                val orderAfter = mutableListOf<Int>()
                var idx = currentIndex
                while (true) {
                    idx = timeline.getNextWindowIndex(idx, Player.REPEAT_MODE_OFF, /*shuffleModeEnabled=*/true)
                    if (idx == C.INDEX_UNSET) break
                    if (idx != currentIndex) orderAfter.add(idx)
                }

                val prevList = mutableListOf<Int>()
                var pIdx = currentIndex
                while (true) {
                    pIdx = timeline.getPreviousWindowIndex(pIdx, Player.REPEAT_MODE_OFF, /*shuffleModeEnabled=*/true)
                    if (pIdx == C.INDEX_UNSET) break
                    if (pIdx != currentIndex) prevList.add(pIdx)
                }
                prevList.reverse() // preserve original forward order

                val existingOrder = (prevList + orderAfter).filter { it != currentIndex && it !in newIndices }

                // Build new shuffle order: current -> newly inserted (in insertion order) -> rest
                val nextBlock = (insertIndex until (insertIndex + items.size)).toList()
                val finalOrder = IntArray(size)
                var pos = 0
                prevList
                    .filter { it !in newIndices }
                    .forEach { if (it in 0 until size) finalOrder[pos++] = it }
                finalOrder[pos++] = currentIndex
                nextBlock.forEach { if (it in 0 until size) finalOrder[pos++] = it }
                orderAfter
                    .filter { it !in newIndices }
                    .forEach { if (pos < size) finalOrder[pos++] = it }

                // Fill any missing indices (safety) to ensure a full permutation
                if (pos < size) {
                    for (i in 0 until size) {
                        if (!finalOrder.contains(i)) {
                            finalOrder[pos++] = i
                            if (pos == size) break
                        }
                    }
                }

                player.setShuffleOrder(DefaultShuffleOrder(finalOrder, System.currentTimeMillis()))
            }
        }
    }

    fun addToQueue(items: List<MediaItem>) {
        val markedItems = items.map { it.withDjQueuedMark() }
        if (dataStore.get(PreventDuplicateTracksInQueueKey, false)) {
            val itemIds = items.map { it.mediaId }.toSet()
            val indicesToRemove = mutableListOf<Int>()
            val currentIndex = player.currentMediaItemIndex

            for (i in 0 until player.mediaItemCount) {
                if (i != currentIndex && player.getMediaItemAt(i).mediaId in itemIds) {
                    indicesToRemove.add(i)
                }
            }

            // Remove from highest index to lowest to maintain index stability
            indicesToRemove.sortedDescending().forEach { index ->
                player.removeMediaItem(index)
            }
        }

        djUserQueuedIds.addAll(markedItems.map { it.mediaId })
        // Before the app-added songs (auto load-more), not after them — unless already playing among those,
        // where the songs go right after the playing one like Play next.
        val firstAdded = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).djAutoplayMark }
        val insertAt = when {
            firstAdded == null -> player.mediaItemCount
            firstAdded > player.currentMediaItemIndex -> firstAdded
            else -> (player.currentMediaItemIndex + 1).coerceIn(0, player.mediaItemCount)
        }
        player.addMediaItems(insertAt, markedItems)
        if (player.shuffleModeEnabled) {
            val shufflePlaylistFirst = dataStore.get(ShufflePlaylistFirstKey, false)
            applyShuffleOrder(player.currentMediaItemIndex, player.mediaItemCount, shufflePlaylistFirst)
        }
        player.prepare()
    }

    /** Marks the item at [index] as queued by the listener (queue drags), so DJ mode leaves it in place. */
    internal fun markDjQueuedAt(index: Int) {
        if (index !in 0 until player.mediaItemCount) return
        if (index == player.currentMediaItemIndex) return
        val item = player.getMediaItemAt(index)
        if (!item.djQueuedMark) {
            player.replaceMediaItem(index, item.withDjQueuedMark())
        }
        djUserQueuedIds += item.mediaId
    }

    fun toggleLibrary() {
        scope.launch {
            val songToToggle = currentSong.first()
            songToToggle?.let {
                val isInLibrary = it.song.inLibrary != null
                val token = if (isInLibrary) it.song.libraryRemoveToken else it.song.libraryAddToken

                token?.let { feedbackToken ->
                    YouTube.feedback(listOf(feedbackToken))
                }

                database.query {
                    update(it.song.toggleLibrary())
                }
                currentMediaMetadata.value = player.currentMetadata
            }
        }
    }

    fun toggleLike() {
        scope.launch {
            val songToToggle = currentSong.first()
            songToToggle?.let { librarySong ->
                val songEntity = librarySong.song

                // For podcast episodes, toggle save for later instead of like
                if (songEntity.isEpisode) {
                    toggleEpisodeSaveForLater(songEntity)
                    return@let
                }

                val song = songEntity.toggleLike(syncToYouTube = false)

                updateNotification(isLiked = song.liked)
                updateWidgetUI(player.isPlaying, isLiked = song.liked)

                database.query {
                    update(song)
                    syncUtils.likeSong(song)

                    if (dataStore.get(AutoDownloadOnLikeKey, false) && song.liked) {
                        val downloadRequest =
                            androidx.media3.exoplayer.offline.DownloadRequest
                                .Builder(song.id, song.id.toUri())
                                .setCustomCacheKey(song.id)
                                .setData(song.title.toByteArray())
                                .build()
                        androidx.media3.exoplayer.offline.DownloadService.sendAddDownload(
                            this@MusicService,
                            ExoDownloadService::class.java,
                            downloadRequest,
                            false,
                        )
                    }
                }
                currentMediaMetadata.value = player.currentMetadata
            }
        }
    }

    fun addToTargetPlaylist() {
        scope.launch {
            val currentSong = currentSong.first() ?: return@launch
            val targetPlaylistId = dataStore.get(AndroidAutoTargetPlaylistKey, MediaSessionConstants.TARGET_PLAYLIST_AUTO)

            if (targetPlaylistId == MediaSessionConstants.TARGET_PLAYLIST_AUTO) {
                Handler(Looper.getMainLooper()).post {
                    Toast
                        .makeText(
                            this@MusicService,
                            getString(R.string.android_auto_target_playlist_not_set),
                            Toast.LENGTH_SHORT,
                        ).show()
                }
                return@launch
            }

            val targetPlaylist = database.playlist(targetPlaylistId).first()
            if (targetPlaylist != null) {
                database.addSongsToPlaylist(targetPlaylist, listOf(currentSong.id to null), prepend = true)
            }
        }
    }

    private suspend fun toggleEpisodeSaveForLater(songEntity: com.metrolist.music.db.entities.SongEntity) {
        val isCurrentlySaved = songEntity.inLibrary != null
        val shouldBeSaved = !isCurrentlySaved

        updateNotification(isLiked = shouldBeSaved)
        updateWidgetUI(player.isPlaying, isLiked = shouldBeSaved)

        // Update database first (optimistic update)
        // Also ensure isEpisode = true so it appears in saved episodes list
        database.query {
            update(
                songEntity.copy(
                    inLibrary = if (isCurrentlySaved) null else java.time.LocalDateTime.now(),
                    isEpisode = true,
                ),
            )
        }
        currentMediaMetadata.value = player.currentMetadata

        // Sync with YouTube (handles login check internally)
        val setVideoId = if (isCurrentlySaved) database.getSetVideoId(songEntity.id)?.setVideoId else null
        syncUtils.saveEpisode(songEntity.id, shouldBeSaved, setVideoId)
    }

    fun toggleStartRadio() {
        startRadioSeamlessly()
    }

    private fun seedLoudnessCacheFromPrefs() {
        val prefs = startupPrefs!!
        normalizationEnabledCached = prefs[AudioNormalizationKey] ?: true
        loudnessLevelCached = prefs[LoudnessLevelKey].toEnum(LoudnessLevel.BALANCED)

        Timber.tag(TAG).d(
            "Seeded loudness cache: normalization=$normalizationEnabledCached, level=$loudnessLevelCached"
        )
    }

    private fun applyCachedAudioNormalizationNow() {
        // Never change normalization gain mid-blend: the outgoing song is on main.
        if (mixEngine?.blending == true) return
        try {
            val gain = cachedNormalizationGainMb
            if (cachedNormalizationEnabled && gain != null) {
                playerNormalizationProcessors.values.forEach {
                    it.setTargetGain(gain)
                    it.enabled = true
                }
            } else {
                playerNormalizationProcessors.values.forEach { it.enabled = false }
            }
        } catch (e: Exception) {
            reportException(e)
            playerNormalizationProcessors.values.forEach { it.enabled = false }
        }
    }

    private fun setupAudioNormalization() {
        val requestGeneration = ++loudnessSetupGeneration
        loudnessSetupJob?.cancel()

        loudnessSetupJob = scope.launch {
            try {
                val currentMediaId = withContext(Dispatchers.Main) {
                    player.currentMediaItem?.mediaId
                }

                val normalizeAudio = normalizationEnabledCached

                if (normalizeAudio && currentMediaId != null) {
                    val format = withContext(Dispatchers.IO) {
                        database.format(currentMediaId).first()
                    }

                    val targetLufs = loudnessLevelCached.targetLufs

                    Timber.tag(TAG).d("Audio normalization enabled: $normalizeAudio")
                    
                    val measuredLufs: Double? = format?.perceptualLoudnessDb
                        ?: format?.loudnessDb?.let { it + LoudnessLevel.AGGRESSIVE.targetLufs }

                    withContext(Dispatchers.Main) {
                        if (!isActive || requestGeneration != loudnessSetupGeneration) return@withContext
                        if (player.currentMediaItem?.mediaId != currentMediaId) return@withContext

                        when {
                            measuredLufs != null -> {
                                val loudnessDb = measuredLufs - targetLufs
                                val targetGain = (-loudnessDb * 100.0).toInt()
                                val clampedGain = targetGain.coerceIn(MIN_GAIN_MB, MAX_GAIN_MB)

                                cachedNormalizationGainMb = clampedGain
                                cachedNormalizationEnabled = true
                                if (mixEngine?.blending == true) {
                                    playerNormalizationProcessors[player]?.let {
                                        it.setTargetGain(clampedGain)
                                        it.enabled = true
                                    }
                                } else {
                                    playerNormalizationProcessors.values.forEach {
                                        it.setTargetGain(clampedGain)
                                        it.enabled = true
                                    }
                                }
                            }
                            format == null -> {
                                Timber.tag(TAG).d("Loudness row not ready yet; keeping cached normalization state")
                                if (mixEngine?.blending == true) return@withContext
                            }
                            else -> {
                                cachedNormalizationGainMb = 0
                                cachedNormalizationEnabled = false
                                if (mixEngine?.blending == true) return@withContext
                                playerNormalizationProcessors.values.forEach {
                                    it.setTargetGain(0)
                                    it.enabled = false
                                }
                            }
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        if (!isActive || requestGeneration != loudnessSetupGeneration) return@withContext
                        cachedNormalizationGainMb = null
                        cachedNormalizationEnabled = false
                        playerNormalizationProcessors.values.forEach { it.enabled = false }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportException(e)
                playerNormalizationProcessors.values.forEach { it.enabled = false }
            }
        }
    }

    private fun openAudioEffectSession() {
        val audioSessionId = player.audioSessionId
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId <= 0) {
            return
        }

        if (isAudioEffectSessionOpened && openedAudioEffectSessionId == audioSessionId) {
            return
        }

        if (isAudioEffectSessionOpened && openedAudioEffectSessionId > 0) {
            closeAudioEffectSession(sessionIdOverride = openedAudioEffectSessionId, clearNormalizationCache = false)
        }

        isAudioEffectSessionOpened = true
        openedAudioEffectSessionId = audioSessionId

        sendBroadcast(
            Intent(android.media.audiofx.AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
                putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE, android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC)
            },
        )
    }

    private fun closeAudioEffectSession(sessionIdOverride: Int? = null, clearNormalizationCache: Boolean = true) {
        val sessionIdToClose = sessionIdOverride ?: openedAudioEffectSessionId

        loudnessSetupGeneration++
        loudnessSetupJob?.cancel()
        loudnessSetupJob = null

        // Guard: only release/reset state if closing the currently active session
        val isClosingCurrentSession =
            isAudioEffectSessionOpened &&
                    openedAudioEffectSessionId != C.AUDIO_SESSION_ID_UNSET &&
                    sessionIdToClose == openedAudioEffectSessionId

        if (isClosingCurrentSession) {

            isAudioEffectSessionOpened = false
            openedAudioEffectSessionId = C.AUDIO_SESSION_ID_UNSET
        }

        if (sessionIdToClose != C.AUDIO_SESSION_ID_UNSET && sessionIdToClose > 0) {
            sendBroadcast(
                Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionIdToClose)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                },
            )
        }
    }

    private var previousMediaItemIndex = C.INDEX_UNSET
    private var previousEpisodeId: String? = null

    // Tracks the mediaId that was playing immediately before the current
    // onMediaItemTransition call, so we can decide whether IT finished
    // naturally (and is therefore safe to mark as fully cached).
    private var lastTransitionedMediaId: String? = null
    private var previousEpisodePosition: Long = 0L

    /**
     * Save podcast episode playback position to database.
     * Only saves if the item is an episode and position is meaningful (> 3 seconds).
     */
    private fun saveEpisodePosition(
        episodeId: String,
        positionMs: Long,
    ) {
        if (positionMs < 3000) return // Don't save if less than 3 seconds played
        scope.launch(Dispatchers.IO + SilentHandler) {
            database.updatePlaybackPosition(episodeId, positionMs)
            Timber.tag(TAG).d("Saved episode position: $episodeId at ${positionMs}ms")
        }
    }

    /**
     * Restore podcast episode playback position from database.
     * Seeks to saved position if available.
     */
    private fun restoreEpisodePosition(episodeId: String) {
        scope.launch(Dispatchers.IO + SilentHandler) {
            val savedPosition = database.getPlaybackPosition(episodeId)
            if (savedPosition != null && savedPosition > 0) {
                withContext(Dispatchers.Main) {
                    if (player.currentMediaItem?.mediaId == episodeId) {
                        player.seekTo(savedPosition)
                        Timber.tag(TAG).d("Restored episode position: $episodeId to ${savedPosition}ms")
                    }
                }
            }
        }
    }

    override fun onMediaItemTransition(
        mediaItem: MediaItem?,
        reason: Int,
    ) {
        // The track that was playing before this transition only gets marked as
        // "fully cached" if it advanced AUTOmatically (i.e. it actually finished),
        // never on a manual skip/seek. lastTransitionedMediaId must be read BEFORE
        // it gets overwritten below.
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            lastTransitionedMediaId?.let { previousId ->
                scope.launch(Dispatchers.IO) { markCachedIfFullyDownloaded(previousId) }
            }
        }
        lastTransitionedMediaId = mediaItem?.mediaId

        // SPEC_SPOTIFY_CANVAS Phase 5 retired the track-change prefetch: spec §6.1 forbids any
        // network fetch before a completed 1s hold, so fetching moved to the long-press handler
        // in the player UI. Nothing here touches Canvas either way.

        initialBufferRecoveryJob?.cancel()
        initialBufferRecoveryJob = null
        initialBufferRecoveryAttemptedMediaId = null
        retryJob?.cancel()
        retryJob = null
        networkWaitJob?.cancel()
        networkWaitJob = null
        waitingForNetworkConnection.value = false
        pausedDueToNetworkError = false
        cancelHealthyPlaybackReset()
        updateInitialBufferRecovery(player.playbackState)

        // Social playback tracking: notify tracker of media item transition
        if (!listenTogetherManager.isInRoom) {
            playbackProgressTracker.onMediaItemTransition(mediaItem, reason, currentPlaylistId)
        }

        scheduleMixScans()
        djAhead()
        // The song changed: which silence handling applies (edge trim vs Media3 skipper) follows the new song.
        applySkipSilence()

        previousEpisodeId?.let { episodeId ->
            if (previousEpisodePosition > 0) {
                saveEpisodePosition(episodeId, previousEpisodePosition)
            }
        }
        previousEpisodeId = null
        previousEpisodePosition = 0L

        val newMetadata = mediaItem?.metadata
        if (newMetadata?.isEpisode == true) {
            previousEpisodeId = newMetadata.id
            scope.launch {
                delay(100)
                restoreEpisodePosition(newMetadata.id)
            }
        }

        // Force Repeat One if the player ignored it and auto-advanced
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            if (player.repeatMode == REPEAT_MODE_ONE &&
                previousMediaItemIndex != C.INDEX_UNSET &&
                previousMediaItemIndex != player.currentMediaItemIndex
            ) {
                player.seekTo(previousMediaItemIndex, 0)
            }
        }
        previousMediaItemIndex = player.currentMediaItemIndex

        lastPlaybackSpeed = -1.0f // force update song

        setupAudioNormalization()

        scrobbleManager?.onSongStop()
        if (player.playWhenReady && player.playbackState == Player.STATE_READY) {
            scrobbleManager?.onSongStart(player.currentMetadata, duration = player.duration)
        }

        // Skip if this change was triggered by Cast sync (to prevent loops)
        if (castConnectionHandler?.isCasting?.value == true &&
            castConnectionHandler?.isSyncingFromCast != true &&
            mediaItem != null
        ) {
            val metadata = mediaItem.metadata
            if (metadata != null) {
                // Try to navigate to the item if it's already in Cast queue
                // This avoids a full reload which causes the widget to refresh
                val navigated = castConnectionHandler?.navigateToMediaIfInQueue(metadata.id) ?: false
                if (!navigated) {
                    castConnectionHandler?.loadMedia(metadata)
                }
            }
        }

        if (cachedAutoLoadMore &&
            reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT &&
            player.mediaItemCount - player.currentMediaItemIndex <= 5 &&
            currentQueue.hasNextPage() &&
            !(cachedDisableLoadMoreWhenRepeatAll && player.repeatMode == REPEAT_MODE_ALL)
        ) {
            scope.launch(SilentHandler) {
                val mediaItems =
                    withContext(Dispatchers.IO) {
                        currentQueue
                            .nextPage()
                            .filterExplicit(cachedHideExplicit)
                            .filterVideoSongs(cachedHideVideoSongs)
                    }
                if (player.playbackState != STATE_IDLE && mediaItems.isNotEmpty()) {
                    // Marked as app-added: DJ ordering stays within either side of them (see djAutoplayLimit).
                    player.addMediaItems(mediaItems.map { it.withDjAutoplayMark() })
                    if (player.shuffleModeEnabled) {
                        applyShuffleOrder(player.currentMediaItemIndex, player.mediaItemCount, cachedShufflePlaylistFirst)
                    }
                }
            }
        }

        if (cachedPersistentQueue) {
            saveQueueToDisk()
        }

        // Warm stream URLs for upcoming tracks (background IO only — never blocks
        // playback or the transition work above).
        warmUpcomingStreams()
        scheduleWholeSongCache(mediaItem)
    }

    override fun onPlaybackStateChanged(
        @Player.State playbackState: Int,
    ) {
        updateInitialBufferRecovery(playbackState)

        if (playbackState == Player.STATE_ENDED) {
            // Check sleep timer guard - don't autoplay/repeat if sleep timer will pause
            val timer = sleepTimer ?: return
            if (timer.isActive && timer.pauseWhenSongEnd) {
                return
            }

            val repeatMode = player.repeatMode

            if (repeatMode == REPEAT_MODE_ALL && player.mediaItemCount > 0) {
                player.seekTo(0, 0)
                player.prepare()
                player.play()
                return
            }

            if (repeatMode == REPEAT_MODE_ONE) {
                player.seekTo(player.currentMediaItemIndex, 0)
                player.prepare()
                player.play()
                return
            }

            if (cachedAutoplay && player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
                player.prepare()
                if (castConnectionHandler?.isCasting?.value != true) {
                    player.play()
                }
            }
        }

        // Save state when playback state changes (but not during silence skipping)
        if (cachedPersistentQueue && !isSilenceSkipping) {
            saveQueueToDisk()
        }

        if (playbackState == Player.STATE_READY) {
            waitingForNetworkConnection.value = false
            networkWaitJob?.cancel()
            networkWaitJob = null
            retryJob?.cancel()

            // Counters re-arm only after 30s of healthy playback of this song (upstream #7),
            // scheduled here; a flaky song that errors within that window keeps its counts.
            player.currentMediaItem?.mediaId?.let { mediaId ->
                scheduleHealthyPlaybackReset(mediaId)
            }
        }

        if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
            scrobbleManager?.onSongStop()
        }

        // Social playback tracking: stop tracking on idle/ended
        if (!listenTogetherManager.isInRoom) {
            playbackProgressTracker.onPlaybackStateChanged(playbackState)
        }
    }

    override fun onPlayWhenReadyChanged(
        playWhenReady: Boolean,
        reason: Int,
    ) {
        // Safety net: if local player tries to start while casting, immediately pause it
        if (playWhenReady && castConnectionHandler?.isCasting?.value == true) {
            player.pause()
            return
        }

        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
            if (playWhenReady) {
                isPausedByVolumeMute = false
            }

            if (!playWhenReady && !isPausedByVolumeMute) {
                wasPlayingBeforeVolumeMute = false
            }
        }

        if (!playWhenReady) {
            val currentMetadata = player.currentMediaItem?.metadata
            if (currentMetadata?.isEpisode == true && player.currentPosition > 0) {
                saveEpisodePosition(currentMetadata.id, player.currentPosition)
                previousEpisodePosition = player.currentPosition
            }
        }

        if (playWhenReady) {
            applyCachedAudioNormalizationNow()
        }

        updateInitialBufferRecovery(player.playbackState)
    }

    private fun updateInitialBufferRecovery(
        @Player.State playbackState: Int,
    ) {
        val mediaId = player.currentMediaItem?.mediaId
        val shouldWatch =
            playbackState == Player.STATE_BUFFERING &&
                player.playWhenReady &&
                player.currentPosition < INITIAL_BUFFER_RECOVERY_POSITION_MS &&
                mediaId != null &&
                initialBufferRecoveryAttemptedMediaId != mediaId

        if (!shouldWatch) {
            initialBufferRecoveryJob?.cancel()
            initialBufferRecoveryJob = null
            return
        }
        if (initialBufferRecoveryJob?.isActive == true) return

        initialBufferRecoveryJob =
            scope.launch {
                delay(INITIAL_BUFFER_RECOVERY_DELAY_MS)
                if (player.playbackState != Player.STATE_BUFFERING ||
                    !player.playWhenReady ||
                    player.currentPosition >= INITIAL_BUFFER_RECOVERY_POSITION_MS ||
                    player.currentMediaItem?.mediaId != mediaId
                ) {
                    return@launch
                }

                initialBufferRecoveryAttemptedMediaId = mediaId
                val failedStreamClient = songUrlCache.clientName(mediaId)
                Timber.tag(TAG).w(
                    "Initial stream stalled, refreshing mediaId=%s client=%s",
                    mediaId,
                    failedStreamClient ?: "unknown",
                )
                performAggressiveCacheClear(mediaId)
                refreshStreamAndRetry(
                    mediaId = mediaId,
                    failedStreamClient = failedStreamClient,
                    refreshCipherConfig = false,
                    retryReason = "initial buffer stall",
                )
            }
    }

    override fun onEvents(
        player: Player,
        events: Player.Events,
    ) {
        if (events.containsAny(
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
            )
        ) {
            val isBufferingOrReady =
                player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY
            if (isBufferingOrReady && player.playWhenReady) {
                val focusGranted = requestAudioFocus()
                if (focusGranted) {
                    openAudioEffectSession()
                }
            } else if (player.playbackState == Player.STATE_IDLE) {
                closeAudioEffectSession()
            }
        }
        if (events.containsAny(EVENT_TIMELINE_CHANGED, EVENT_POSITION_DISCONTINUITY)) {
            currentMediaMetadata.value = player.currentMetadata
        }

        if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED)) {
            updateWidgetUI(player.isPlaying)
            if (player.isPlaying) {
                discordIntentionalDisconnect = false
                screenOffHandler.removeCallbacks(screenOffTimeout)
                screenOffHandler.removeCallbacks(pauseTimeout)
                startWidgetUpdates()
            } else {
                stopWidgetUpdates()
                if (isScreenOff) {
                    screenOffHandler.removeCallbacks(screenOffTimeout)
                    screenOffHandler.postDelayed(screenOffTimeout, 600_000)
                } else {
                    screenOffHandler.postDelayed(pauseTimeout, 60_000)
                }
            }
        }

        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_IS_PLAYING_CHANGED,
            )
        ) {
            syncDiscordState()
        }

        if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED)) {
            scrobbleManager?.onPlayerStateChanged(player.isPlaying, player.currentMetadata, duration = player.duration)
        }
    }

    override fun onTimelineChanged(
        timeline: Timeline,
        reason: Int,
    ) {
        super.onTimelineChanged(timeline, reason)
        // The trimmer follows the queue as it is now (edits don't flush the audio processors).
        mixEdgeSilence.timelineChanged(timeline)
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        mixEdgeSilence.shuffle = shuffleModeEnabled
        updateNotification()
        if (shuffleModeEnabled) {
            if (player.mediaItemCount == 0) return

            val shufflePlaylistFirst = dataStore.get(ShufflePlaylistFirstKey, false)
            val currentIndex = player.currentMediaItemIndex
            val totalCount = player.mediaItemCount

            applyShuffleOrder(currentIndex, totalCount, shufflePlaylistFirst)
        }

        if (dataStore.get(RememberShuffleAndRepeatKey, true)) {
            scope.launch {
                safeDataStoreEdit { settings ->
                    settings[ShuffleModeKey] = shuffleModeEnabled
                }
            }
        }

        if (cachedPersistentQueue) {
            saveQueueToDisk()
        }
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        mixEdgeSilence.repeatMode = repeatMode
        updateNotification()
        scope.launch {
            safeDataStoreEdit { settings ->
                settings[RepeatModeKey] = repeatMode
            }
        }

        if (cachedPersistentQueue) {
            saveQueueToDisk()
        }
    }

    /**
     * Applies a new shuffle order to the player, maintaining the current item's position.
     * If `shufflePlaylistFirst` is true, it attempts to shuffle original items separately from added items.
     */
    private fun applyShuffleOrder(
        currentIndex: Int,
        totalCount: Int,
        shufflePlaylistFirst: Boolean,
    ) {
        if (totalCount == 0) return

        if (shufflePlaylistFirst && originalQueueSize > 0 && originalQueueSize < totalCount) {
            // Shuffle original items and added items separately
            val originalIndices = (0 until originalQueueSize).filter { it != currentIndex }.toMutableList()
            val addedIndices = (originalQueueSize until totalCount).filter { it != currentIndex }.toMutableList()

            originalIndices.shuffle()
            addedIndices.shuffle()

            val shuffledIndices = IntArray(totalCount)
            var pos = 0
            shuffledIndices[pos++] = currentIndex

            if (currentIndex < originalQueueSize) {
                originalIndices.forEach { shuffledIndices[pos++] = it }
                addedIndices.forEach { shuffledIndices[pos++] = it }
            } else {
                (0 until originalQueueSize).shuffled().forEach { shuffledIndices[pos++] = it }
                addedIndices.forEach { shuffledIndices[pos++] = it }
            }
            player.setShuffleOrder(DefaultShuffleOrder(shuffledIndices, System.currentTimeMillis()))
        } else {
            val shuffledIndices = IntArray(totalCount) { it }
            shuffledIndices.shuffle()
            // Ensure current item is first in the shuffle order
            val currentItemIndexInShuffled = shuffledIndices.indexOf(currentIndex)
            if (currentItemIndexInShuffled != -1) { // Should always be true if totalCount > 0
                val temp = shuffledIndices[0]
                shuffledIndices[0] = shuffledIndices[currentItemIndexInShuffled]
                shuffledIndices[currentItemIndexInShuffled] = temp
            }
            player.setShuffleOrder(DefaultShuffleOrder(shuffledIndices, System.currentTimeMillis()))
        }
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        super.onPlaybackParametersChanged(playbackParameters)
        if (playbackParameters.speed != lastPlaybackSpeed) {
            Timber.tag("DiscordSvc").d("onPlaybackParametersChanged: speed changed %s -> %s", lastPlaybackSpeed, playbackParameters.speed)
            lastPlaybackSpeed = playbackParameters.speed
            DiscordRpcManager.notifySettingsChanged()
            scope.launch {
                delay(1000)
                if (player.playWhenReady && player.playbackState == Player.STATE_READY) {
                    syncDiscordState()
                }
            }
        }
    }

    /**
     * Extracts the HTTP response code from an error's cause chain.
     * Returns null if no HTTP response code is found.
     */
    private fun getHttpResponseCode(error: PlaybackException): Int? {
        var cause: Throwable? = error.cause
        while (cause != null) {
            if (cause is HttpDataSource.InvalidResponseCodeException) {
                return cause.responseCode
            }
            cause = cause.cause
        }
        return null
    }

    /**
     * Checks if the error is caused by an expired/forbidden URL (HTTP 403 or 410).
     * This typically happens when a YouTube stream URL expires.
     */
    private fun isExpiredUrlError(error: PlaybackException): Boolean {
        val responseCode = getHttpResponseCode(error)
        return responseCode == 403 || responseCode == 410
    }

    /**
     * Checks if the error is a Range Not Satisfiable error (HTTP 416).
     * This happens when cached data doesn't match the actual stream size.
     */
    private fun isRangeNotSatisfiableError(error: PlaybackException): Boolean {
        val responseCode = getHttpResponseCode(error)
        return responseCode == 416
    }

    /**
     * Checks if the error is a "page needs to be reloaded" error.
     * This is a YouTube-specific error that requires refreshing the stream.
     */
    private fun isPageReloadError(error: PlaybackException): Boolean {
        val errorMessage = error.message?.lowercase() ?: ""
        val causeMessage = error.cause?.message?.lowercase() ?: ""
        val innerCauseMessage =
            error.cause
                ?.cause
                ?.message
                ?.lowercase() ?: ""

        val reloadKeywords =
            listOf(
                "page needs to be reloaded",
                "pagina deve essere ricaricata",
                "la pagina deve essere ricaricata",
                "page must be reloaded",
                "reload",
                "ricaricata",
            )

        return reloadKeywords.any { keyword ->
            errorMessage.contains(keyword) ||
                causeMessage.contains(keyword) ||
                innerCauseMessage.contains(keyword)
        }
    }

    private fun isNetworkRelatedError(error: PlaybackException): Boolean {
        // Don't treat specific errors as network errors - they need special handling
        if (isExpiredUrlError(error) || isRangeNotSatisfiableError(error) || isPageReloadError(error)) {
            return false
        }
        return error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ||
            error.cause is java.net.ConnectException ||
            error.cause is java.net.UnknownHostException ||
            (error.cause as? PlaybackException)?.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
    }

    /**
     * Checks if the error is caused by AudioTrack write or initialization failures.
     * These errors indicate the audio renderer is in a corrupted/invalid state.
     */
    private fun isAudioRendererError(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
            (error.cause as? PlaybackException)?.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ||
            (error.cause as? PlaybackException)?.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED

    /**
     * Checks if the error is an IO_FILE_NOT_FOUND (ENOENT).
     *
     * In practice this surfaces when the player cache reports a chunk as cached
     * but the backing file has been evicted/removed (e.g. LRU eviction racing
     * with a buffer read, an external cache wipe, or partial corruption).
     * CacheDataSource then falls back to the upstream DefaultDataSource with a
     * URI that is just the bare mediaId (no scheme), which is interpreted as a
     * local file path and fails to open.
     */
    private fun isFileNotFoundError(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
            (error.cause as? PlaybackException)?.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND

    private fun isRemotePlaybackError(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_REMOTE_ERROR

    /**
     * Decoder/parser failures: the bytes being fed to the decoder are bad (corrupt cache entry
     * or a stream that doesn't decode), so recovery drops the local entries and streams fresh
     * instead of skipping a song that may simply have a broken cached copy.
     */
    private fun isDecodingError(error: PlaybackException): Boolean {
        fun codeOf(e: PlaybackException): Int {
            val causeCode = (e.cause as? PlaybackException)?.errorCode
            return if (causeCode != null && causeCode != PlaybackException.ERROR_CODE_UNSPECIFIED) {
                causeCode
            } else {
                e.errorCode
            }
        }
        return codeOf(error) in DECODING_ERROR_CODES
    }

    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)

        if (!playerInitialized.value) {
            Timber.tag(TAG).e(error, "Player error occurred but player not initialized")
            return
        }

        val mediaId = player.currentMediaItem?.mediaId
        val failedStreamClient = mediaId?.let(songUrlCache::clientName)
        // An error means playback is not healthy: any pending 30s re-arm countdown dies here
        // and is restarted by the next STATE_READY if a retry recovers playback.
        cancelHealthyPlaybackReset()
        Timber
            .tag(TAG)
            .w(error, "Player error occurred for $mediaId: errorCode=${error.errorCode}, message=${error.message}")
        reportException(error)

        if (mediaId != null && hasExceededRetryLimit(mediaId)) {
            Timber.tag(TAG).w("Song $mediaId has exceeded retry limit, skipping")
            markSongAsFailed(mediaId)
            handleFinalFailure()
            return
        }

        if (mediaId != null) {
            performAggressiveCacheClear(mediaId)
        }

        when {
            isAudioRendererError(error) -> {
                Timber.tag(TAG).d("AudioTrack error detected (${error.errorCode}), performing safe recovery")
                handleAudioRendererError(mediaId)
                return
            }

            isRangeNotSatisfiableError(error) -> {
                Timber.tag(TAG).d("Range Not Satisfiable (416) detected, performing strict recovery")
                handleRangeNotSatisfiableError(mediaId)
                return
            }

            isPageReloadError(error) -> {
                Timber.tag(TAG).d("Page reload error detected, performing strict recovery")
                handlePageReloadError(mediaId)
                return
            }

            isExpiredUrlError(error) -> {
                Timber.tag(TAG).d("Expired URL (403/410) detected, refreshing stream URL")
                handleExpiredUrlError(mediaId, failedStreamClient)
                return
            }

            isFileNotFoundError(error) -> {
                Timber.tag(TAG).d("Cache file missing (ENOENT) detected, refreshing stream")
                handleFileNotFoundError(mediaId)
                return
            }

            isDecodingError(error) -> {
                Timber.tag(TAG).d("Decoding error detected (${error.errorCode}), dropping bad entries and streaming fresh")
                handleDecodingError(mediaId, failedStreamClient)
                return
            }

            isRemotePlaybackError(error) -> {
                Timber.tag(TAG).d("Remote playback error detected (${error.errorCode}), refreshing stream URL")
                handleExpiredUrlError(mediaId, failedStreamClient)
                return
            }

            !isNetworkConnected.value -> {
                Timber.tag(TAG).d("No internet connection, waiting for connection")
                waitOnNetworkError()
                return
            }

            isNetworkRelatedError(error) -> {
                Timber.tag(TAG).d("Network-related error detected while connected, attempting recovery")
                handleGenericIOError(mediaId)
                return
            }
        }

        // For IO_BAD_HTTP_STATUS, try recovery first
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
            Timber.tag(TAG).d("IO error detected (${error.errorCode}), attempting recovery")
            handleGenericIOError(mediaId)
            return
        }

        if (dataStore.get(AutoSkipNextOnErrorKey, false) && !isInListenTogetherRoom()) {
            Timber.tag(TAG).d("Auto-skipping to next track due to unrecoverable error")
            skipOnError()
        } else {
            Timber.tag(TAG).d("Stopping playback due to unrecoverable error")
            stopOnError()
        }
    }

    /**
     * Performs aggressive cache clearing for a media item.
     * Clears both player cache and download cache, plus URL cache.
     */
    private fun performAggressiveCacheClear(mediaId: String) {
        Timber.tag(TAG).d("Performing aggressive cache clear for $mediaId")

        songUrlCache.invalidate(mediaId)

        try {
            playerCache.removeResource(mediaId)
            Timber.tag(TAG).d("Cleared player cache for $mediaId")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to clear player cache for $mediaId")
        }

        try {
            YTPlayerUtils.forceRefreshForVideo(mediaId)
            Timber.tag(TAG).d("Cleared decryption caches for $mediaId")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to clear decryption caches for $mediaId")
        }
    }

    /**
     * Drops a proven-bad download entry: the bytes are removed from the download cache and the
     * downloaded flag is cleared (so the UI stays honest and the song can be downloaded again),
     * letting the resolver stream it instead. Only for errors that prove the local bytes are
     * bad (decoding / file-not-found) — never for transient network errors.
     */
    private fun dropDownloadCacheEntry(mediaId: String) {
        try {
            downloadCache.removeResource(mediaId)
            Timber.tag(TAG).d("Cleared download cache for $mediaId")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to clear download cache for $mediaId")
        }
        scope.launch(Dispatchers.IO) {
            runCatching { database.updateDownloadedInfo(mediaId, false, null) }
                .onFailure { Timber.tag(TAG).e(it, "Failed to clear downloaded flag for $mediaId") }
        }
    }

    /**
     * Checks if a song has exceeded the retry limit.
     */
    private fun hasExceededRetryLimit(mediaId: String): Boolean {
        val currentRetries = currentMediaIdRetryCount[mediaId] ?: 0
        return currentRetries >= MAX_RETRY_PER_SONG
    }

    /**
     * Increments the retry count for a song.
     */
    private fun incrementRetryCount(mediaId: String) {
        val currentRetries = currentMediaIdRetryCount[mediaId] ?: 0
        currentMediaIdRetryCount[mediaId] = currentRetries + 1
        Timber.tag(TAG).d("Retry count for $mediaId: ${currentRetries + 1}/$MAX_RETRY_PER_SONG")
    }

    /**
     * Resets the retry count for a song (called on successful playback).
     */
    private fun resetRetryCount(mediaId: String) {
        currentMediaIdRetryCount.remove(mediaId)
        recentlyFailedSongs.remove(mediaId)
    }

    /**
     * Marks a song as failed to prevent further retry attempts.
     */
    private fun markSongAsFailed(mediaId: String) {
        recentlyFailedSongs.add(mediaId)
        currentMediaIdRetryCount.remove(mediaId)

        failedSongsClearJob?.cancel()
        failedSongsClearJob =
            scope.launch {
                delay(5 * 60 * 1000L) // 5 minutes
                recentlyFailedSongs.clear()
                Timber.tag(TAG).d("Cleared recently failed songs list")
            }
    }

    /**
     * Handles AudioTrack errors (write failed, init failed) with safe recovery.
     * These errors indicate the audio renderer is corrupted and needs careful reset.
     */
    private fun handleAudioRendererError(mediaId: String?) {
        if (mediaId == null) {
            handleFinalFailure()
            return
        }

        incrementRetryCount(mediaId)

        retryJob?.cancel()
        retryJob =
            scope.launch {
                try {
                    player.pause()
                    Timber.tag(TAG).d("Paused playback due to AudioTrack error")

                    // Wait longer for audio renderer to settle before retry
                    // This prevents the renderer from continuing to fail in a loop
                    delay(RETRY_DELAY_MS * 3) // 3 seconds instead of 1 second

                    if (!playerInitialized.value) {
                        Timber.tag(TAG).w("Player no longer initialized, aborting AudioTrack recovery")
                        return@launch
                    }

                    val currentIndex = player.currentMediaItemIndex
                    if (currentIndex != C.INDEX_UNSET) {
                        // Seek to current position to force a clean audio renderer reinit
                        val currentPosition = player.currentPosition
                        player.seekTo(currentIndex, currentPosition)
                        player.prepare()

                        Timber.tag(TAG).d("Retrying playback for $mediaId after AudioTrack error")

                        if (wasPlayingBeforeAudioFocusLoss) {
                            delay(500) // Brief delay to allow renderer to be ready
                            if (hasAudioFocus && playerInitialized.value) {
                                if (castConnectionHandler?.isCasting?.value != true) {
                                    player.play()
                                }
                            }
                        }
                    } else {
                        Timber.tag(TAG).w("Invalid media item index during AudioTrack recovery")
                        handleFinalFailure()
                    }
                } catch (e: Exception) {
                    Timber.tag(TAG).e(e, "Error during AudioTrack error recovery")
                    handleFinalFailure()
                }
            }
    }

    /**
     * Handles Range Not Satisfiable (416) errors with strict recovery.
     * This error occurs when cached data doesn't match the actual stream size.
     */
    private fun handleRangeNotSatisfiableError(mediaId: String?) {
        if (mediaId == null) {
            handleFinalFailure()
            return
        }

        incrementRetryCount(mediaId)

        retryJob?.cancel()
        retryJob =
            scope.launch {
                performAggressiveCacheClear(mediaId)

                delay(RETRY_DELAY_MS)

                // Force re-prepare from position 0 to avoid range issues
                val currentIndex = player.currentMediaItemIndex
                player.seekTo(currentIndex, 0)
                player.prepare()

                Timber.tag(TAG).d("Retrying playback for $mediaId after 416 error (from position 0)")
            }
    }

    /**
     * Handles "page needs to be reloaded" errors with strict recovery.
     * This requires clearing decryption caches and getting fresh stream URLs.
     */
    private fun handlePageReloadError(mediaId: String?) {
        if (mediaId == null) {
            handleFinalFailure()
            return
        }

        incrementRetryCount(mediaId)

        retryJob?.cancel()
        retryJob =
            scope.launch {
                Timber.tag(TAG).d("Handling page reload error for $mediaId")

                performAggressiveCacheClear(mediaId)

                // Additional delay for page reload errors as they may be rate-limited
                delay(RETRY_DELAY_MS * 2)

                val currentPosition = player.currentPosition
                val currentIndex = player.currentMediaItemIndex
                player.seekTo(currentIndex, currentPosition)
                player.prepare()

                Timber.tag(TAG).d("Retrying playback for $mediaId after page reload error")
            }
    }

    /**
     * Handles expired URL (403/410) errors by clearing caches and retrying.
     */
    private fun handleExpiredUrlError(
        mediaId: String?,
        failedStreamClient: String?,
    ) {
        if (mediaId == null) {
            handleFinalFailure()
            return
        }

        refreshStreamAndRetry(
            mediaId = mediaId,
            failedStreamClient = failedStreamClient,
            refreshCipherConfig = true,
            retryReason = "expired URL error",
        )
    }

    private fun refreshStreamAndRetry(
        mediaId: String,
        failedStreamClient: String?,
        refreshCipherConfig: Boolean,
        retryReason: String,
    ) {
        if (hasExceededRetryLimit(mediaId)) {
            Timber.tag(TAG).w("Song $mediaId reached the retry limit during $retryReason")
            markSongAsFailed(mediaId)
            handleFinalFailure()
            return
        }

        incrementRetryCount(mediaId)

        songUrlCache.invalidate(mediaId)
        if (!failedStreamClient.isNullOrBlank()) {
            YTPlayerUtils.markClientFailed(mediaId, failedStreamClient)
        }
        // From the 2nd retry on, resolve tokenless and exclude the client that just failed:
        // if token-bearing streams keep being rejected, a tokenless resolve is the next lever.
        val attempt = currentMediaIdRetryCount[mediaId] ?: 0
        val armTokenless = attempt >= 2
        Timber.tag(TAG).d("Cleared cached URL for $mediaId after $retryReason (client=$failedStreamClient, attempt=$attempt)")

        try {
            YTPlayerUtils.forceRefreshForVideo(mediaId)
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to clear decryption caches")
        }

        if (refreshCipherConfig) {
            // A rejection can mean the cipher produced a wrong-but-non-throwing signature. If a
            // rate-limited refresh corrects the table, allow WEB_REMIX again on the next resolution.
            scope.launch {
                if (CipherDeobfuscator.onStreamRejected()) {
                    Timber.tag(TAG).d("Player config changed after stream rejection â€” restoring excluded clients")
                    YTPlayerUtils.clearClientFailures()
                }
            }
        }

        val retryPosition = player.currentPosition
        val retryIndex = player.currentMediaItemIndex
        val retryPlayWhenReady = player.playWhenReady
        retryJob?.cancel()
        retryJob =
            scope.launch {
                delay(RETRY_DELAY_MS)

                if (player.currentMediaItem?.mediaId != mediaId ||
                    player.currentMediaItemIndex != retryIndex ||
                    player.currentPosition != retryPosition ||
                    player.playWhenReady != retryPlayWhenReady
                ) {
                    Timber.tag(TAG).d("Skipping stale retry for $mediaId after $retryReason")
                    return@launch
                }

                retryJob = null
                streamRetryTokenless = armTokenless
                streamRetryExcludeClient = if (armTokenless) failedStreamClient else null
                player.seekTo(retryIndex, retryPosition)
                player.prepare()

                Timber.tag(TAG).d("Retrying playback for $mediaId after $retryReason")
            }
    }

    /**
     * Handles decoder/parser errors: the local bytes don't decode. Drops the download-cache
     * entry too (the resolver checks downloads first, so a corrupt downloaded file would just
     * be re-served), excludes the failed client, and re-prepares at the same position so the
     * song streams fresh instead of being skipped.
     */
    private fun handleDecodingError(
        mediaId: String?,
        failedStreamClient: String?,
    ) {
        if (mediaId == null) {
            handleFinalFailure()
            return
        }

        incrementRetryCount(mediaId)
        if (!failedStreamClient.isNullOrBlank()) {
            YTPlayerUtils.markClientFailed(mediaId, failedStreamClient)
        }
        dropDownloadCacheEntry(mediaId)

        val retryPosition = player.currentPosition
        val retryIndex = player.currentMediaItemIndex
        val retryPlayWhenReady = player.playWhenReady
        retryJob?.cancel()
        retryJob =
            scope.launch {
                performAggressiveCacheClear(mediaId)
                delay(RETRY_DELAY_MS)

                if (player.currentMediaItem?.mediaId != mediaId ||
                    player.currentMediaItemIndex != retryIndex ||
                    player.currentPosition != retryPosition ||
                    player.playWhenReady != retryPlayWhenReady
                ) {
                    Timber.tag(TAG).d("Skipping stale decoding retry for $mediaId")
                    return@launch
                }

                retryJob = null
                player.seekTo(retryIndex, retryPosition)
                player.prepare()

                Timber.tag(TAG).d("Retrying playback for $mediaId after decoding error")
            }
    }

    /**
     * Handles IO_FILE_NOT_FOUND (ENOENT) by purging any cached state for the
     * media item and forcing the resolver to fetch a fresh stream URL.
     *
     * The aggressive cache clear at the top of [onPlayerError] already drops
     * the player cache entry and the cached stream URL, so re-preparing the
     * player here causes the resolver to take the "fetch fresh stream" path
     * instead of attempting another cache read for a file that no longer
     * exists on disk.
     */
    private fun handleFileNotFoundError(mediaId: String?) {
        if (mediaId == null) {
            handleFinalFailure()
            return
        }

        incrementRetryCount(mediaId)
        // The backing file is gone: if the download cache holds the (missing) entry, drop it
        // too so the resolver streams instead of re-serving a phantom downloaded file.
        dropDownloadCacheEntry(mediaId)

        retryJob?.cancel()
        retryJob =
            scope.launch {
                val currentPosition = player.currentPosition
                val currentIndex = player.currentMediaItemIndex
                if (currentIndex == C.INDEX_UNSET) {
                    Timber.tag(TAG).w("Invalid media item index during file-not-found recovery")
                    handleFinalFailure()
                    return@launch
                }
                player.seekTo(currentIndex, currentPosition)
                player.prepare()

                Timber.tag(TAG).d("Retrying playback for $mediaId after IO_FILE_NOT_FOUND")
            }
    }

    /**
     * Handles generic IO errors with recovery attempt.
     */
    private fun handleGenericIOError(mediaId: String?) {
        if (mediaId == null) {
            handleFinalFailure()
            return
        }

        incrementRetryCount(mediaId)

        retryJob?.cancel()
        retryJob =
            scope.launch {
                performAggressiveCacheClear(mediaId)
                delay(RETRY_DELAY_MS)

                val currentPosition = player.currentPosition
                val currentIndex = player.currentMediaItemIndex
                if (currentIndex != C.INDEX_UNSET) {
                    player.seekTo(currentIndex, currentPosition)
                }
                player.prepare()

                Timber.tag(TAG).d("Retrying playback for $mediaId after generic IO error")
            }
    }

    /**
     * Handles final failure when all recovery attempts have been exhausted.
     */
    private fun handleFinalFailure() {
        val autoSkipOnError = dataStore.get(AutoSkipNextOnErrorKey, false)
        val autoplay = dataStore.get(AutoplayKey, true)
        val canAdvance = player.hasNextMediaItem()
        // In a Listen Together room one member skipping locally desyncs the room: pause instead.
        val inRoom = isInListenTogetherRoom()

        if (!inRoom && (autoSkipOnError || (autoplay && canAdvance))) {
            Timber.tag(TAG).d("All recovery attempts exhausted, auto-skipping to next track")
            skipOnError()
        } else {
            Timber.tag(TAG).d("All recovery attempts exhausted, stopping playback")
            stopOnError()
        }
    }

    override fun onDeviceVolumeChanged(
        volume: Int,
        muted: Boolean,
    ) {
        super.onDeviceVolumeChanged(volume, muted)
        val pauseOnMute = dataStore.get(PauseOnMute, false)

        if ((volume == 0 || muted) && pauseOnMute) {
            if (player.isPlaying) {
                wasPlayingBeforeVolumeMute = true
                isPausedByVolumeMute = true
                player.pause()
            }
        } else if (volume > 0 && !muted && pauseOnMute) {
            if (wasPlayingBeforeVolumeMute && !player.isPlaying && castConnectionHandler?.isCasting?.value != true) {
                wasPlayingBeforeVolumeMute = false
                isPausedByVolumeMute = false
                player.play()
            }
        }
    }

    /** Network data source (proxy-aware), shared by playback and the whole-song cache fetches. */
    private fun cacheUpstreamDataSourceFactory(): DataSource.Factory =
        DefaultDataSource.Factory(
            this,
            OkHttpDataSource.Factory(
                OkHttpClient
                    .Builder()
                    .proxy(YouTube.proxy)
                    .proxyAuthenticator { _, response ->
                        YouTube.proxyAuth?.let { auth ->
                            response.request
                                .newBuilder()
                                .header("Proxy-Authorization", auth)
                                .build()
                        } ?: response.request
                    }.build(),
            ),
        )

    private fun createCacheDataSource(): CacheDataSource.Factory =
        CacheDataSource
            .Factory()
            .setCache(downloadCache)
            .setUpstreamDataSourceFactory(
                CacheDataSource
                    .Factory()
                    .setCache(playerCache)
                    .setUpstreamDataSourceFactory(cacheUpstreamDataSourceFactory()),
            ).setCacheWriteDataSinkFactory(null)
            .setFlags(FLAG_IGNORE_CACHE_ON_ERROR)

    private var isSilenceSkipping = false

    private fun handleLongSilenceDetected() {
        if (!instantSilenceSkipEnabled.value) return
        // Never mid-blend: the outgoing track's trailing silence would trigger
        // seek jumps on the main player while the tail is syncing to it.
        if (mixEngine?.blending == true) return
        if (silenceSkipJob?.isActive == true) return

        silenceSkipJob =
            scope.launch {
                // Debounce so short fades or transitions do not trigger a jump.
                delay(200)
                performInstantSilenceSkip()
            }
    }

    private suspend fun performInstantSilenceSkip() {
        // A skip job launched just before a blend started lands here mid-blend —
        // same reason as the handleLongSilenceDetected() guard. Detectors keep
        // running, so a genuinely silent track still skips after the blend.
        if (mixEngine?.blending == true) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        if (duration <= INSTANT_SILENCE_SKIP_STEP_MS) return

        isSilenceSkipping = true
        try {
            var hops = 0
            val silenceProcessor = playerSilenceProcessors[player] ?: return
            while (coroutineContext.isActive && instantSilenceSkipEnabled.value && silenceProcessor.isCurrentlySilent()) {
                val current = player.currentPosition
                val target = (current + INSTANT_SILENCE_SKIP_STEP_MS).coerceAtMost(duration - 500)

                if (target <= current) break

                // Reset silence tracking before seeking to prevent immediate re-trigger
                silenceProcessor.resetTracking()
                player.seekTo(target)
                hops++

                if (hops >= 80 || target >= duration - 500) break

                delay(INSTANT_SILENCE_SKIP_SETTLE_MS)
            }
            if (hops > 0) {
                Timber.tag(TAG).d("Silence skip: jumped $hops times")
            }
        } finally {
            isSilenceSkipping = false
        }
    }

    private fun syncDiscordState() {
        if (!discordRpcEnabled) return

        val songId = player.currentMetadata?.id
        if (songId == null) {
            Timber.tag("DiscordSvc").d("syncDiscordState: no song, clearing presence")
            DiscordRpcManager.clear()
            return
        }

            if (!DiscordRpcManager.isReady()) {
            if (discordIntentionalDisconnect) {
                Timber.tag("DiscordSvc").d("syncDiscordState: not ready, skipping (intentional disconnect)")
                return
            }
            val token = DiscordRpcManager.getAccessToken()
            val now = System.currentTimeMillis()
            if (token != null && (now - lastDiscordReconnectAttemptAtMs) > 30_000L) {
                lastDiscordReconnectAttemptAtMs = now
                Timber.tag("DiscordSvc").i("syncDiscordState: not ready, attempting reconnect")
                scope.launch(Dispatchers.IO) {
                    if (!DiscordRpcManager.isInitialized()) {
                        DiscordRpcManager.init(this@MusicService)
                    }
                    DiscordRpcManager.reconnectWithToken(token)
                }
            }
            return
        }

        val isPlaying = player.isPlaying
        if (DiscordRpcManager.isShowingSong(songId, isPlaying)) {
            Timber.tag("DiscordSvc").d("syncDiscordState: dedup, already showing songId=%s isPlaying=%s", songId, isPlaying)
            return
        }

        scope.launch(Dispatchers.IO) {
            val (freshSongId, freshIsPlaying) = withContext(Dispatchers.Main.immediate) {
                player.currentMetadata?.id to player.isPlaying
            }
            if (freshSongId == null) return@launch
            val song = database.song(freshSongId).first() ?: return@launch
            updateDiscordRPC(song, freshIsPlaying)
        }
    }

    private suspend fun updateDiscordRPC(song: Song, isPlaying: Boolean) {
        if (!DiscordRpcManager.isReady()) {
            Timber.tag("DiscordSvc").w("updateDiscordRPC: skipping â€” not ready")
            return
        }
        if (!discordRpcEnabled) {
            Timber.tag("DiscordSvc").w("updateDiscordRPC: skipping â€” RPC disabled")
            return
        }

        Timber.tag("DiscordSvc").i("updateDiscordRPC: song=%s, isPlaying=%s", song.song.title, isPlaying)

        // ExoPlayer must be accessed on the main thread
        val (currentPosition, speed) = withContext(Dispatchers.Main.immediate) {
            player.currentPosition to player.playbackParameters.speed
        }
        val adjustedTime = (currentPosition / speed).toLong()
        val now = System.currentTimeMillis()
        val startTime = if (isPlaying) now - adjustedTime else 0L
        val durationMs = song.song.duration.takeIf { it > 0 }?.times(1000L)
        val remainingMs = durationMs?.minus(currentPosition)?.coerceAtLeast(0L)
        val adjustedRemainingMs = remainingMs?.let { (it / speed).toLong() }
        val endTime = if (isPlaying && adjustedRemainingMs != null) now + adjustedRemainingMs else null

        val artistName = song.artists.joinToString { it.name }.ifEmpty { DiscordDefaults.UNKNOWN_ARTIST }
        val albumName = song.album?.title
        val songTitle = if (speed != 1.0f) {
            "${song.song.title} [${String.format("%.2fx", speed)}]"
        } else {
            song.song.title
        }
        val artistThumbnail = song.artists.firstOrNull()?.thumbnailUrl

        val advancedMode = dataStore.get(DiscordAdvancedModeKey, false)
        val activityType = dataStore.get(DiscordActivityTypeKey, DiscordDefaults.ACTIVITY_TYPE).toIntOrNull() ?: DiscordActivity.TYPE_LISTENING
        val activityName = dataStore.get(DiscordActivityNameKey, DiscordDefaults.ACTIVITY_NAME)
        val stateTemplate = dataStore.get(DiscordStateTemplateKey, DiscordDefaults.STATE_TEMPLATE)
        val detailsTemplate = dataStore.get(DiscordDetailsTemplateKey, DiscordDefaults.DETAILS_TEMPLATE)
        val btn1Enabled = dataStore.get(DiscordButton1EnabledKey, true)
        val btn1Label = dataStore.get(DiscordButton1LabelKey, DiscordDefaults.BUTTON1_LABEL)
        val btn1Url = dataStore.get(DiscordButton1UrlKey, DiscordDefaults.BUTTON1_URL_TEMPLATE)
        val btn2Enabled = dataStore.get(DiscordButton2EnabledKey, true)
        val btn2Label = dataStore.get(DiscordButton2LabelKey, DiscordDefaults.BUTTON2_LABEL)
        val btn2Url = dataStore.get(DiscordButton2UrlKey, DiscordDefaults.BUTTON2_URL)

        Timber.tag("DiscordSvc").d(
            "updateDiscordRPC: prefs â€” advancedMode=%s, activityType=%d, activityName=%s, stateTemplate=%s, detailsTemplate=%s",
            advancedMode, activityType, activityName, stateTemplate, detailsTemplate,
        )

        val activity = DiscordActivityBuilder.build(
            song = song,
            artistName = artistName,
            albumName = albumName,
            artistThumbnail = artistThumbnail,
            songTitle = songTitle,
            startTimestamp = startTime,
            endTimestamp = endTime,
            advancedMode = advancedMode,
            activityType = activityType,
            activityName = activityName,
            stateTemplate = stateTemplate,
            detailsTemplate = detailsTemplate,
            btn1Enabled = btn1Enabled,
            btn1Label = btn1Label,
            btn1Url = btn1Url,
            btn2Enabled = btn2Enabled,
            btn2Label = btn2Label,
            btn2Url = btn2Url,
        )

        Timber.tag("DiscordSvc").i("updateDiscordRPC: type=%d name=%s state=%s details=%s start=%d end=%d isPlaying=%s",
            activity.activityType, activity.name, activity.state, activity.details, startTime, endTime ?: 0L, isPlaying)

        val statusStr = dataStore.get(DiscordUserStatusKey, DiscordDefaults.USER_STATUS)
        val presenceStatus = when (statusStr) {
            DiscordDefaults.STATUS_IDLE -> if (advancedMode) PresenceStatus.Idle else PresenceStatus.Online
            DiscordDefaults.STATUS_DND -> if (advancedMode) PresenceStatus.Dnd else PresenceStatus.Online
            else -> PresenceStatus.Online
        }

        DiscordRpcManager.setActivity(
            activity,
            songId = song.song.id,
            isPlaying = isPlaying,
            status = presenceStatus,
        )

        val fetched = fetchArtistThumbnail(song)
        if (fetched != null && DiscordRpcManager.isReady() && discordRpcEnabled) {
            Timber.tag("DiscordSvc").i("updateDiscordRPC: updating with fetched thumbnail")
            val fetchedArtistName = fetched.artists.joinToString { it.name }.ifEmpty { DiscordDefaults.UNKNOWN_ARTIST }
            val fetchedAlbumName = fetched.album?.title
            val fetchedArtistThumbnail = fetched.artists.firstOrNull()?.thumbnailUrl

            val (freshPosition, freshSpeed, freshIsPlaying) = withContext(Dispatchers.Main.immediate) {
                Triple(player.currentPosition, player.playbackParameters.speed, player.isPlaying)
            }
            val freshAdjustedTime = (freshPosition / freshSpeed).toLong()
            val freshNow = System.currentTimeMillis()
            val freshStartTime = if (freshIsPlaying) freshNow - freshAdjustedTime else 0L
            val freshDurationMs = fetched.song.duration.takeIf { it > 0 }?.times(1000L)
            val freshRemainingMs = freshDurationMs?.minus(freshPosition)?.coerceAtLeast(0L)
            val freshAdjustedRemainingMs = freshRemainingMs?.let { (it / freshSpeed).toLong() }
            val freshEndTime = if (freshIsPlaying && freshAdjustedRemainingMs != null) freshNow + freshAdjustedRemainingMs else null

            val fetchedActivity = DiscordActivityBuilder.build(
                song = fetched,
                artistName = fetchedArtistName,
                albumName = fetchedAlbumName,
                artistThumbnail = fetchedArtistThumbnail,
                songTitle = songTitle,
                startTimestamp = freshStartTime,
                endTimestamp = freshEndTime,
                advancedMode = advancedMode,
                activityType = activityType,
                activityName = activityName,
                stateTemplate = stateTemplate,
                detailsTemplate = detailsTemplate,
                btn1Enabled = btn1Enabled,
                btn1Label = btn1Label,
                btn1Url = btn1Url,
                btn2Enabled = btn2Enabled,
                btn2Label = btn2Label,
                btn2Url = btn2Url,
            )

            DiscordRpcManager.setActivity(
                fetchedActivity,
                songId = song.song.id,
                isPlaying = freshIsPlaying,
                status = presenceStatus,
            )
        } else {
            Timber.tag("DiscordSvc").i("updateDiscordRPC: fetched=%s (no thumbnail update)", fetched != null)
        }
    }

    private suspend fun fetchArtistThumbnail(song: Song): Song? {
        val artist = song.artists.firstOrNull()
        if (artist == null) {
            Timber.tag("DiscordSvc").d("fetchArtistThumbnail: no artist, skipping")
            return null
        }
        if (artist.thumbnailUrl != null) {
            Timber.tag("DiscordSvc").d("fetchArtistThumbnail: artist already has thumbnail, skipping")
            return null
        }

        val browseId = when {
            artist.channelId != null && !artist.channelId.startsWith("LA")
                && !artist.channelId.startsWith("FEmusic_library_privately_owned") -> {
                artist.channelId
            }
            !artist.id.startsWith("LA")
                && !artist.id.startsWith("FEmusic_library_privately_owned") -> {
                artist.id
            }
            else -> {
                Timber.tag("DiscordSvc").d("fetchArtistThumbnail: no valid browseId for artist %s", artist.name)
                return null
            }
        }

        Timber.tag("DiscordSvc").d("fetchArtistThumbnail: fetching for artist=%s, browseId=%s", artist.name, browseId)

        return try {
            val artistPage = withContext(Dispatchers.IO) {
                YouTube.artist(browseId).getOrNull()
            }
            val thumbnail = artistPage?.artist?.thumbnail?.resize(1080, 1080)
            if (thumbnail != null) {
                Timber.tag("DiscordSvc").d("fetchArtistThumbnail: got thumbnail for %s", artist.name)
                withContext(Dispatchers.IO) {
                    database.update(artist.copy(thumbnailUrl = thumbnail))
                }
                database.getSongById(song.song.id)
            } else {
                Timber.tag("DiscordSvc").d("fetchArtistThumbnail: no thumbnail found for %s", artist.name)
                null
            }
        } catch (e: Exception) {
            Timber.tag("DiscordSvc").w(e, "fetchArtistThumbnail: failed for artist=%s", artist.name)
            null
        }
    }

    private fun createDataSourceFactory(): DataSource.Factory {
        val delegate =
            ResolvingDataSource.Factory(createCacheDataSource()) { dataSpec ->
            val mediaId = dataSpec.key ?: error("No media id")

            val shouldBypassCache = bypassCacheForQualityChange.contains(mediaId)

            if (!shouldBypassCache) {
                val usePlayerCache = cachedSongCacheEnabled

                val contentLength =
                    contentLengthMemoized(mediaId) ?: runBlocking(Dispatchers.IO) {
                        database.song(mediaId).first()?.format?.contentLength
                    }
                val requiredLength =
                    when {
                        dataSpec.length >= 0 -> dataSpec.length
                        contentLength != null -> (contentLength - dataSpec.position).coerceAtLeast(1)
                        else -> CHUNK_LENGTH // contentLength unknown yet â€” fall back to old probe size
                    }

                if (downloadCache.isCached(mediaId, dataSpec.position, requiredLength)) {
                    recoverSongDeduped(mediaId)
                    return@Factory dataSpec
                }

                if (usePlayerCache && playerCache.isCached(mediaId, dataSpec.position, requiredLength)) {
                    recoverSongDeduped(mediaId)
                    return@Factory dataSpec
                }

                songUrlCache[mediaId]?.let { cachedStream ->
                    recoverSongDeduped(mediaId)
                    currentStreamClient.value = cachedStream.clientName
                    return@Factory dataSpec
                        .withUri(cachedStream.url.toUri())
                        .withRequestHeaders(dataSpec.httpRequestHeaders + cachedStream.requestHeaders)
                }
            } else {
                Timber.tag(TAG).i("BYPASSING CACHE for $mediaId due to quality change")
            }

            val cacheGeneration = songUrlCache.generation(mediaId)
            Timber.tag(TAG).i("FETCHING STREAM: $mediaId | quality=$audioQuality")
            // Consume any recovery arming for this resolve (tokenless / excluded client from
            // the error cascade or the manual retry button); normal resolution sees defaults.
            val resolveTokenless = streamRetryTokenless
            val resolveExcludeClient = streamRetryExcludeClient
            streamRetryTokenless = false
            streamRetryExcludeClient = null
            val playbackData =
                runBlocking(Dispatchers.IO) {
                    val song = database.songEntity(mediaId)
                    YTPlayerUtils.playerResponseForPlayback(
                        mediaId,
                        audioQuality = audioQuality,
                        connectivityManager = connectivityManager,
                        contentHints = ContentHints(
                            isExplicit = song?.explicit,
                            isUploaded = song?.isUploaded,
                        ),
                        skipPoToken = resolveTokenless,
                        excludeClient = resolveExcludeClient,
                    )
                }.getOrElse { throwable ->
                    when (throwable) {
                        is PlaybackException -> {
                            throw throwable
                        }

                        is java.net.ConnectException, is java.net.UnknownHostException -> {
                            throw PlaybackException(
                                getString(R.string.error_no_internet),
                                throwable,
                                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                            )
                        }

                        is java.net.SocketTimeoutException -> {
                            throw PlaybackException(
                                getString(R.string.error_timeout),
                                throwable,
                                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                            )
                        }

                        else -> {
                            throw PlaybackException(
                                getString(R.string.error_unknown),
                                throwable,
                                PlaybackException.ERROR_CODE_REMOTE_ERROR,
                            )
                        }
                    }
                }

            val nonNullPlayback =
                requireNotNull(playbackData) {
                    getString(R.string.error_unknown)
                }
            run {
                val format = nonNullPlayback.format
                val loudnessDb = nonNullPlayback.audioConfig?.loudnessDb
                val perceptualLoudnessDb = nonNullPlayback.audioConfig?.perceptualLoudnessDb

                Timber
                    .tag(TAG)
                    .d("Storing format for $mediaId with loudnessDb: $loudnessDb, perceptualLoudnessDb: $perceptualLoudnessDb")
                if (loudnessDb == null && perceptualLoudnessDb == null) {
                    Timber.tag(TAG).w("No loudness data available from YouTube for video: $mediaId")
                }

                format.contentLength?.let { contentLength ->
                    database.query {
                        upsert(
                            FormatEntity(
                                id = mediaId,
                                itag = format.itag,
                                mimeType = format.mimeType.substringBefore(";"),
                                codecs =
                                    format.mimeType
                                        .substringAfter("codecs=", missingDelimiterValue = "")
                                        .substringBefore(";")
                                        .trim()
                                        .removeSurrounding("\""),
                                bitrate = format.bitrate,
                                sampleRate = format.audioSampleRate,
                                contentLength = contentLength,
                                loudnessDb = loudnessDb,
                                perceptualLoudnessDb = perceptualLoudnessDb,
                                playbackUrl = nonNullPlayback.playbackTracking?.videostatsPlaybackUrl?.baseUrl,
                            ),
                        )
                    }
                    memoizeContentLength(mediaId, cacheGeneration, contentLength)
                } ?: Timber.tag(TAG).w("Skipping format persistence without content length for $mediaId")
                recoverSongDeduped(mediaId, nonNullPlayback)

                if (bypassCacheForQualityChange.remove(mediaId)) {
                    Timber.tag(TAG).d("Cleared bypass cache flag for $mediaId after fresh fetch")
                }

                val streamUrl = nonNullPlayback.streamUrl
                currentStreamClient.value = nonNullPlayback.streamClient

                songUrlCache.put(
                    mediaId = mediaId,
                    url = streamUrl,
                    requestHeaders = nonNullPlayback.streamHeaders,
                    clientName = nonNullPlayback.streamClient,
                    expiresInSeconds = nonNullPlayback.streamExpiresInSeconds,
                    expectedGeneration = cacheGeneration,
                )

                nonNullPlayback.playbackTracking?.videostatsPlaybackUrl?.baseUrl?.let {
                    playbackUrlCache[cacheKey(mediaId)] = it
                }

                return@Factory dataSpec
                    .withUri(streamUrl.toUri())
                    .subrange(dataSpec.uriPositionOffset, CHUNK_LENGTH)
                    .withRequestHeaders(dataSpec.httpRequestHeaders + nonNullPlayback.streamHeaders)
            }
        }
        // WebM extractors read headers a byte at a time; group small reads through an 8 KiB
        // buffer so each field is not its own cache/file read (upstream 1ab2a90e8). Large reads
        // pass straight through, and each open discards unread bytes so seeks start at the
        // requested position.
        return DataSource.Factory { BufferedAudioDataSource(delegate.createDataSource()) }
    }

    private class BufferedAudioDataSource(
        private val upstream: DataSource,
    ) : DataSource by upstream {
        private val bytes = ByteArray(8 * 1024)
        private var position = 0
        private var limit = 0

        override fun open(dataSpec: DataSpec): Long {
            position = 0
            limit = 0
            return upstream.open(dataSpec)
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            if (position == limit) {
                if (length >= bytes.size) return upstream.read(buffer, offset, length)
                val count = upstream.read(bytes, 0, bytes.size)
                if (count == C.RESULT_END_OF_INPUT) return count
                position = 0
                limit = count
            }
            val count = minOf(length, limit - position)
            bytes.copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }
    }

    private fun createMediaSourceFactory() =
        DefaultMediaSourceFactory(
            createDataSourceFactory(),
            ExtractorsFactory {
                arrayOf(MatroskaExtractor(), FragmentedMp4Extractor(), Mp4Extractor())
            },
        )

    private fun createRenderersFactory(
        normalizationProcessor: VolumeNormalizationAudioProcessor,
        eqProcessor: CustomEqualizerAudioProcessor,
        silenceProcessor: SilenceDetectorAudioProcessor?,
        useAudioTrackPlaybackParams: Boolean,
        shiftProcessor: ShiftProcessor? = null,
        fxProcessor: TransitionFx? = null,
        soundProbe: SoundProbe? = null,
        edgeSilenceProcessor: EdgeSilenceProcessor? = null,
    ) = object : DefaultRenderersFactory(this) {
        override fun buildAudioRenderers(
            context: Context,
            extensionRendererMode: Int,
            mediaCodecSelector: MediaCodecSelector,
            enableDecoderFallback: Boolean,
            audioSink: AudioSink,
            eventHandler: Handler,
            eventListener: AudioRendererEventListener,
            out: ArrayList<Renderer>,
        ) {
            super.buildAudioRenderers(
                context,
                extensionRendererMode,
                mediaCodecSelector,
                enableDecoderFallback,
                audioSink,
                eventHandler,
                eventListener,
                out,
            )
            val coreRendererIndex = out.indexOfFirst { it is MediaCodecAudioRenderer }
            if (coreRendererIndex == -1) return
            out[coreRendererIndex] =
                object : MediaCodecAudioRenderer(
                    context,
                    mediaCodecSelector,
                    enableDecoderFallback,
                    eventHandler,
                    eventListener,
                    audioSink,
                ) {
                    override fun getCodecOperatingRateV23(
                        targetPlaybackSpeed: Float,
                        format: Format,
                        streamFormats: Array<Format>,
                    ): Float =
                        super.getCodecOperatingRateV23(
                            if (targetPlaybackSpeed in 0.95f..1.05f) 1f else targetPlaybackSpeed,
                            format,
                            streamFormats,
                        )
                }
        }

        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink {
            val stabilityProcessor = PlaybackStabilityAudioProcessor(
                bypassProcessing = DeviceGuard.isProtectedDevice(context),
            )
            val builder = DefaultAudioSink
                .Builder(this@MusicService)
                // Custom EQ and the silence detector only accept PCM16; keep the sink there.
                .setEnableFloatOutput(false)
                .setEnableAudioTrackPlaybackParams(useAudioTrackPlaybackParams)
            return if (shiftProcessor != null) {
                // Mix tail: shift first, then the same EQ/normalization as main. No silence
                // skipping or Sonic in the tail's chain (Prism's setAudioProcessors shape).
                builder
                    .setAudioProcessors(
                        listOfNotNull<AudioProcessor>(shiftProcessor, fxProcessor, eqProcessor, normalizationProcessor, stabilityProcessor)
                            .toTypedArray(),
                    )
                    .build()
            } else {
                // Edge silence sits after the probe and before the effects (Prism's chain): it counts what it leaves
                // out, and the chain adds that to Media3's own skipped count so the position stays right. Media3's
                // skipper itself only runs for podcast episodes now (applySkipSilence).
                // EQ before normalization so its limiter catches EQ boosts.
                val innerChain =
                    DefaultAudioSink.DefaultAudioProcessorChain(
                        listOfNotNull<AudioProcessor>(soundProbe, edgeSilenceProcessor, fxProcessor, eqProcessor, normalizationProcessor, silenceProcessor, stabilityProcessor)
                            .toTypedArray(),
                        SilenceSkippingAudioProcessor(2_000_000, 20_000, 256),
                        SonicAudioProcessor(),
                    )
                builder
                    .setAudioProcessorChain(
                        if (edgeSilenceProcessor != null) {
                            EdgeSilenceProcessor.Chain(edgeSilenceProcessor, innerChain)
                        } else {
                            innerChain
                        },
                    )
                    .build()
            }
        }
    }

    override fun onPlaybackStatsReady(
        eventTime: AnalyticsListener.EventTime,
        playbackStats: PlaybackStats,
    ) {
        val mediaItem = eventTime.timeline.getWindow(eventTime.windowIndex, Timeline.Window()).mediaItem
        val historyDurationMs = dataStore[HistoryDuration]?.times(1000f) ?: 30000f

        if (playbackStats.totalPlayTimeMs >= historyDurationMs &&
            !dataStore.get(PauseListenHistoryKey, false)
        ) {
            database.query {
                incrementTotalPlayTime(mediaItem.mediaId, playbackStats.totalPlayTimeMs)
                try {
                    insert(
                        Event(
                            songId = mediaItem.mediaId,
                            timestamp = LocalDateTime.now(),
                            playTime = playbackStats.totalPlayTimeMs,
                            playTimeKnown = true,
                            source = "LOCAL",
                            utcOffsetMinutes =
                                java.time.ZoneId.systemDefault().rules
                                    .getOffset(java.time.Instant.now()).totalSeconds / 60,
                        ),
                    )
                } catch (_: SQLException) {
                }
            }
        }

        if (playbackStats.totalPlayTimeMs >= historyDurationMs) {
            scope.launch(Dispatchers.IO) {
                val playbackUrl =
                    playbackUrlCache[cacheKey(mediaItem.mediaId)]
                        ?: YTPlayerUtils
                            .playerResponseForMetadata(mediaItem.mediaId, null)
                            .getOrNull()
                            ?.playbackTracking
                            ?.videostatsPlaybackUrl
                            ?.baseUrl
                if (playbackUrl == null) {
                    Timber.tag(TAG).w("No playback tracking URL available for $mediaItem.mediaId, skipping YouTube history registration")
                    return@launch
                }
                YouTube
                    .registerPlayback(null, playbackUrl)
                    .onFailure {
                        reportException(it)
                    }
            }
        }
    }

    // Debounced queue persistence: player callbacks and timer loops funnel here at a
    // high rate (every transition, every 10-15s while playing). Only the latest
    // snapshot is ever written; teardown uses immediate=true for today's exact
    // synchronous behavior.
    private var saveQueueJob: Job? = null

    private fun saveQueueToDisk(immediate: Boolean = false) {
        if (immediate) {
            saveQueueJob?.cancel()
            saveQueueJob = null
            captureQueueSnapshot()?.let(::writeQueueSnapshot)
            return
        }
        saveQueueJob?.cancel()
        saveQueueJob =
            scope.launch {
                delay(QUEUE_SAVE_DEBOUNCE_MS)
                // Still on Dispatchers.Main here: player getters must stay on the
                // application thread. Only the file writes drop to IO.
                // Never capture mid-blend: serializing a big queue on the main
                // looper delays the engine's volume messages (each player.volume
                // write is an async player message), making the ramp land late in
                // audible steps, and janks the whole UI. The next timer tick or
                // transition re-triggers if the cap below ever hits.
                var blendWaited = 0
                while (mixEngine?.blending == true && isActive && blendWaited < 20000) {
                    delay(500)
                    blendWaited += 500
                }
                val snapshot = captureQueueSnapshot() ?: return@launch
                withContext(Dispatchers.IO) {
                    writeQueueSnapshot(snapshot)
                }
            }
    }

    private data class QueueSnapshot(
        val queue: PersistQueue,
        val automix: PersistQueue,
        val playerState: PersistPlayerState,
    )

    private fun captureQueueSnapshot(): QueueSnapshot? {
        if (player.mediaItemCount == 0) {
            Timber.tag(TAG).d("Skipping queue save - no media items")
            return null
        }

        return try {
            QueueSnapshot(
                queue =
                    currentQueue.toPersistQueue(
                        title = queueTitle,
                        items = player.mediaItems.mapNotNull { it.metadata },
                        mediaItemIndex = player.currentMediaItemIndex,
                        position = player.currentPosition,
                    ),
                automix =
                    PersistQueue(
                        title = "automix",
                        items = automixItems.value.mapNotNull { it.metadata },
                        mediaItemIndex = 0,
                        position = 0,
                    ),
                playerState =
                    PersistPlayerState(
                        playWhenReady = player.playWhenReady,
                        repeatMode = player.repeatMode,
                        shuffleModeEnabled = player.shuffleModeEnabled,
                        volume = playerVolume.value,
                        currentPosition = player.currentPosition,
                        currentMediaItemIndex = player.currentMediaItemIndex,
                        playbackState = player.playbackState,
                    ),
            )
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Error capturing queue snapshot")
            reportException(e)
            null
        }
    }

    private fun writeQueueSnapshot(snapshot: QueueSnapshot) {
        try {
            runCatching {
                filesDir.resolve(PERSISTENT_QUEUE_FILE).outputStream().use { fos ->
                    ObjectOutputStream(fos).use { oos ->
                        oos.writeObject(snapshot.queue)
                    }
                }
                Timber.tag(TAG).d("Queue saved successfully")
            }.onFailure {
                Timber.tag(TAG).e(it, "Failed to save queue")
                reportException(it)
            }

            runCatching {
                filesDir.resolve(PERSISTENT_AUTOMIX_FILE).outputStream().use { fos ->
                    ObjectOutputStream(fos).use { oos ->
                        oos.writeObject(snapshot.automix)
                    }
                }
                Timber.tag(TAG).d("Automix saved successfully")
            }.onFailure {
                Timber.tag(TAG).e(it, "Failed to save automix")
                reportException(it)
            }

            runCatching {
                filesDir.resolve(PERSISTENT_PLAYER_STATE_FILE).outputStream().use { fos ->
                    ObjectOutputStream(fos).use { oos ->
                        oos.writeObject(snapshot.playerState)
                    }
                }
                Timber.tag(TAG).d("Player state saved successfully")
            }.onFailure {
                Timber.tag(TAG).e(it, "Failed to save player state")
                reportException(it)
            }
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Error during queue save operation")
            reportException(e)
        }
    }

    /**
     * [Context.startForegroundService] requires [startForeground] to succeed quickly. If we cannot
     * enter the foreground state, stop immediately so the system does not ANR the app process.
     */
    private fun ensureStartedAsForegroundOrStop(): Boolean =
        startForegroundSafely(
            notification = createFallbackForegroundNotification(),
            deniedMessage = "Foreground service start not allowed; stopping service to avoid ANR",
            failureMessage = "Failed to enter foreground; stopping service to avoid ANR",
        )

    private fun promotePlaybackServiceStart(notification: Notification?): Boolean =
        startForegroundSafely(
            notification = notification ?: createFallbackForegroundNotification(),
            deniedMessage = "Playback foreground promotion denied",
            failureMessage = "Playback foreground promotion failed",
            stopOnFailure = false,
        )

    private fun ensureForegroundChannelExists() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.music_player),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    private fun createFallbackForegroundNotification(): Notification {
        ensureForegroundChannelExists()
        val pending =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.music_player))
            .setContentText("")
            .setSmallIcon(R.drawable.small_icon)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    private fun MediaNotification.promoteIfPlaying(mediaSession: MediaSession): MediaNotification {
        if (!mediaSession.player.isPlaying) return this
        // Now-playing integrations such as Diffuse only track media notifications marked ongoing.
        notification.flags = notification.flags or Notification.FLAG_ONGOING_EVENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            notification.extras.putBoolean(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING, true)
        }
        return this
    }

    private fun startForegroundSafely(
        notification: Notification,
        deniedMessage: String,
        failureMessage: String,
        stopOnFailure: Boolean = true,
    ): Boolean =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: ForegroundServiceStartNotAllowedException) {
            Timber.tag(TAG).w(e, deniedMessage)
            if (stopOnFailure) {
                stopSelf()
            }
            false
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, failureMessage)
            reportException(e)
            if (stopOnFailure) {
                stopSelf()
            }
            false
        }

    override fun onDestroy() {
        isRunning = false
        releaseMixEngine()

        if (!::player.isInitialized) {
            try {
                scope.cancel()
            } catch (_: Exception) {
            }
            super.onDestroy()
            shutdownDeferred.complete(Unit)
            return
        }

        val currentMetadata = player.currentMediaItem?.metadata
        if (currentMetadata?.isEpisode == true && player.currentPosition > 0) {
            runBlocking(Dispatchers.IO) {
                database.updatePlaybackPosition(currentMetadata.id, player.currentPosition)
            }
        }

        playbackProgressTracker.cleanup()

        try {
            unregisterReceiver(screenStateReceiver)
        } catch (e: Exception) {
        }
        audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        castConnectionHandler?.release()
        runCatching { beatTransferManager.closePairingWindow() }
        beatTransferManager.host = null
        if (dataStore.get(PersistentQueueKey, true)) {
            // Synchronous flush: the debounced path would die with the scope below.
            saveQueueToDisk(immediate = true)
        }
        screenOffHandler.removeCallbacks(screenOffTimeout)
        screenOffHandler.removeCallbacks(pauseTimeout)
        if (DiscordRpcManager.isReady()) {
            Timber.tag("DiscordSvc").i("onDestroy: disconnecting Discord RPC")
            DiscordRpcManager.disconnect()
        }
        DiscordRpcManager.destroy()
        connectivityObserver.unregister()
        abandonAudioFocus()
        closeAudioEffectSession()
        mediaLibrarySessionCallback.release()
        mediaSession?.release()
        player.removeListener(this)
        sleepTimer?.let { player.removeListener(it) }
        initialBufferRecoveryJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        releaseExoPlayer(player)
        scope.cancel()
        super.onDestroy()
        shutdownDeferred.complete(Unit)
    }

    override fun onBind(intent: Intent?) = super.onBind(intent) ?: binder

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (dataStore.get(StopMusicOnTaskClearKey, false)) {
            if (!::player.isInitialized) {
                stopSelf()
                return
            }
            // Remote playback (Cast) is independent of the local ExoPlayer; ending the session
            // is required or audio keeps playing on the Cast device.
            runCatching {
                if (castConnectionHandler?.isCasting?.value == true) {
                    castConnectionHandler?.disconnect()
                }
                player.stop()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                controllerFuture?.let { MediaController.releaseFuture(it) }
                controllerFuture = null
                // Media3: coordinates notification/foreground teardown and stopSelf; required when
                // playback was ongoing (default super.onTaskRemoved keeps the service alive).
                pauseAllPlayersAndStopSelf()
            }.onFailure { e ->
                Timber.tag(TAG).e(e, "Failed to stop playback on task clear")
                controllerFuture?.let { MediaController.releaseFuture(it) }
                controllerFuture = null
                runCatching { pauseAllPlayersAndStopSelf() }.onFailure { stopSelf() }
            }
            return
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = mediaSession

    override fun onUpdateNotification(
        session: MediaSession,
        startInForegroundRequired: Boolean,
    ) {
        val required = startInForegroundRequired || isInListenTogetherRoom()
        var updated = false
        try {
            super.onUpdateNotification(session, required)
            updated = true
        } catch (e: ForegroundServiceStartNotAllowedException) {
            handleForegroundServiceStartNotAllowed(e)
        } catch (e: IllegalStateException) {
            if (isForegroundServiceStartNotAllowedException(e)) {
                handleForegroundServiceStartNotAllowed(e)
            } else {
                throw e
            }
        }
        // Media3 can remove or detach the notification while the player is idle. A
        // Listen Together room still needs an active foreground notification to keep keepalives alive.
        if (updated && required && ::player.isInitialized &&
            player.playbackState != Player.STATE_IDLE && !isPlaybackOngoing
        ) {
            latestMediaNotification?.let { promotePlaybackServiceStart(it) }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val foregroundStart = requiresPlaybackForegroundStart(intent)
        // Media3 promotes synchronously before Android delivers its actionless self-start.
        val alreadyPromoted =
            foregroundStart && intent?.action == null && ::player.isInitialized && isPlaybackOngoing
        if (foregroundStart && !alreadyPromoted) {
            ensureForegroundChannelExists()
            if (!promotePlaybackServiceStart(latestMediaNotification)) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        if (!::player.isInitialized) {
            if (foregroundStart) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (foregroundStart) {
            foregroundStartCleanupJob?.cancel()
            foregroundStartCleanupJob =
                scope.launch {
                    delay(10_000L)
                    // A late self-start must not restore a dismissed or empty notification.
                    if (shouldReconcilePlaybackServiceStart(intent, player)) {
                        triggerNotificationUpdate()
                    }
                }
        }

        when (intent?.action) {
            ACTION_ALARM_TRIGGER -> {
                handleAlarmTrigger(intent)
            }

            MusicWidgetReceiver.ACTION_PLAY_PAUSE -> {
                if (player.isPlaying) player.pause() else player.play()
                updateWidgetUI(player.isPlaying)
            }

            MusicWidgetReceiver.ACTION_LIKE -> {
                toggleLike()
            }

            MusicWidgetReceiver.ACTION_NEXT -> {
                player.seekToNext()
                updateWidgetUI(player.isPlaying)
            }

            MusicWidgetReceiver.ACTION_PREVIOUS -> {
                player.seekToPrevious()
                updateWidgetUI(player.isPlaying)
            }

            MusicWidgetReceiver.ACTION_UPDATE_WIDGET,
            PlaylistWidgetReceiver.ACTION_UPDATE_WIDGET -> {
                updateWidgetUI(player.isPlaying)
            }

            PlaylistWidgetReceiver.ACTION_PLAY_TARGET -> {
                handlePlaylistWidgetPlay(intent)
            }
        }

        return super.onStartCommand(intent, flags, startId)
    }


    private fun handlePlaylistWidgetPlay(intent: Intent) {
        scope.launch {
            try {
                val queue = withContext(Dispatchers.IO) {
                    buildPlaylistWidgetQueue(intent)
                }
                if (queue == null) {
                    openPlaylistWidgetTarget(intent)
                    return@launch
                }
                playQueue(queue, playWhenReady = true)
                updateWidgetUI(true)
            } catch (t: Throwable) {
                Timber.tag(TAG).e(t, "Failed to start playlist widget target")
                openPlaylistWidgetTarget(intent)
            }
        }
    }

    private fun openPlaylistWidgetTarget(source: Intent) {
        val activityIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_WIDGET_TARGET
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(
                MainActivity.EXTRA_WIDGET_TARGET_TYPE,
                source.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_TYPE),
            )
            putExtra(
                MainActivity.EXTRA_WIDGET_TARGET_ID,
                source.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_ID),
            )
        }
        try {
            startActivity(activityIntent)
        } catch (t: Throwable) {
            Timber.tag(TAG).e(t, "Failed to open playlist widget target")
        }
    }

    private suspend fun buildPlaylistWidgetQueue(intent: Intent): Queue? {
        val targetType = intent.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_TYPE) ?: return null
        val targetId = intent.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_ID).orEmpty()
        val targetTitle = intent.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_TITLE)

        return when (targetType) {
            PlaylistWidgetReceiver.TARGET_TYPE_LOCAL -> {
                if (targetId.isBlank()) return null
                val songs = database.playlistSongs(targetId).first()
                if (songs.isEmpty()) return null
                val playlistName = database.playlist(targetId).first()?.playlist?.name ?: targetTitle
                ListQueue(
                    title = playlistName,
                    items = songs.map { it.song.toMediaItem() },
                )
            }

            PlaylistWidgetReceiver.TARGET_TYPE_ONLINE -> {
                if (targetId.isBlank()) return null
                val cachedPlaylist = database.playlistByBrowseId(targetId).first()
                val cachedSongs = cachedPlaylist?.let { database.playlistSongs(it.playlist.id).first() }.orEmpty()
                if (cachedSongs.isNotEmpty()) {
                    ListQueue(
                        title = cachedPlaylist?.playlist?.name ?: targetTitle,
                        items = cachedSongs.map { it.song.toMediaItem() },
                    )
                } else {
                    YouTubePlaylistQueue(
                        playlistId = targetId,
                        playlistTitle = targetTitle,
                    )
                }
            }

            PlaylistWidgetReceiver.TARGET_TYPE_LIKED -> {
                val songs = database.likedSongsByCreateDateAsc().first()
                if (songs.isEmpty()) return null
                ListQueue(
                    title = getString(R.string.liked_songs),
                    items = songs.map { it.toMediaItem() },
                )
            }

            PlaylistWidgetReceiver.TARGET_TYPE_DOWNLOADED -> {
                val songs = database.downloadedSongsByCreateDateAsc().first()
                if (songs.isEmpty()) return null
                ListQueue(
                    title = getString(R.string.downloaded_songs),
                    items = songs.map { it.toMediaItem() },
                )
            }

            PlaylistWidgetReceiver.TARGET_TYPE_TOP -> {
                val limit = targetId.toIntOrNull() ?: 50
                val songs = database.mostPlayedSongs(LocalDateTime.of(1970, 1, 1, 0, 0), limit = limit).first()
                if (songs.isEmpty()) return null
                ListQueue(
                    title = getString(R.string.my_top),
                    items = songs.map { it.toMediaItem() },
                )
            }

            else -> null
        }
    }

    private fun handleAlarmTrigger(intent: Intent) {
        scope.launch(Dispatchers.IO) {
            try {
                MusicAlarmScheduler.scheduleFromPreferences(this@MusicService)
            } catch (t: Throwable) {
                Timber.tag(TAG).e(t, "Failed to reschedule alarms after trigger")
            }
        }
        val playlistId = intent.getStringExtra(EXTRA_ALARM_PLAYLIST_ID).orEmpty()
        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID).orEmpty()
        if (playlistId.isBlank()) {
            if (alarmId.isNotBlank()) {
                scope.launch(Dispatchers.IO) {
                    try {
                        val alarms = MusicAlarmStore.load(this@MusicService)
                        val updated =
                            alarms.map { alarm ->
                                if (alarm.id == alarmId) alarm.copy(enabled = false, nextTriggerAt = -1L) else alarm
                            }
                        MusicAlarmScheduler.scheduleAll(this@MusicService, updated)
                    } catch (t: Throwable) {
                        Timber.tag(TAG).e(t, "Failed to disable alarm with invalid playlist")
                    }
                }
            }
            return
        }
        val randomSong = intent.getBooleanExtra(EXTRA_ALARM_RANDOM_SONG, false)
        scope.launch {
            try {
                val playlistSongs =
                    withContext(Dispatchers.IO) {
                        database.playlistSongs(playlistId).first()
                    }
                if (playlistSongs.isEmpty()) {
                    if (alarmId.isNotBlank()) {
                        withContext(Dispatchers.IO) {
                            val alarms = MusicAlarmStore.load(this@MusicService)
                            val updated =
                                alarms.map { alarm ->
                                    if (alarm.id == alarmId) alarm.copy(enabled = false, nextTriggerAt = -1L) else alarm
                                }
                            MusicAlarmScheduler.scheduleAll(this@MusicService, updated)
                        }
                    }
                    return@launch
                }
                val items = playlistSongs.map { it.song.toMediaItem() }
                val playlistName =
                    withContext(Dispatchers.IO) {
                        database
                            .playlist(playlistId)
                            .first()
                            ?.playlist
                            ?.name
                    }
                withContext(Dispatchers.IO) {
                    MusicAlarmScheduler.scheduleFromPreferences(this@MusicService)
                }

                val alarmItems =
                    if (randomSong) {
                        val firstIndex = Random.nextInt(items.size)
                        buildList(items.size) {
                            add(items[firstIndex])
                            items.forEachIndexed { index, item ->
                                if (index != firstIndex) add(item)
                            }
                        }
                    } else {
                        items
                    }

                player.stop()
                player.clearMediaItems()
                playQueue(
                    ListQueue(
                        title = playlistName,
                        items = alarmItems,
                        startIndex = 0,
                        position = 0L,
                    ),
                    playWhenReady = true,
                )
            } catch (t: Throwable) {
                Timber.tag(TAG).e(t, "Failed to start alarm playback")
            }
        }
    }

    private fun handleForegroundServiceStartNotAllowed(error: Throwable?) {
        if (error != null) {
            Timber.tag(TAG).w(error, "Foreground service start denied during notification update")
        } else {
            Timber.tag(TAG).w("Foreground service start denied by MediaSessionService listener")
        }

        if (latestMediaNotification?.let { promotePlaybackServiceStart(it) } == true) {
            return
        }

        if (!::player.isInitialized) {
            stopSelf()
            return
        }

        if (player.isPlaying || isInListenTogetherRoom()) {
            Timber.tag(TAG).w("Keeping playback alive after denied foreground restart request")
            return
        }

        runCatching {
            pauseAllPlayersAndStopSelf()
        }.onFailure {
            Timber.tag(TAG).w(it, "Failed to stop service after foreground start denial")
            stopSelf()
        }
    }

    private fun isForegroundServiceStartNotAllowedException(error: IllegalStateException): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            error.javaClass.name == ForegroundServiceStartNotAllowedException::class.java.name

    /**
     * Updates all app widgets with current playback state
     */
    private var widgetUpdateInFlight = false
    private var pendingWidgetUpdate: Pair<Boolean, Boolean?>? = null

    private fun updateWidgetUI(
        isPlaying: Boolean,
        isLiked: Boolean? = currentSong.value?.song?.let { if (it.isEpisode) it.inLibrary != null else it.liked }
    ) {
        // Publish to the live wallpaper before the debounce below. This method is already
        // the app's "playback state changed" hook (called from every transport action and
        // state change), so publishing here covers all transitions with a single insertion
        // point instead of scattering writes across the service.
        HomeRingAudioState.publish(
            sessionId = player.audioSessionId,
            playing = isPlaying,
            muted = isMuted.value,
            casting = castConnectionHandler?.isCasting?.value == true,
            songId = currentSong.value?.song?.id,
            thumbnailUrl = currentSong.value?.song?.thumbnailUrl,
        )
        pendingWidgetUpdate = isPlaying to isLiked
        if (widgetUpdateInFlight) return
        widgetUpdateInFlight = true

        scope.launch {
            try {
                while (true) {
                    val (playing, isLikedRequested) = pendingWidgetUpdate ?: break
                    pendingWidgetUpdate = null

                    val songData = currentSong.value
                    val song = songData?.song
                    val songTitle = song?.title ?: getString(R.string.no_song_playing)
                    val artistName = songData?.artists?.joinToArtistString(getArtistSeparator(this@MusicService)) { it.name } ?: getString(R.string.tap_to_open)
                    val resolvedIsLiked = isLikedRequested == true

                    android.util.Log.i("HEARTBEAT", "updateWidgetUI fired playing=$playing song=${song?.title} local=${song?.isLocal}")

                    try {
                        // Hard timeout: a hung artwork load or RemoteViews build must never hold
                        // widgetUpdateInFlight forever, or every later update is silently dropped.
                        withTimeoutOrNull(20_000) {
                            widgetManager.updateWidgets(
                                title = songTitle,
                                artist = artistName,
                                artworkUri = song?.thumbnailUrl,
                                isPlaying = playing,
                                isLiked = resolvedIsLiked,
                                duration = if (player.duration != C.TIME_UNSET) player.duration else 0,
                                currentPosition = player.currentPosition,
                            )
                        } ?: android.util.Log.e("HEARTBEAT", "updateWidgets timed out")
                    } catch (e: Exception) {
                        android.util.Log.e("HEARTBEAT", "updateWidgets threw", e)
                    }

                    // Partner heartbeat: broadcast OUTSIDE the widget-update lock. Deduped per
                    // song+state so rapid-fire updateWidgetUI calls don't hammer Firestore.
                    val songForHeartbeat = song
                    if (songForHeartbeat != null && !songForHeartbeat.isLocal) {
                        val broadcastKey = "${playing}|${songForHeartbeat.id}"
                        if (broadcastKey == lastBroadcastKey) {
                            android.util.Log.i("HEARTBEAT", "skip duplicate broadcast $broadcastKey")
                        } else {
                            lastBroadcastKey = broadcastKey
                            heartbeatScope.launch {
                                val enabled = runCatching {
                                    runBlocking(Dispatchers.IO) {
                                        dataStore.data.first()[PartnerWidgetManager.HEARTBEAT_ENABLED_KEY] ?: true
                                    }
                                }.getOrDefault(true)
                                android.util.Log.i("HEARTBEAT", "broadcast enabled=$enabled key=$broadcastKey")
                                if (!enabled) return@launch
                                if (!playing) {
                                    songSharingRepository.clearMyStatus()
                                } else {
                                    songSharingRepository.updateMyStatus(
                                        songId = songForHeartbeat.id,
                                        title = songForHeartbeat.title,
                                        artist = artistName,
                                        coverUrl = songForHeartbeat.thumbnailUrl,
                                    )
                                }
                                android.util.Log.i("HEARTBEAT", "broadcast done")
                            }
                        }
                    } else if (songForHeartbeat == null || songForHeartbeat.isLocal) {
                        // Clear once on entering the idle/local state — not on every 200ms tick.
                        if (lastBroadcastKey != null) {
                            lastBroadcastKey = null
                            heartbeatScope.launch { songSharingRepository.clearMyStatus() }
                        }
                    }

                    // Widget UI debug test: render THIS device's own playback into the local
                    // Partner widget so its UI can be inspected without partner activity.
                    // Fully local (no Firebase in this path): the heartbeat monitor
                    // suppresses its idle pushes while the toggle is on, and the status
                    // is written to the widget cache so periodic re-renders stay live.
                    val widgetDebugTest = runBlocking(Dispatchers.IO) {
                        dataStore.data.first()[PartnerWidgetManager.WIDGET_UI_DEBUG_TEST_KEY] ?: false
                    }
                    if (widgetDebugTest && song != null && !song.isLocal) {
                        val debugName = partnerResolver.identity.value.myName ?: "me"
                        Timber.tag(TAG).d("Debug widget push: ${song.title}")
                        heartbeatScope.launch {
                            partnerWidgetManager.writeCachedStatus(
                                com.metrolist.music.widget.PartnerTrackStatus(
                                    songId = song.id,
                                    title = song.title,
                                    artist = artistName,
                                    coverUrl = song.thumbnailUrl,
                                    updatedAt = System.currentTimeMillis(),
                                ),
                                debugName,
                            )
                        }
                        partnerWidgetManager.updateFromStatus(
                            com.metrolist.music.widget.PartnerTrackStatus(
                                songId = song.id,
                                title = song.title,
                                artist = artistName,
                                coverUrl = song.thumbnailUrl,
                                updatedAt = System.currentTimeMillis(),
                            ),
                            partnerName = debugName,
                        )
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("HEARTBEAT", "updateWidgetUI loop failed", e)
            } finally {
                widgetUpdateInFlight = false
            }
        }
    }

    private var widgetUpdateJob: Job? = null

    private fun startWidgetUpdates() {
        widgetUpdateJob?.cancel()
        widgetUpdateJob =
            scope.launch {
                while (isActive) {
                    if (player.isPlaying) {
                        updateWidgetUI(true)
                    }
                    delay(200)
                }
            }
    }

    private fun stopWidgetUpdates() {
        widgetUpdateJob?.cancel()
        widgetUpdateJob = null
    }

    private fun shareSong() {
        val songData = currentSong.value
        val songId = songData?.song?.id ?: return

        val shareIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=$songId")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        startActivity(
            Intent.createChooser(shareIntent, null).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    /**
     * Get the stream URL for a given media ID.
     * This is used for Google Cast to send the audio URL to Chromecast.
     */
    suspend fun getStreamUrl(mediaId: String): String? =
        withContext(Dispatchers.IO) {
            try {
                val song = database.songEntity(mediaId)
                val playbackData =
                    YTPlayerUtils
                        .playerResponseForPlayback(
                            videoId = mediaId,
                            audioQuality = audioQuality,
                            connectivityManager = connectivityManager,
                            contentHints = ContentHints(
                                isExplicit = song?.explicit,
                                isUploaded = song?.isUploaded,
                            ),
                        ).getOrNull()
                playbackData?.streamUrl
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to get stream URL for Cast")
                null
            }
        }

    /**
     * Initialize Google Cast support
     */
    private fun initializeCast() {
        if (dataStore.get(com.metrolist.music.constants.EnableGoogleCastKey, true)) {
            try {
                castConnectionHandler = CastConnectionHandler(this, scope, this)
                castConnectionHandler?.initialize()
                timber.log.Timber.d("Google Cast initialized")
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to initialize Google Cast")
            }
        }
    }

    private fun releaseExoPlayer(player: ExoPlayer) {
        playerNormalizationProcessors.remove(player)
        playerSilenceProcessors.remove(player)
        playerEqualizerProcessors.remove(player)?.let(equalizerService::removeAudioProcessor)
        player.release()
    }

    companion object {
        const val ACTION_ALARM_TRIGGER = "com.metrolist.music.action.ALARM_TRIGGER"
        const val EXTRA_ALARM_ID = "extra_alarm_id"
        const val EXTRA_ALARM_PLAYLIST_ID = "extra_alarm_playlist_id"
        const val EXTRA_ALARM_RANDOM_SONG = "extra_alarm_random_song"

        const val ROOT = "root"
        const val SONG = "song"
        const val ARTIST = "artist"
        const val ALBUM = "album"
        const val PLAYLIST = "playlist"
        const val YOUTUBE_PLAYLIST = "youtube_playlist"
        const val SEARCH = "search"
        const val SHUFFLE_ACTION = "__shuffle__"

        const val CHANNEL_ID = "music_channel_01"
        const val NOTIFICATION_ID = 888
        const val ERROR_CODE_NO_STREAM = 1000001
        const val CHUNK_LENGTH = 512 * 1024L
        const val PERSISTENT_QUEUE_FILE = "persistent_queue.data"
        const val PERSISTENT_AUTOMIX_FILE = "persistent_automix.data"
        const val PERSISTENT_PLAYER_STATE_FILE = "persistent_player_state.data"
        const val MAX_CONSECUTIVE_ERR = 3
        const val MAX_RETRY_COUNT = 10

        /** How long waiting for the network may last before pausing with retry controls (upstream #7). */
        internal fun networkWaitLimitMs(hadProgress: Boolean): Long =
            if (hadProgress) 10 * 60_000L else 2 * 60_000L

        internal fun shouldGiveUpWaitingForNetwork(waitedMs: Long, hadProgress: Boolean): Boolean =
            waitedMs >= networkWaitLimitMs(hadProgress)

        /** Healthy playback (same song, actually playing) required before retry counters re-arm. */
        internal const val HEALTHY_REARM_MS = 30_000L

        /** Error codes that prove the local bytes don't decode, so the entries get dropped and streamed fresh. */
        internal val DECODING_ERROR_CODES =
            setOf(
                PlaybackException.ERROR_CODE_DECODING_FAILED,
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            )

        private const val INITIAL_BUFFER_RECOVERY_DELAY_MS = 15_000L
        private const val INITIAL_BUFFER_RECOVERY_POSITION_MS = 5_000L
        // Upcoming-stream prefetch depth for warmUpcomingStreams().
        private const val STREAM_WARM_COUNT = 3
        // Whole-song caching while playing: upcoming songs pre-cached per track, and how soon after
        // playback starts their fetching may begin (upstream: 1.5 s; the current song waits for its third).
        private const val WHOLE_CACHE_UPCOMING_COUNT = 2
        private const val WHOLE_CACHE_UPCOMING_DELAY_MS = 1_500L
        private const val WHOLE_CACHE_POLL_MS = 250L
        private const val WHOLE_CACHE_MAX_ATTEMPTS = 2
        // Debounce for saveQueueToDisk(): snapshots collapse, teardown flushes sync.
        private const val QUEUE_SAVE_DEBOUNCE_MS = 2_000L
        private const val MAX_GAIN_MB = 300 // Maximum gain in millibels (3 dB)
        private const val MIN_GAIN_MB = -1500 // Minimum gain in millibels (-15 dB)

        private const val TAG = "MusicService"

        @Volatile
        var isRunning = false
            private set
            
        @Volatile
        var shutdownDeferred = kotlinx.coroutines.CompletableDeferred<Unit>().apply { complete(Unit) }
    }
}
