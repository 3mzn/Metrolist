/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import com.metrolist.music.db.daos.MixTransitionDao
import com.metrolist.music.db.entities.MixTransitionEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The listener's own transitions (1.8.8, Mix it yourself; plan-mix.md §4.2), kept in the database's `mix_transitions`
 * table by playlist. The crossfade engine asks [cached] on its loop: it answers from memory, for the playlist the
 * queue is playing, which it keeps read from the table (one query a playlist, followed as rows change). Nothing is
 * read for a playlist nobody asks about. Rows neither changed nor played for a year go ([prune]).
 * (Prism's backup-file export/restore parts are dropped: the fork's backup already carries the database.)
 */
class TransitionStore(
    private val dao: MixTransitionDao,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Loaded(val playlistId: String, val rows: Map<Pair<String, String>, MixTransitionEntity>)

    @Volatile private var loaded: Loaded? = null
    @Volatile private var following: String? = null
    private var job: Job? = null

    /**
     * The transition saved for [from] into [to] in [playlistId], from memory (any thread, no database read): null when
     * there is none, or while that playlist is still being read (asked for the first time, it starts being read).
     */
    fun cached(playlistId: String, from: String, to: String): Transition? {
        val l = loaded
        if (l == null || l.playlistId != playlistId) { follow(playlistId); return null }
        return l.rows[from to to]?.toTransition()
    }

    /** Keeps [playlistId]'s rows in memory (the queue's playlist), and no other's. */
    @Synchronized
    fun follow(playlistId: String) {
        if (following == playlistId) return
        following = playlistId
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            dao.observe(playlistId).collect { rows ->
                loaded = Loaded(playlistId, rows.associateBy { it.fromId to it.toId })
            }
        }
    }

    /** A playlist's saved pairs (from, to), for the marks between its rows: one query, followed as rows change. */
    fun pairs(playlistId: String): Flow<Set<Pair<String, String>>> =
        dao.observe(playlistId).map { rows -> rows.mapTo(HashSet()) { it.fromId to it.toId } }

    suspend fun get(playlistId: String, from: String, to: String): Transition? = dao.get(playlistId, from, to)?.toTransition()

    /**
     * The listener's changes, one at a time in the order they were asked for: a save reads the row and writes it
     * again, so a Reset between the two would otherwise be undone by the save's write.
     */
    private val writes = Mutex()

    suspend fun save(playlistId: String, from: String, to: String, t: Transition) = writes.withLock {
        val old = dao.get(playlistId, from, to)
        dao.upsert(MixTransitionEntity(playlistId, from, to, t.outMs, t.inMs, t.lengthMs, t.style.key, t.snap, now(), old?.usedAt ?: 0))
    }

    /** Back to automatic: the row goes. */
    suspend fun reset(playlistId: String, from: String, to: String) = writes.withLock { dao.delete(playlistId, from, to) }

    /** The playlist was deleted ([ids]: the ids it is known by, its YouTube "VL" one and the queue's): its rows go. */
    suspend fun forgetPlaylist(vararg ids: String) {
        val all = ids.flatMap { listOf(it, it.removePrefix("VL")) }.distinct()
        if (all.isNotEmpty()) writes.withLock { all.forEach { dao.deletePlaylist(it) } }
    }

    /** [from] ran into [to] by its saved transition: it is in use (the yearly prune leaves it). */
    fun used(playlistId: String, from: String, to: String) {
        scope.launch(Dispatchers.IO) { runCatching { dao.touchUsed(playlistId, from, to, now()) } }
    }

    /** Rows neither changed nor played for [UNUSED_FOR_MS]: how many went. */
    suspend fun prune(): Int = dao.pruneBefore(now() - UNUSED_FOR_MS)

    companion object {
        /** A year. */
        const val UNUSED_FOR_MS = 365L * 24 * 60 * 60 * 1000

        fun MixTransitionEntity.toTransition() = Transition(outMs, inMs, lengthMs, TransitionStyle.of(style), snap)
    }
}
