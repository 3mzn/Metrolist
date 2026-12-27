/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import android.content.Context
import android.os.PowerManager
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.metrolist.music.db.MusicDatabase
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * DJ mode's head start: once a day, on Wi-Fi while the phone charges, the songs the listener plays most and likes get
 * their quick scan ([MixTempo.quickScan]), so a DJ set of their own music starts in key order rather than reading as it
 * goes. Up to [MAX_SONGS] a run, for at most [MAX_MINUTES]; already scanned songs cost nothing.
 *
 * Only while the phone is left alone: it stops (to try again later) as soon as the screen comes on.
 * (Fork deviation: no playing check — the worker has no player; screen-off + charging constraints gate it instead.)
 */
@HiltWorker
class DjPrescanWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val database: MusicDatabase,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val power = applicationContext.getSystemService(PowerManager::class.java)
        fun idle() = mayRun(screenOn = power?.isInteractive != false, playing = false)
        if (!idle()) return Result.retry()
        val since = LocalDateTime.now().minusDays(90)
        // Scan pacing on a slow phone (the service sets the same where it runs; on screen here means the screen is on).
        val lowRam =
            (applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
        MixTempo.slowPhone = {
            MixTempo.isSlowPhone(Runtime.getRuntime().availableProcessors(), lowRam, false)
        }
        val mixTempoScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val mixTempo = MixTempo(applicationContext, database.mixAnalysisDao, mixTempoScope, mixStreamsFor(applicationContext))
        val ids = (database.mostPlayedSongs(since, MAX_SONGS).first().map { it.id } +
            database.likedSongsByCreateDateDesc(MAX_SONGS, 0).map { it.id })
            .distinct()
            .filter { !it.startsWith("file:") && !it.startsWith("/") && !mixTempo.keyed(it) }
            .take(MAX_SONGS)
        if (ids.isEmpty()) {
            mixTempoScope.coroutineContext.cancelChildren()
            return Result.success()
        }
        val started = System.currentTimeMillis()
        var done = 0
        var interrupted = false
        try {
            withTimeoutOrNull(MAX_MINUTES * 60_000L) {
                for (id in ids) {
                    if (!idle()) { interrupted = true; break }
                    if (mixTempo.quickScan(id, network = true, priority = android.os.Process.THREAD_PRIORITY_LOWEST, scheduled = true) == MixTempo.QuickResult.KEYED) done++
                }
            }
        } finally {
            mixTempoScope.coroutineContext.cancelChildren()
        }
        Timber.tag("MixDj").i("pre-scanned $done of ${ids.size} songs in ${(System.currentTimeMillis() - started) / 1000} s" + if (interrupted) " (the phone's in use: later)" else "")
        return if (interrupted) Result.retry() else Result.success()
    }

    companion object {
        private const val MAX_SONGS = 200
        private const val MAX_MINUTES = 20

        /** Only while nobody's using the phone: the screen off and nothing playing. */
        internal fun mayRun(screenOn: Boolean, playing: Boolean) = !screenOn && !playing

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<DjPrescanWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresCharging(true)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("dj_prescan", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
