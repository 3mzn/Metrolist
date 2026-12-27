/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import com.metrolist.music.db.daos.MixAnalysisDao
import com.metrolist.music.db.entities.MixAnalysisEntity
import com.metrolist.music.constants.AudioQuality
import com.metrolist.music.utils.YTPlayerUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The smallest audio stream for a song, for scanning ([MixTempo]). */
interface MixStreams {
    fun smallestAudio(id: String): AudioInfo?

    data class AudioInfo(val url: String, val contentLength: Long, val durationSec: Int)
}

/** Fork helper: the smallest-stream resolver for song scans (service and DJ prescan worker). */
fun mixStreamsFor(context: Context): MixStreams = object : MixStreams {
    override fun smallestAudio(id: String): MixStreams.AudioInfo? = runBlocking {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return@runBlocking null
        val data = YTPlayerUtils.playerResponseForPlayback(
            videoId = id,
            audioQuality = AudioQuality.LOW,
            connectivityManager = connectivity,
        ).getOrNull() ?: return@runBlocking null
        MixStreams.AudioInfo(
            url = data.streamUrl,
            contentLength = data.format.contentLength ?: -1,
            durationSec = data.videoDetails?.lengthSeconds?.toIntOrNull() ?: 0,
        )
    }
}

class MixTempo(
    private val context: Context,
    private val dao: MixAnalysisDao,
    private val scope: CoroutineScope,
    private val streams: MixStreams,
    /** Where the song's audio is on the phone, if it is (may copy it to the file it's given), else null. */
    private val local: (id: String, scratch: File) -> android.net.Uri? = { _, _ -> null },
    /** Blocks while the playing song is still loading (a scan starting then competed with it); off the main thread. */
    private val yieldToPlaying: () -> Unit = {},
    /** Music is playing right now (DJ mode's quick scans then go one at a time). */
    private val playing: () -> Boolean = { false },
    /** The song's audio is all on the phone now (a local file, a download, the song cache): quick, nothing copied. */
    private val onPhone: (id: String) -> Boolean = { false },
    /** A whole-song background fetch for [id] is planned or running (playback service): wait for it instead of fetching again for the scan. */
    private val cacheBusy: (id: String) -> Boolean = { false },
) {
    private val http = OkHttpClient()
    /** What came of saving a song whole for its scan ([saveAhead]). */
    enum class Saved {
        /** It's in the song cache, or as much as came before the connection broke: the rest another time. */
        SAVED,
        /** The player's file is much bigger than a scan's, or none of it could be kept: the scan fetches its own. */
        NOT_SUITED,
        /** Stopped ([Fetch.stop]): nothing more is fetched for this scan. */
        STOPPED,
    }

    /**
     * A song's audio being fetched for its scan (#845): saved whole, or its own smallest file. Both block on the
     * network, where cancelling a coroutine doesn't reach; [stop] does. [ahead]: for the queue's scan, which gives way
     * when the song becomes the player's own ([letGo]); a scan the listener asked for goes on.
     */
    class Fetch internal constructor(val id: String, internal val ahead: Boolean) {
        @Volatile var stopped = false
            private set
        private var cancel: (() -> Unit)? = null

        /** [cancel] ends the request about to start; at once when this has been stopped already. */
        fun stopsWith(cancel: () -> Unit) {
            if (synchronized(this) { this.cancel = cancel; stopped }) cancel()
        }

        fun stop() { synchronized(this) { stopped = true; cancel }?.invoke() }
    }

    /** Songs being fetched for their scans, or waiting to be. */
    private val fetches = ConcurrentHashMap.newKeySet<Fetch>()
    /** One song is fetched at a time, apart from [lock]: a scan with its audio on the phone never waits for a download. */
    private val fetching = Mutex()

    /**
     * [id] is the player's own to fetch now (playing, or next): what the queue's scan was fetching of it stops at once
     * (a saved part stays), and isn't held against the song. It can be scanned later, from the player's copy.
     */
    fun letGo(id: String) { for (f in fetches) if (f.ahead && f.id == id) f.stop() }

    // Room-backed scan store (fork adaptation of Prism's SharedPreferences): rows loaded
    // into memory by [preload]; the engine loop reads these maps synchronously, writes go
    // through [storeWhole]/[storeQuick] and upsert to the database.
    private val analysis = ConcurrentHashMap<String, MixAnalysisEntity>()
    private val shapes = ConcurrentHashMap<String, SongShape>()

    suspend fun preload() {
        dao.getAll().forEach { row ->
            analysis[row.songId] = row
            row.shape?.let { bytes -> SongShape.decode(bytes)?.let { shapes[row.songId] = it } }
        }
    }

    fun shape(id: String): SongShape? = shapes[id]

    private fun storeWhole(id: String, s: Scan) {
        val row = (analysis[id] ?: MixAnalysisEntity(songId = id)).copy(
            // Version 4: version-3 rows may come from partly cached copies (see mixLocalAudio);
            // they rescan once (old()), while shapes and keys carried over in this copy survive.
            tempoVersion = 4,
            bpm = s.tempo?.bpm,
            bpmConfidence = s.tempo?.confidence,
            firstSoundMs = s.tempo?.firstSoundMs,
            lastSoundMs = s.tempo?.lastSoundMs,
            firstBeatMs = s.tempo?.firstBeatMs,
            outroBeatMs = s.tempo?.outroBeatMs,
            fadeOutMs = s.tempo?.fadeOutMs ?: -1,
            quietIntroMs = s.tempo?.quietIntroMs ?: -1,
            keyVersion = MusicKey.VERSION,
            keyTonic = s.key?.tonic,
            keyMinor = s.key?.minor ?: false,
            keyConfidence = s.key?.confidence,
            lufs = s.lufs,
            peakDb = s.peakDb,
            brightness = s.brightness,
            energy = Energy.of(s.lufs, s.tempo?.confidence, s.brightness),
            whole = true,
            shape = s.shape?.encode(),
            shapeVersion = if (s.shape != null) 1 else analysis[id]?.shapeVersion ?: 0,
            measuredAt = System.currentTimeMillis(),
        )
        analysis[id] = row
        s.shape?.let { shapes[id] = it }
        scope.launch { runCatching { dao.upsert(row) } }
    }

    private fun storeQuick(id: String, tempo: Tempo?, key: MusicKey?, lufs: Float?) {
        val row = (analysis[id] ?: MixAnalysisEntity(songId = id)).copy(
            quickBpm = tempo?.bpm,
            quickConfidence = tempo?.confidence,
            quickLufs = lufs,
            keyVersion = MusicKey.VERSION,
            keyTonic = key?.tonic,
            keyMinor = key?.minor ?: false,
            keyConfidence = key?.confidence,
            measuredAt = System.currentTimeMillis(),
        )
        analysis[id] = row
        scope.launch { runCatching { dao.upsert(row) } }
    }
    /** Song id -> when its scan failed. Left alone for a while only: a dropped connection isn't the song's fault. */
    private val failed = ConcurrentHashMap<String, Long>()
    private fun failedLately(id: String) = failed[id]?.let { SystemClock.elapsedRealtime() - it < FAILED_FOR_MS } == true
    private fun failedNow(id: String) { failed[id] = SystemClock.elapsedRealtime() }
    /** One song is decoded at a time: a whole song's decoding is the heaviest thing Prism does in the background. */
    private val lock = Mutex()

    /** Forgets what was measured of [id] (another version of it plays now), so it's measured again. */
    fun forget(id: String) {
        analysis.remove(id)
        shapes.remove(id)
        failed.remove(id)
        scope.launch { runCatching { dao.delete(id) } }
    }

    /** Every song measured so far, whole or by a quick scan (what [measuredCount] counts). */
    fun measuredIds(): Set<String> = analysis.keys.toSet()

    // (Prism's traitsFromPrefs dropped: the fork has no song_traits table.)

    fun cached(id: String): Tempo? = analysis[id]?.toTempoOrNull()

    /** How many songs have been measured so far, whole or by a quick scan: what a calm ↔ energetic radio has to go by. */
    fun measuredCount(): Int = analysis.size

    /** The song's measured loudness (integrated LUFS), once it's been scanned. */
    fun loudness(id: String): Float? = analysis[id]?.lufs

    /** The song's loudest sample (dBFS), once it's been scanned (by 1.8.0 or later). */
    fun peak(id: String): Float? = analysis[id]?.peakDb

    /** Measured before peaks were (1.8.0): Normalize can lift it no more than 6 dB until it's scanned again. */
    private fun noPeak(id: String) = loudness(id) != null && analysis[id]?.peakDb == null

    /** The song's key once it's been scanned for one (null for none clear, or not scanned yet). */
    fun key(id: String): MusicKey? = analysis[id]?.toMusicKeyOrNull()

    /** Scanned for its key by the current [KeyDetector] (with or without a clear answer). */
    fun keyed(id: String) = analysis[id]?.keyVersion == MusicKey.VERSION

    private fun scanned(id: String) = analysis.containsKey(id)

    /** Scanned before the song's fade-out and intro were measured (for Mix's Auto length), or at version 3 (partly cached copies): scanned again once. */
    private fun old(id: String) = analysis[id]?.tempoVersion?.let { it == 2 || it == 3 } == true

    private fun MixAnalysisEntity.toTempoOrNull(): Tempo? {
        if (tempoVersion != 4) return null
        return Tempo(
            bpm ?: return null,
            bpmConfidence ?: return null,
            firstSoundMs ?: return null,
            lastSoundMs ?: return null,
            firstBeatMs ?: return null,
            outroBeatMs ?: return null,
            fadeOutMs,
            quietIntroMs,
        )
    }

    private fun MixAnalysisEntity.toMusicKeyOrNull(): MusicKey? {
        if (keyVersion != MusicKey.VERSION) return null
        val tonic = keyTonic ?: return null
        return MusicKey(tonic, keyMinor, keyConfidence ?: 1f)
    }

    /** [shape]: energy and bass a second at a time, for Automix (1.8.8), kept beside the waveform outline. */
    internal class Scan(val tempo: Tempo?, val lufs: Float?, val key: MusicKey?, val peakDb: Float?, val brightness: Double?, val shape: SongShape? = null)

    // ---------------------------------------------------------------- DJ mode's quick scan

    /** Song id -> "bpm|confidence|lufs" from a [QuickScan] (the full scan's figures win when there are both). */
    // (Quick-scan results live in the quick* columns of MixAnalysisEntity.)
    /** A few quick scans at once (each is a third of a song, at background priority); separate from the full scans. */
    private val quickGate = kotlinx.coroutines.sync.Semaphore(QUICK_AT_ONCE)

    enum class QuickResult { KEYED, NEEDS_NETWORK, FAILED }

    /** The tempo DJ mode goes by: the full scan's when it's steady, else the quick scan's when that's steady. */
    fun djBpm(id: String): Double? = cached(id)?.takeIf { it.steady }?.bpm ?: quick(id)?.takeIf { it.second >= Tempo.MIN_CONFIDENCE }?.first

    /** The loudness DJ mode goes by (its energy): measured whole, else from the quick scan. */
    fun djLoudness(id: String): Float? = loudness(id) ?: quick(id)?.third

    private fun quick(id: String): Triple<Double, Double, Float?>? {
        val row = analysis[id] ?: return null
        val bpm = row.quickBpm ?: return null
        return Triple(bpm, row.quickConfidence ?: 0.0, row.quickLufs)
    }

    /**
     * DJ mode's look at a song: its key, tempo and loudness from three stretches of it ([QuickScan]), fetched by range
     * when it isn't on the phone ([network] allowing). A song already scanned for its key is [QuickResult.KEYED] at once.
     */
    suspend fun quickScan(
        id: String, network: Boolean, priority: Int = android.os.Process.THREAD_PRIORITY_BACKGROUND,
        /** A job Android scheduled (charging, screen off), which has limits of its own rather than [BackgroundBudget]'s. */
        scheduled: Boolean = false,
    ): QuickResult {
        if (keyed(id)) return QuickResult.KEYED
        if (failedLately(id)) return QuickResult.FAILED
        // While music plays, one at a time (Reddit 1.7: "DJ mode is so laggy": three decodes beside playback were too
        // much for mid-range phones); while paused, a few at once.
        // A scheduled job does one at a time, with music off, and doesn't wait behind scans held while the listener's away.
        if (scheduled) return quickScanNow(id, network, priority, scheduled = true)
        return quickGate.withPermit { if (playing()) playingGate.withLock { quickScanNow(id, network, priority, scheduled) } else quickScanNow(id, network, priority, scheduled) }
    }

    /** One quick scan at a time while music plays ([quickScan]). */
    private val playingGate = kotlinx.coroutines.sync.Mutex()

    private suspend fun quickScanNow(id: String, network: Boolean, priority: Int, scheduled: Boolean): QuickResult {
        if (keyed(id)) return QuickResult.KEYED
        return run {
            withContext(Dispatchers.IO) {
                val started = System.nanoTime()
                val before = android.os.Process.getThreadPriority(android.os.Process.myTid())
                android.os.Process.setThreadPriority(priority)
                runCatching { yieldToPlaying() }
                try {
                    val (r, bytes) = quickRead(id, network) ?: return@withContext QuickResult.NEEDS_NETWORK
                    storeQuick(id, r.tempo, r.key, r.lufs)
                    Log.i(
                        TAG, "quick-scanned $id in ${(System.nanoTime() - started) / 1_000_000} ms (${bytes / 1024} KB): key " +
                            (r.key?.let { "${it.name} (${it.camelot})" } ?: "unclear") + ", " +
                            (r.tempo?.let { "%.1f BPM (confidence %.1f)".format(it.bpm, it.confidence) } ?: "no clear beat"),
                    )
                    QuickResult.KEYED
                } catch (e: Exception) {
                    Log.w(TAG, "quick scan of $id failed: $e")
                    failedNow(id)
                    QuickResult.FAILED
                } finally {
                    android.os.Process.setThreadPriority(before)
                }
            }
        }
    }

    /** The quick scan's result and the bytes it downloaded; null when the song isn't on the phone and [network] says no. */
    private fun quickRead(id: String, network: Boolean): Pair<QuickScan.Result, Long>? {
        val scratch = File(context.cacheDir, "djq_$id.part")
        val ex = MediaExtractor()
        var ranged: RangedSource? = null
        try {
            var durationMs = 0L
            val uri = local(id, scratch)
            if (uri != null) ex.setDataSource(context, uri, null)
            else {
                if (!network || id.startsWith("file:") || id.startsWith("/")) return null
                val a = streams.smallestAudio(id) ?: return null
                if (a.contentLength <= 0) throw java.io.IOException("the stream's length is unknown")
                ranged = RangedSource(http, a.url, a.contentLength)
                ex.setDataSource(ranged)
                durationMs = a.durationSec * 1000L
            }
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw java.io.IOException("no audio track")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            if (fmt.containsKey(MediaFormat.KEY_DURATION)) durationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000
            if (durationMs <= 0) throw java.io.IOException("the song's length is unknown")
            val (pieces, sr) = QuickScan.decode(ex, track, QuickScan.windows(durationMs)) ?: throw java.io.IOException("couldn't decode its audio")
            // The extractor takes a failed read for the end of the song. A key from part of one isn't kept (a link that
            // ran out while the scan waited for the listener to come back, say); it's asked again another time.
            ranged?.failure?.let { throw it }
            return QuickScan.analyse(pieces, sr) to (ranged?.fetched ?: 0L)
        } finally {
            ex.release()
            ranged?.close()
            scratch.delete()
        }
    }

    /**
     * Scans the song now if it hasn't been ([network]: whether its audio may be downloaded when it isn't on the phone),
     * and returns its tempo; null when it has none that's clear, or it can't be scanned yet. [edges]: a song scanned
     * before its fade-out and intro were measured is scanned again (only Crossfade's automatic length needs them), and
     * with [key], one scanned before its key was (DJ mode), with [wave], one with no outline for the waveform bar, and
     * with [peak], one scanned before its peak was (Normalize).
     *
     * [upNext]: the player streams the song now or next. Nothing is fetched for its scan: it waits (without holding the
     * scans' lock) for the player's own copy to be whole in the song cache, and reads that ([playersCopy]); with no copy
     * whole in time, the song isn't scanned this time. A16, 1.9.1's third reading (#845): the player loads five minutes
     * ahead, so it holds the next song open while the one before plays, and Media3's cache keeps the part not yet loaded
     * locked to that read. Saved "whole" for the scan beside it, the locked part came from the network again and wasn't
     * kept, so nothing new was saved and the scan fetched its own smallest file as well: three copies of each song.
     * Mobile data needs no permission for it either: the player fetches it anyway. [ahead]: a song further up the
     * queue, about to play but not by the player's hand yet: what's fetched for it may be kept for that ([saveAhead]),
     * and stops once it is in the player's hand ([letGo]). Songs are fetched one at a time and decoded one at a time, each
     * on its own lock, so one whose audio is here never waits for another's download.
     */
    suspend fun measure(
        id: String, network: Boolean = true, edges: Boolean = true, key: Boolean = false, wave: Boolean = false, peak: Boolean = false,
        upNext: Boolean = false, ahead: Boolean = false,
    ): Tempo? {
        fun done() = scanned(id) && !(edges && old(id)) && !(key && !keyed(id)) &&
            !(peak && noPeak(id))
        if (done() || failedLately(id)) return cached(id)
        // The player's own copy, waited for, or what's on the phone: nothing is fetched, so nothing else's download is
        // waited for either (the waveform bar and Crossfade's ending need the playing song's scan soon).
        if (upNext) return if (playersCopy(id)) decoded(id, ::done, fromPlayer = true) else cached(id)
        if (!network || id.startsWith("file:") || id.startsWith("/")) return decoded(id, ::done)
        val fetch = Fetch(id, ahead)
        fetches += fetch
        try {
            return stopsIfLetGo(fetch) {
                // The whole-song cache fetch (when planned for this song) provides the scan's copy:
                // wait for it (bounded), then [fetched] reads it from the phone instead of downloading again.
                if (cacheBusy(id)) awaitCacheBusy(id)
                fetching.withLock {
                    if (done() || failedLately(id) || fetch.stopped) return@withLock cached(id)
                    val file = File(context.cacheDir, "mix_$id.fetched.part")
                    try {
                        val uri = fetched(fetch, file) ?: return@withLock cached(id) // stopped, or not all of it came
                        decoded(id, ::done) { uri }
                    } finally {
                        file.delete()
                    }
                }
            }
        } finally {
            fetches -= fetch
        }
    }

    /** [fetch]'s song, for its scan ([audioFor]), at background priority; a real failure is remembered, a stop isn't. */
    private suspend fun fetched(fetch: Fetch, file: File): android.net.Uri? = withContext(Dispatchers.IO) {
        val before = android.os.Process.getThreadPriority(android.os.Process.myTid())
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        try {
            runCatching { yieldToPlaying() }
            runCatching { audioFor(fetch, file) }.getOrElse {
                if (isActive && !fetch.stopped) { failedNow(fetch.id); Log.w(TAG, "scan of ${fetch.id} failed: $it") }
                null
            }
        } finally {
            android.os.Process.setThreadPriority(before)
        }
    }

    /**
     * Fetches the song (blocking): saved whole as the player would stream it when that does ([saveAhead]), else its own
     * smallest file into [file]. Null when it was stopped, or only part of it could be saved.
     */
    private fun audioFor(fetch: Fetch, file: File): android.net.Uri? {
        val id = fetch.id
        if (fetch.stopped) return null
        local(id, file)?.let { return it }
        if (fetch.stopped) return null
        val a = streams.smallestAudio(id) ?: return null
        // Fork guard (Prism caps decoding, not the download): a huge stream isn't worth scanning.
        if (a.contentLength > MAX_SCAN_DOWNLOAD_BYTES) return null
        if (fetch.stopped) return null
        Log.d(TAG, "downloading $id to scan it")
        val call = http.newCall(Request.Builder().url(a.url).apply {
            if (a.contentLength > 0) header("Range", "bytes=0-${a.contentLength - 1}")
        }.build())
        fetch.stopsWith(call::cancel)
        call.execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("audio returned HTTP ${r.code}")
            file.outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
        }
        return android.net.Uri.fromFile(file)
    }

    /**
     * Decodes and measures the song, one at a time, unless [done] meanwhile. [audio]: where its sound is (it may be
     * copied to the file given); null when it isn't on the phone.
     */
    private suspend fun decoded(
        id: String, done: () -> Boolean, fromPlayer: Boolean = false, audio: (File) -> android.net.Uri? = { local(id, it) },
    ): Tempo? = lock.withLock {
        if (done()) return@withLock cached(id)
        withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            // Decoding a whole song is heavy: at background priority, so the playing song's own loading comes first.
            val before = android.os.Process.getThreadPriority(android.os.Process.myTid())
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            runCatching { yieldToPlaying() }
            val r = try {
                runCatching { scan(id, fromPlayer, audio) }.onFailure { Log.w(TAG, "scan of $id failed: $it") }
            } finally {
                android.os.Process.setThreadPriority(before)
            }
            val s = r.getOrNull()
            when {
                r.isFailure -> { failedNow(id); MixCounters.scanFailed(); cached(id) }
                s == null -> cached(id) // not on the phone, and no network for it now
                else -> {
                    storeWhole(id, s)
                    MixCounters.scanCompleted()
                    val ms = (System.nanoTime() - started) / 1_000_000
                    val t = s.tempo
                    Log.i(TAG, "scanned $id in $ms ms: loudness ${s.lufs?.let { "%.1f LUFS".format(it) } ?: "unknown"}, " +
                        (if (t == null) "no clear music" else "%.1f BPM (confidence %.1f), music %d–%d ms, first beat %d ms"
                            .format(t.bpm, t.confidence, t.firstSoundMs, t.lastSoundMs, t.firstBeatMs)) +
                        ", key ${s.key?.let { "${it.name} (${it.camelot}, confidence %.3f)".format(it.confidence) } ?: "unclear"}")
                    t
                }
            }
        }
    }

    /**
     * Runs [block]; this coroutine let go meanwhile (a newer queue, the page closed) stops [fetch] at once (#845): it
     * blocks on the network, and a cancelled coroutine alone doesn't stop it, so it went on fetching beside the player's
     * own read of the song.
     */
    private suspend fun <T> stopsIfLetGo(fetch: Fetch, block: suspend () -> T): T = kotlinx.coroutines.coroutineScope {
        var done = false
        val watch = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try { kotlinx.coroutines.awaitCancellation() } finally { if (!done) fetch.stop() }
        }
        try { block() } finally { done = true; watch.cancel() }
    }

    /**
     * Waits until [id] is whole on the phone ([onPhone]), at most [playersCopyWaitMs]; true when it is. A newer queue or
     * song cancels the scans waiting for it ([PlaybackService.scanAhead]).
     */
    private suspend fun playersCopy(id: String): Boolean = withContext(Dispatchers.IO) { waitForCopy(id) }

    /** Waits (bounded, without holding [fetching]) until the planned whole-song fetch for [id] finishes or the copy lands. */
    private suspend fun awaitCacheBusy(id: String) {
        withContext(Dispatchers.IO) {
            kotlinx.coroutines.withTimeoutOrNull(CACHE_BUSY_WAIT_MS) {
                while (cacheBusy(id) && !onPhone(id)) kotlinx.coroutines.delay(PLAYERS_COPY_POLL_MS)
            }
        }
    }

    private suspend fun waitForCopy(id: String): Boolean {
        if (onPhone(id)) return true
        Log.i(TAG, "song scan of $id waits for the player's own copy")
        val whole = kotlinx.coroutines.withTimeoutOrNull(playersCopyWaitMs) {
            while (!onPhone(id)) kotlinx.coroutines.delay(PLAYERS_COPY_POLL_MS)
            true
        } == true
        if (!whole) Log.i(TAG, "song scan of $id: the player's copy wasn't whole in time; not scanned this time")
        return whole
    }

    /** Null when [audio] has none. [fromPlayer]: it's the player's own copy, waited for ([playersCopy]). */
    private fun scan(id: String, fromPlayer: Boolean, audio: (File) -> android.net.Uri?): Scan? {
        val file = File(context.cacheDir, "mix_$id.part")
        try {
            val uri = audio(file) ?: return null
            if (fromPlayer) Log.i(TAG, "scanning $id from the player's own copy")
            var dumpOut: java.io.BufferedOutputStream? = null
            var dumpFile: File? = null
            var scanned = false
            val dumpBuf = if (com.metrolist.music.BuildConfig.DEBUG && context.getExternalFilesDir(null)?.let { File(it, "mix_dump").exists() } == true) {
                java.nio.ByteBuffer.allocate(STREAM_CHUNK * 4).order(ByteOrder.LITTLE_ENDIAN)
            } else null
            return try {
                analyseStream(
                    feed = { onChunk ->
                        decodeStream(uri) { samples, len, rate ->
                            // Debug builds keep the decoded audio when asked (adb shell touch …/files/mix_dump), for tuning [Tempo.analyze].
                            if (dumpBuf != null) runCatching {
                                val out = dumpOut ?: context.getExternalFilesDir(null)?.let { dir ->
                                    File(dir, "mix_${id}_$rate.f32").also { dumpFile = it }.outputStream().buffered().also { dumpOut = it }
                                }
                                if (out != null) {
                                    dumpBuf.clear()
                                    for (i in 0 until len) dumpBuf.putFloat(samples[i])
                                    out.write(dumpBuf.array(), 0, len * 4)
                                }
                            }
                            onChunk(samples, len, rate)
                        }
                    },
                )?.also { scanned = true } ?: throw java.io.IOException("couldn't decode its audio")
            } finally {
                runCatching { dumpOut?.close() }
                // A scan that failed or came back empty (under 20 s) leaves no dump behind.
                if (!scanned) runCatching { dumpFile?.delete() }
            }
        } finally {
            file.delete()
        }
    }

    /**
     * Decodes [uri] to mono PCM (~11–12 kHz) in pieces, handing each chunk (at most [STREAM_CHUNK] samples, in one
     * reused array) to [onChunk] instead of holding the whole song in memory. Returns the loudest sample seen (0 … 1),
     * or negative if the audio had no audio track or was shorter than 20 seconds.
     */
    private fun decodeStream(uri: android.net.Uri, onChunk: (samples: FloatArray, length: Int, rate: Int) -> Unit): Float {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: return -1f
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            dec.configure(fmt, null, null, 0)
            dec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var factor = max(1, rate / 11025)
            val chunk = FloatArray(STREAM_CHUNK)
            var chunkLen = 0
            var count = 0
            val mono = Downmix()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val i = dec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val size = runCatching { ex.readSampleData(dec.getInputBuffer(i)!!, 0) }.getOrDefault(-1)
                        if (size < 0) {
                            dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                ease()
                val o = dec.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = dec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    if (count == 0) factor = max(1, rate / 11025)
                } else if (o >= 0) {
                    val buf = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val frames = info.size / (channels * (if (isFloat) 4 else 2))
                    val sr = rate / factor
                    mono.add(buf, frames, channels, isFloat, factor) { v ->
                        chunk[chunkLen++] = v
                        count++
                        if (chunkLen == chunk.size) {
                            onChunk(chunk, chunkLen, sr)
                            chunkLen = 0
                        }
                    }
                    dec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    if (count > MAX_SECONDS * sr) break
                } else if (inputDone && o == MediaCodec.INFO_TRY_AGAIN_LATER && count > 0) {
                    break
                }
            }
            val sr = rate / factor
            if (chunkLen > 0) onChunk(chunk, chunkLen, sr)
            if (count < sr * 20) return -1f
            return mono.peak
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }

    companion object {
        private const val TAG = "MixTempo"
        /** How long a scan waits for the player's own copy of a song it streams ([playersCopy]); tests shorten it. */
        @Volatile internal var playersCopyWaitMs = 20 * 60_000L
        /** How often it looks: a cheap look at the cache's index. */
        private const val PLAYERS_COPY_POLL_MS = 1_000L
        /** How long a scan waits for the planned whole-song fetch of its song before fetching its own copy. */
        private const val CACHE_BUSY_WAIT_MS = 60_000L
        /** DJ mode's quick scans running at once. */
        private const val QUICK_AT_ONCE = 3
        /** Samples per streaming decode chunk (~16 KB of floats). */
        internal const val STREAM_CHUNK = 4096

        /**
         * Streaming scan: [feed] decodes the song in pieces and passes each chunk to its callback, returning the
         * loudest sample seen (0 … 1) or negative if decoding failed / was too short. Loudness, bands, key, waveform
         * outline, and song shape all update incrementally so no full-song PCM buffer is ever allocated.
         */
        internal fun analyseStream(
            feed: (onChunk: (samples: FloatArray, length: Int, rate: Int) -> Unit) -> Float,
            step: () -> Unit = ::ease,
        ): Scan? {
            val heard = hearStream(feed) ?: return null
            step()
            val brightness = runCatching { Energy.brightness(heard.bands) }.getOrNull()
            return Scan(Tempo.analyze(heard.bands, heard.frameMs, offsetMs = heard.offsetMs), heard.lufs, heard.key, heard.peakDb, brightness, heard.shape)
        }

        /** Runs all sample-level streaming accumulators in one pass and drops them before tempo analysis. */
        private fun hearStream(
            feed: (onChunk: (samples: FloatArray, length: Int, rate: Int) -> Unit) -> Float,
        ): Heard? {
            var sr = 0
            var loudness: LoudnessStream? = null
            var bandStream: BandStream? = null
            var keyStream: KeyDetector.Stream? = null
            var shapeStream: SongShape.Stream? = null
            val peak = feed { samples, length, rate ->
                if (length <= 0) return@feed
                if (sr == 0) {
                    sr = rate
                    loudness = LoudnessStream(rate)
                    bandStream = BandStream(rate)
                    keyStream = KeyDetector.Stream(rate)
                    shapeStream = SongShape.Stream(rate)
                }
                loudness!!.add(samples, length)
                bandStream!!.add(samples, length)
                keyStream!!.add(samples, length)
                shapeStream!!.add(samples, length)
            }
            if (peak < 0f || sr <= 0) return null
            val lufs = loudness!!.finish()?.let { it + MONO_TO_STEREO_DB }
            val key = runCatching { keyStream!!.finish() }.getOrNull()
            val shape = runCatching { shapeStream!!.finish() }.getOrNull()
            val bands = bandStream!!.finish()
            val frameMs = (sr / 100) * 1000.0 / sr
            val peakDb = peak.takeIf { it > 0f }?.let { (20 * kotlin.math.log10(it.toDouble())).toFloat() }
            return Heard(lufs, bands, frameMs, BandStream.WINDOW / 2 * 1000.0 / sr, key, peakDb, shape)
        }

        /** What a scan reads straight from the samples, and none of the samples themselves. */
        private class Heard(val lufs: Float?, val bands: Array<FloatArray>, val frameMs: Double, val offsetMs: Double, val key: MusicKey?, val peakDb: Float?, val shape: SongShape?)

        /** When the sound last ran dry (SystemClock.elapsedRealtime; set by the playback service). */
        @Volatile var lastUnderrunAt = 0L

        /**
         * A scan's decoding steps aside while the sound has run dry in the last few seconds (GitHub #103: on a budget
         * phone, a song scan of a minute's work kept running while the output starved, again and again). Called from
         * the decode loops, off the main thread.
         */
        fun ease() {
            var waited = 0
            while (android.os.SystemClock.elapsedRealtime() - lastUnderrunAt < EASE_AFTER_UNDERRUN_MS && waited < MAX_EASE_MS) {
                Thread.sleep(250); waited += 250
            }
            // And on a phone with few cores, while the listener scrolls or taps (GitHub #343: a Redmi A3 lagged
            // scrolling playlists while the next songs were decoded beside it).
            waited = 0
            while (waited < MAX_TOUCH_WAIT_MS && stepsAside(slowPhone, touchDown, android.os.SystemClock.uptimeMillis() - touchedAt, urgentScans.get())) {
                Thread.sleep(100); waited += 100
            }
            // And within what the processor can spare out of sight (#373: Android closed Prism for it). A song's end waiting
            // for a scan doesn't wait for that.
            BackgroundBudget.pace { urgentScans.get() == 0 }
        }

        /**
         * Whether the file the player would stream ([player] bytes) does for the scan too, in place of the smallest one
         * ([smallest]): only where it's hardly bigger (Low), as a song skipped meanwhile was fetched for nothing.
         */
        internal fun oneCopyDoes(player: Long, smallest: Long): Boolean = player > 0 && smallest > 0 && player <= smallest + smallest / 2

        /**
         * The songs the player streams itself out of the queue ([queue]: the playing item, then the ones after it in play
         * order): the one playing and the very next, which it loads ahead of its turn (#845). Their scans read its copy.
         */
        internal fun playersOwn(queue: List<String?>, playing: String?): Set<String> {
            if (playing == null || queue.firstOrNull() != playing) return setOfNotNull(playing)
            return setOfNotNull(playing, queue.getOrNull(1))
        }

        /**
         * Which of the songs up next get their whole-song scan: on screen, the playing one and those coming ([ahead]); out
         * of sight, only the very next song, whose volume is what's about to be heard (the rest wait until it's their
         * turn, and may never come: A16, 1.8.2: four songs scanned at once took a core and a half for a minute). The
         * playing song itself is only worth scanning out of sight for what reads it as it plays ([readsPlaying]: Crossfade
         * its ending, the waveform bar its outline).
         */
        internal fun worthScanning(comingUp: List<String>, playing: String?, onScreen: Boolean, readsPlaying: Boolean, ahead: Int): List<String> {
            val coming = comingUp.filter { it != playing }.take(if (onScreen) ahead else 1)
            return if (playing != null && (onScreen || readsPlaying)) listOf(playing) + coming else coming
        }

        /** Whether this phone's scans make way for the listener's touches: few cores, little memory or Performance mode. */
        @Volatile var slowPhone: () -> Boolean = { false }
        @Volatile private var touchDown = false
        @Volatile private var touchedAt = -TOUCH_QUIET_MS
        /** Scans the song's end is waiting for (Crossfade near the end of a song): no scan steps aside meanwhile. */
        private val urgentScans = java.util.concurrent.atomic.AtomicInteger()

        /** Every touch on Prism's screen (MainActivity.dispatchTouchEvent): a volatile write or two, nothing more. */
        fun touched(action: Int) {
            touchedAt = android.os.SystemClock.uptimeMillis()
            when (action) {
                android.view.MotionEvent.ACTION_DOWN -> touchDown = true
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> touchDown = false
            }
        }

        /**
         * A scan waits while a finger is on the screen and for [TOUCH_QUIET_MS] after the last touch (a fling goes on
         * after the finger's lifted), on slow phones only, and never while a song's end is waiting for a scan.
         */
        internal fun stepsAside(slow: () -> Boolean, down: Boolean, sinceTouchMs: Long, urgent: Int): Boolean =
            (down || sinceTouchMs < TOUCH_QUIET_MS) && urgent == 0 && slow()

        /** Cores, memory and Performance mode, as [slowPhone] reads them. */
        internal fun isSlowPhone(cores: Int, mayBeSlow: Boolean, performanceMode: Boolean) = cores <= 4 || mayBeSlow || performanceMode

        /** [block] is a scan a song's end waits for: other scans stop stepping aside for touches until it's done. */
        internal suspend fun <T> urgently(block: suspend () -> T): T {
            urgentScans.incrementAndGet()
            try { return block() } finally { urgentScans.decrementAndGet() }
        }

        private const val TOUCH_QUIET_MS = 2_000L
        /** A minute at most per step: a scan still finishes while someone scrolls on and on. */
        private const val MAX_TOUCH_WAIT_MS = 60_000

        private const val EASE_AFTER_UNDERRUN_MS = 4_000L
        /** At most this long per step, so a scan still finishes on a phone that keeps running dry. */
        private const val MAX_EASE_MS = 4_000
        /** How long a song whose scan failed isn't scanned again. */
        private const val FAILED_FOR_MS = 10 * 60_000L
        /** Fork guard (Prism caps decoding, not the download): don't fetch huge streams just to scan them. */
        private const val MAX_SCAN_DOWNLOAD_BYTES = 24_000_000L
        /** Longer than this (a DJ set, an hour-long mix) isn't measured past this point. */
        private const val MAX_SECONDS = 15 * 60
        /**
         * The scan hears the song in mono (left and right averaged), which reads about 3 dB quieter than both channels
         * counted apart, as LUFS does (exactly 3 dB for a centred sound, more for a wide one).
         */
        private const val MONO_TO_STEREO_DB = 3.0f

        /**
         * Integrated loudness after ITU-R BS.1770 / EBU R128 (what Spotify and YouTube normalize by): the signal
         * K-weighted (a high shelf ~+4 dB above 1.7 kHz, a high-pass at 38 Hz), its power taken over 400 ms blocks every
         * 100 ms, and averaged over the blocks above -70 LUFS and no more than 10 LU below their mean (so silence and
         * quiet passages don't drag it down). For one channel; null for silence or under half a second.
         */
        fun integratedLoudness(pcm: FloatArray, rate: Int, count: Int = pcm.size): Float? =
            LoudnessStream(rate).apply { add(pcm, count) }.finish()

        /** [integratedLoudness] from mono PCM given in pieces, without holding the whole song. */
        internal class LoudnessStream(private val rate: Int) {
            private val block = (0.4 * rate).toInt()
            private val hop = (0.1 * rate).toInt().coerceAtLeast(1)
            // K-weighting: two biquads, worked out for this sample rate.
            private val shelf = if (rate > 0) biquadHighShelf(rate, 1681.974450955533, 3.999843853973347, 0.7071752369554196) else DoubleArray(5)
            private val pass = if (rate > 0) biquadHighPass(rate, 38.13547087602444, 0.5003270373238773) else DoubleArray(5)
            // The running sum over the last block only (a whole song's of it was 21 MB, once per scan; #373's log).
            private val sums = DoubleArray(max(1, block + 1))
            private var powers = DoubleArray(1024)
            private var blocks = 0
            private var nextEnd = block
            private var done = 0
            private var sum = 0.0
            private var s1 = 0.0; private var s2 = 0.0; private var p1 = 0.0; private var p2 = 0.0

            fun add(pcm: FloatArray, length: Int = pcm.size) {
                if (rate <= 0 || block <= 0) return
                val ring = block + 1
                for (i in 0 until length) {
                    // Direct form II transposed, one stage into the next.
                    val x = pcm[i].toDouble()
                    val y1 = shelf[0] * x + s1
                    s1 = shelf[1] * x - shelf[3] * y1 + s2
                    s2 = shelf[2] * x - shelf[4] * y1
                    val y2 = pass[0] * y1 + p1
                    p1 = pass[1] * y1 - pass[3] * y2 + p2
                    p2 = pass[2] * y1 - pass[4] * y2
                    sum += y2 * y2
                    done++
                    sums[done % ring] = sum
                    if (done == nextEnd) {
                        if (blocks == powers.size) powers = powers.copyOf(powers.size * 2)
                        powers[blocks++] = (sum - sums[(done - block) % ring]) / block
                        nextEnd += hop
                    }
                }
            }

            fun finish(): Float? {
                if (rate <= 0 || done < block + hop) return null
                fun lufs(power: Double) = -0.691 + 10 * kotlin.math.log10(power)
                var loudSum = 0.0; var loudCount = 0
                for (b in 0 until blocks) if (powers[b] > 0 && lufs(powers[b]) > -70) { loudSum += powers[b]; loudCount++ }
                if (loudCount == 0) return null
                val relative = lufs(loudSum / loudCount) - 10
                var gatedSum = 0.0; var gatedCount = 0
                for (b in 0 until blocks) if (powers[b] > 0 && lufs(powers[b]) > -70 && lufs(powers[b]) > relative) { gatedSum += powers[b]; gatedCount++ }
                return lufs(if (gatedCount > 0) gatedSum / gatedCount else loudSum / loudCount).toFloat()
            }
        }

        /** [b0, b1, b2, a1, a2] (a0 = 1) for a high shelf (RBJ's cookbook, as BS.1770's stage 1 at any sample rate). */
        private fun biquadHighShelf(rate: Int, fc: Double, gainDb: Double, q: Double): DoubleArray {
            val a = Math.pow(10.0, gainDb / 40)
            val w = 2 * Math.PI * fc / rate
            val cw = kotlin.math.cos(w)
            val alpha = kotlin.math.sin(w) / (2 * q)
            val sa = 2 * kotlin.math.sqrt(a) * alpha
            val b0 = a * ((a + 1) + (a - 1) * cw + sa)
            val b1 = -2 * a * ((a - 1) + (a + 1) * cw)
            val b2 = a * ((a + 1) + (a - 1) * cw - sa)
            val a0 = (a + 1) - (a - 1) * cw + sa
            val a1 = 2 * ((a - 1) - (a + 1) * cw)
            val a2 = (a + 1) - (a - 1) * cw - sa
            return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        /** [b0, b1, b2, a1, a2] (a0 = 1) for a high-pass (BS.1770's stage 2, the "RLB" curve). */
        private fun biquadHighPass(rate: Int, fc: Double, q: Double): DoubleArray {
            val w = 2 * Math.PI * fc / rate
            val cw = kotlin.math.cos(w)
            val alpha = kotlin.math.sin(w) / (2 * q)
            val a0 = 1 + alpha
            return doubleArrayOf((1 + cw) / 2 / a0, -(1 + cw) / a0, (1 + cw) / 2 / a0, -2 * cw / a0, (1 - alpha) / a0)
        }
    }
}
