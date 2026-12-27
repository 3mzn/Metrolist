/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What Mix knows about a song's rhythm and edges, all in ms from the song's start.
 *
 * @property bpm tempo, as heard (an octave can be off: 85 for a 170 BPM song); Mix compares tempos octave-free.
 * @property confidence how clearly the beat stood out (a z-score of the tempo's autocorrelation peak); ambient
 *   songs and spoken intros score low, and Mix then blends without lining beats up.
 * @property firstSoundMs where the music starts (leading silence ends).
 * @property lastSoundMs where the music ends (trailing silence or a fade-out's tail begins).
 * @property firstBeatMs the first beat at or after [firstSoundMs].
 * @property outroBeatMs a beat close to [lastSoundMs]; the song's last bars lie on `outroBeatMs + k × periodMs`.
 * @property fadeOutMs how long the song takes to die away before [lastSoundMs] (its fade-out, or a quiet last
 *   passage), up to 20 s; about 0 for a song that ends on a hit. -1 when measured before this was.
 * @property quietIntroMs how long after [firstSoundMs] the song stays quiet before it comes up to full level, up to
 *   20 s; about 0 for one that starts at full tilt. -1 when measured before this was.
 */
data class Tempo(
    val bpm: Double,
    val confidence: Double,
    val firstSoundMs: Long,
    val lastSoundMs: Long,
    val firstBeatMs: Long,
    val outroBeatMs: Long,
    val fadeOutMs: Long = -1,
    val quietIntroMs: Long = -1,
) {
    val periodMs: Double get() = 60_000.0 / bpm
    /** Clear enough to line beats up on. */
    val steady: Boolean get() = confidence >= MIN_CONFIDENCE

    fun encode() = "$VERSION|$bpm|$confidence|$firstSoundMs|$lastSoundMs|$firstBeatMs|$outroBeatMs|$fadeOutMs|$quietIntroMs"

    /** Measured before the song's fade-out and intro were (Mix's Auto length measures it again). */
    val edgesUnknown: Boolean get() = fadeOutMs < 0 || quietIntroMs < 0

    companion object {
        const val MIN_CONFIDENCE = 3.0
        /** Bumped when [analyze] changes, so songs measured the old way are measured again. */
        private const val VERSION = 3

        /** Version 2 (no fade-out or intro measured) still reads; [MixTempo.measure] scans those songs again. */
        fun decode(s: String): Tempo? = runCatching {
            val p = s.split('|')
            when (p[0].toInt()) {
                VERSION -> Tempo(p[1].toDouble(), p[2].toDouble(), p[3].toLong(), p[4].toLong(), p[5].toLong(), p[6].toLong(), p[7].toLong(), p[8].toLong())
                2 -> Tempo(p[1].toDouble(), p[2].toDouble(), p[3].toLong(), p[4].toLong(), p[5].toLong(), p[6].toLong())
                else -> null
            }
        }.getOrNull()

        /** Whether a stored reading is from before [VERSION] 3. */
        fun isOld(s: String) = s.startsWith("2|")

        /**
         * Reads tempo and edges from a song's band energies ([VideoSync.bandFeatures]: log energy per band, one frame
         * every [frameMs]). Onsets are rises in band energy; the tempo is the autocorrelation lag (60–200 BPM) that
         * stands out most, weighted toward 120 BPM so a song's half or double time isn't picked over it; beats are
         * placed by sliding that period over the onsets near each end of the song. [offsetMs] is added to every time
         * read: a frame's energy is its whole window's, so half a window puts each frame at its window's middle.
         */
        fun analyze(bands: Array<FloatArray>, frameMs: Double, offsetMs: Double = 0.0): Tempo? {
            val frames = bands.firstOrNull()?.size ?: return null
            if (frames < 3000 / frameMs) return null
            val fps = 1000.0 / frameMs

            // Loudness per frame (all bands together), for the music's start and end.
            val loud = FloatArray(frames) { t ->
                var m = Float.NEGATIVE_INFINITY
                for (b in bands) m = max(m, b[t])
                var s = 0.0
                for (b in bands) s += exp((b[t] - m).toDouble())
                (m + ln(s)).toFloat()
            }
            val sorted = loud.sortedArray()
            val peak = sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.lastIndex)]
            val floor = peak - SILENCE_BELOW_PEAK
            val smooth = 5
            fun audible(t: Int): Boolean {
                var n = 0
                for (i in t until min(frames, t + smooth)) if (loud[i] > floor) n++
                return n >= smooth - 1
            }
            val first = (0 until frames).firstOrNull(::audible) ?: return null
            val last = (frames - 1 downTo 0).firstOrNull(::audible) ?: return null
            if (last - first < 10 * fps) return null

            // Onset strength: summed rises in band energy, minus its local average, kept positive.
            val flux = FloatArray(frames)
            for (t in 1 until frames) {
                var s = 0f
                for (b in bands) { val d = b[t] - b[t - 1]; if (d > 0) s += d }
                flux[t] = s
            }
            val half = (0.2 * fps).toInt().coerceAtLeast(1)
            val pre = DoubleArray(frames + 1).also { for (i in 0 until frames) it[i + 1] = it[i] + flux[i] }
            val od = FloatArray(frames) { t ->
                val lo = max(0, t - half); val hi = min(frames, t + half + 1)
                max(0.0, flux[t] - (pre[hi] - pre[lo]) / (hi - lo)).toFloat()
            }

            // Tempo: autocorrelation over the music (up to two minutes of it, from its middle).
            val span = min(last - first, (120 * fps).toInt())
            val from = first + ((last - first) - span) / 2
            val to = from + span
            val lagMin = (fps * 60 / 200).toInt()
            val lagMax = (fps * 60 / 60).toInt() + 1
            // Autocorrelation out to four beats of the slowest tempo, so every candidate gets its multiples' support.
            val acfMax = lagMax * 4
            if (to - from <= acfMax * 2) return null
            val acf = DoubleArray(acfMax + 1)
            for (lag in lagMin..acfMax) {
                var s = 0.0
                for (t in from until to - lag) s += od[t].toDouble() * od[t + lag]
                acf[lag] = s / (to - from - lag)
            }
            fun weighted(lag: Int): Double {
                val bpm = 60 * fps / lag
                val prior = exp(-0.5 * sq(ln(bpm / 120.0) / ln(2.0) / 0.9))
                // A beat also lines up with itself two and four beats on (a bar), which a 3:2 or 4:3 cousin of
                // the tempo (a triplet feel, a syncopated hook) doesn't: those multiples back the true period.
                return (acf[lag] + 0.5 * acf[2 * lag] + 0.25 * acf[4 * lag]) * prior
            }
            val scores = (lagMin..lagMax).map { weighted(it) }
            val bestIdx = scores.indices.maxBy { scores[it] }
            val best = lagMin + bestIdx
            val mean = scores.average()
            val sd = sqrt(scores.sumOf { sq(it - mean) } / scores.size).takeIf { it > 1e-12 } ?: return null
            val confidence = (scores[bestIdx] - mean) / sd
            // Sub-frame period from a parabola through the peak and its neighbours.
            var lag = if (best in lagMin + 1 until lagMax) {
                val a = acf[best - 1]; val b = acf[best]; val c = acf[best + 1]
                val d = a - 2 * b + c
                best + (if (d < 0) (0.5 * (a - c) / d).coerceIn(-0.5, 0.5) else 0.0)
            } else best.toDouble()

            /** Onset strength landing on a comb of beats [period] apart, starting at [start], up to frame [b]. */
            fun comb(start: Double, b: Int, period: Double): Double {
                var s = 0.0
                var t = start
                while (t < b - 1) { s += interp(od, t); t += period }
                return s
            }

            /** The first beat in [a, b) of the comb that lands on the most onset strength. */
            fun phase(a: Int, b: Int, period: Double = lag): Double {
                var bestPhase = 0.0; var bestScore = -1.0
                var ph = 0.0
                while (ph < period) {
                    val s = comb(a + ph, b, period)
                    if (s > bestScore) { bestScore = s; bestPhase = ph }
                    ph += 0.5
                }
                return a + bestPhase
            }

            // Fast tempos are often a song's eighth notes (kick on the beat, hi-hat between). If every other "beat"
            // is clearly stronger, the song is at half that tempo and the strong ones are its beats; otherwise
            // (drum & bass: kick and snare both hit hard) the fast tempo stands. Only above 152: a rock song at
            // 145–150 (Mr. Brightside, 148) has a kick on 1 and 3 louder than its snare on 2 and 4, and was halved
            // to 74; the ballads this is for read 158–184 here (Hello, Ain't No Sunshine, Creep).
            if (60 * fps / lag > HALVE_ABOVE_BPM && 60 * fps / (2 * lag) >= 70) {
                val strong = phase(from, to, 2 * lag)
                val a = comb(strong, to, 2 * lag)
                val b = comb(strong + lag, to, 2 * lag)
                if (a > 1.25 * b) lag *= 2
            }
            // Fine tempo: the autocorrelation's peak is good to about a frame; a beat comb laid over the whole
            // stretch drifts off the onsets with even a tiny error, so the period whose best comb scores highest
            // is the exact one. (A 1% error is a beat's worth of drift over a minute, and a blend leans on the
            // ending song's beats being where its last bars put them.)
            run {
                var bestP = lag; var bestS = -1.0
                var p = lag * 0.985
                while (p <= lag * 1.015) {
                    var ph = 0.0
                    while (ph < p) {
                        val s = comb(from + ph, to, p)
                        if (s > bestS) { bestS = s; bestP = p }
                        ph += 1.0
                    }
                    p += lag * 0.0005
                }
                lag = bestP
            }
            val bpm = 60 * fps / lag

            val window = (20 * fps).toInt()
            val introAnchor = phase(first, min(last, first + window))
            // First beat at or after the music starts (a hair early still counts: onsets lead the peak slightly).
            var firstBeat = introAnchor
            while (firstBeat - lag >= first - 3) firstBeat -= lag
            while (firstBeat < first - 3) firstBeat += lag
            val outroFrom = max(first, last - window)
            val outroAnchor = phase(outroFrom, last + 1)
            var outroBeat = outroAnchor
            while (outroBeat + lag <= last) outroBeat += lag

            val (fadeOut, quietIntro) = edges(loud, first, last, fps)
            return Tempo(
                bpm = bpm,
                confidence = confidence,
                firstSoundMs = (first * frameMs + offsetMs).toLong(),
                lastSoundMs = (last * frameMs + offsetMs).toLong(),
                firstBeatMs = (firstBeat * frameMs + offsetMs).toLong(),
                outroBeatMs = (outroBeat * frameMs + offsetMs).toLong(),
                fadeOutMs = (fadeOut * frameMs).toLong(),
                quietIntroMs = (quietIntro * frameMs).toLong(),
            )
        }

        /**
         * How the song dies away and comes in, in frames: from where its level (averaged over a second) last stands
         * near the song's typical level to where its music ends, and from where its music starts to where that level
         * is first reached. [loud] is per-frame log power over the music [first]..[last].
         */
        private fun edges(loud: FloatArray, first: Int, last: Int, fps: Double): Pair<Int, Int> {
            // A second's level is its energy averaged (not its log): the quiet gaps between beats would otherwise weigh as
            // much as the beats, and hide a fade until it was nearly over.
            val ref = loud.max()
            val half = (fps / 2).toInt().coerceAtLeast(1)
            val sums = DoubleArray(loud.size + 1).also { for (i in loud.indices) it[i + 1] = it[i] + exp((loud[i] - ref).toDouble()) }
            fun level(t: Int): Double {
                val lo = max(first, t - half); val hi = min(last + 1, t + half + 1)
                return ln(((sums[hi] - sums[lo]) / (hi - lo)).coerceAtLeast(1e-30)) + ref
            }
            // The song's usual level: the median of its seconds.
            val seconds = (first..last step half).map(::level).sorted()
            val typical = seconds[seconds.size / 2]
            val reach = (EDGE_MAX_S * fps).toInt()
            // Back from the end: the last moment the song is still near its usual level begins its fade.
            var fadeFrom = last
            while (fadeFrom > max(first, last - reach) && level(fadeFrom) < typical - FADE_BELOW) fadeFrom--
            // On from the start: the intro is quiet until it first comes near the usual level.
            var fullFrom = first
            while (fullFrom < min(last, first + reach) && level(fullFrom) < typical - INTRO_BELOW) fullFrom++
            return (last - fadeFrom) to (fullFrom - first)
        }

        /** A song's edges are looked for this far in (s): a longer fade or intro counts as this long. */
        private const val EDGE_MAX_S = 20.0
        /** Under the song's typical level by this much (log power: 4.5 dB), its ending is fading. */
        private const val FADE_BELOW = 1.04
        /** Under it by this much (6 dB), its intro is still quiet. */
        private const val INTRO_BELOW = 1.38

        /** Below the song's loud parts by this much (natural log of power: 40 dB), it counts as silence. */
        private const val SILENCE_BELOW_PEAK = 9.2f
        /** A tempo read faster than this may be a song's eighth notes, and is halved when every other beat leads. */
        const val HALVE_ABOVE_BPM = 152.0

        private fun sq(x: Double) = x * x

        private fun interp(x: FloatArray, t: Double): Double {
            val i = floor(t).toInt()
            if (i < 0 || i + 1 >= x.size) return 0.0
            val f = t - i
            return x[i] * (1 - f) + x[i + 1] * f
        }
    }
}
