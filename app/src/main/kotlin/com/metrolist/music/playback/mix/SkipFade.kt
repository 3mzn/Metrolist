/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

/**
 * Stub until the Phase 5a SkipFade port: the engine holds this type but the fork passes
 * null for now, so none of these members ever run. Replaced by the real SkipFade then.
 */
class SkipFade {
    var wake: (() -> Unit)? = null
    var mixHeard: (() -> Boolean)? = null
    var dropMix: (() -> Unit)? = null

    val active: Boolean = false

    fun tick(): Long = 0L

    fun release() {}

    fun stop(why: String) {}
}
