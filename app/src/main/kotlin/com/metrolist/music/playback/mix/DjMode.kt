/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * DJ mode's state (switched on in the queue, or by "Play as a DJ set"): while it's on, the playback service scans the
 * songs ahead for their key and tempo and puts them in an order that blends ([DjSequencer]), with Crossfade and beat
 * matching on. It's for the queue it was turned on in: a new queue starts with it off.
 */
class DjMode {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    @Volatile var onNow = false
        private set

    /** How the songs ahead are getting on (null while off). */
    private val _progress = MutableStateFlow<DjProgress?>(null)
    val progress: StateFlow<DjProgress?> = _progress

    /** Bumped as songs' keys and tempos come in (the queue's badges show them). */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision

    /** Bumped to look at the songs ahead again (after mobile data was allowed for it). */
    private val _rescan = MutableStateFlow(0)
    val rescan: StateFlow<Int> = _rescan

    fun setOn(v: Boolean) {
        onNow = v
        _on.value = v
        if (!v) _progress.value = null
    }

    /**
     * Mobile data allowed for its scans from the queue's "Use mobile data", until Prism closes. The setting ("Measure
     * songs on mobile data") isn't changed by it.
     */
    @Volatile var dataAllowed = false
        private set

    /** Looks at the songs ahead again; [allowData]: mobile data was just allowed for it. */
    fun rescan(allowData: Boolean = false) {
        if (allowData) dataAllowed = true
        _rescan.update { it + 1 }
    }

    /** Bumped when Shuffle is pressed with DJ mode on (#374): the playback service deals a new DJ set. */
    private val _newSets = MutableStateFlow(0)
    val newSets: StateFlow<Int> = _newSets

    /** A new DJ set: another song next, the rest in the order that follows on from it. */
    fun newSet() = _newSets.update { it + 1 }

    internal fun setProgress(p: DjProgress?) { _progress.value = p }
    internal fun bump() = _revision.update { it + 1 }
}

/**
 * The songs DJ mode is looking at: [looked] of [all] done, [keyed] with a key and tempo read, [needNetwork] left
 * because they'd have to be downloaded and that isn't allowed now (mobile data).
 */
data class DjProgress(val looked: Int, val all: Int, val keyed: Int, val needNetwork: Int = 0)

/** How the Crossfade settings read while DJ mode is on. Pure, so each case is a plain unit test ([DjBlendTest]). */
object DjBlend {
    /**
     * Whether blends work out their own length ([MixEngine.autoLengthMs]): as the listener set it, and in DJ mode
     * unless they set a fixed length (#502: Crossfade on, not Automatic). With Crossfade off DJ mode blends anyway, at
     * the automatic length (the length stored for Off isn't one they chose to hear).
     */
    fun automatic(mixOn: Boolean, mixAuto: Boolean, dj: Boolean): Boolean = if (dj) mixAuto || !mixOn else mixAuto

    /**
     * Whether DJ mode's keys may stretch or cut a blend's length ([MixEngine]'s harmonic): only a length worked out
     * ([automatic]); a fixed one is the listener's (#502).
     */
    fun keysSetLength(dj: Boolean, automatic: Boolean): Boolean = dj && automatic
}
