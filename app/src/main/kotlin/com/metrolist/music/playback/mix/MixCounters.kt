/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Blend outcome counters for device soak measurement (Phase 1b+). Prism keeps only log
 * lines and the latest refusal; these counts are the fork-side addition so soak results
 * can be read from one log line instead of reconstructed from the log.
 */
object MixCounters {
    private val started = AtomicInteger()
    private val completed = AtomicInteger()
    private val postponed = AtomicInteger()
    private val abandoned = ConcurrentHashMap<String, AtomicInteger>()
    private val scansCompleted = AtomicInteger()
    private val scansFailed = AtomicInteger()

    fun blendStarted() {
        started.incrementAndGet()
    }

    fun blendCompleted() {
        completed.incrementAndGet()
    }

    fun blendPostponed() {
        postponed.incrementAndGet()
    }

    fun blendAbandoned(why: MixWhy) {
        abandoned.computeIfAbsent(why.name) { AtomicInteger() }.incrementAndGet()
    }

    fun scanCompleted() {
        scansCompleted.incrementAndGet()
    }

    fun scanFailed() {
        scansFailed.incrementAndGet()
    }

    fun snapshot(): String {
        val abandonedText = abandoned.entries.sortedBy { it.key }
            .joinToString(", ") { "${it.key}=${it.value.get()}" }
        return "mix blends: started=${started.get()} completed=${completed.get()} " +
            "postponed=${postponed.get()} abandoned={${abandonedText}} scans: ok=${scansCompleted.get()} failed=${scansFailed.get()}"
    }
}
