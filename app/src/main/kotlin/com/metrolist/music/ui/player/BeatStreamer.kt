package com.metrolist.music.ui.player

import android.os.SystemClock
import timber.log.Timber
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Streams the [CoverBassPulse] detector outputs to a Linux forwarder ("beatbridge") over
 * Wi-Fi UDP, one packet per FFT capture (~20 Hz as captures arrive).
 *
 * This is a pure relay: it adds no detection of its own. [sendCapture] is called from
 * `CoverBassPulse.onFft` with the exact values the cover pulse and wallpaper snare strobe
 * already computed from the same capture, so the far end sees identical numbers and timing.
 *
 * Packet layout (24 bytes, little-endian) — the contract with beatbridge / the ESP agent:
 * ```
 * offset 0   u16  magic 0x4D42 ("MB")
 * offset 2   u16  flags (bit 0: stillCapturing)
 * offset 4   u32  seq (capture counter; gaps = dropped packets)
 * offset 8   f32 bass   CoverBassPulse.smoothedBass  0..1
 * offset 12  f32 kick   CoverBassPulse.kickEnv       0..1
 * offset 16  f32 onset  CoverBassPulse.onsetEnv      0..1 (1 on kick crossing, ~200ms decay)
 * offset 20  f32 snare  CoverBassPulse.snareEnv      0..1 (1 on snare hit, ~200ms decay)
 * ```
 */
object BeatStreamer {
    private const val TAG = "BeatStreamer"
    const val MAGIC: Int = 0x4D42
    const val PACKET_SIZE = 24
    const val DEFAULT_PORT = 9876

    // Give up only after this many consecutive failures spanning at least this long —
    // a Wi-Fi roam produces a burst of ENETUNREACH well inside one second.
    private const val FAILURE_GIVEUP_COUNT = 10
    private const val FAILURE_GIVEUP_WINDOW_MS = 5_000L

    @Volatile
    var enabled: Boolean = false

    @Volatile
    var host: String? = null

    @Volatile
    var port: Int = DEFAULT_PORT

    @Volatile
    private var socket: DatagramSocket? = null

    // Resolved once per configure() call: doing InetAddress.getByName on the capture thread
    // per packet would pay a cached-DNS lookup (~ms, worse on a miss) 20x/sec for nothing.
    @Volatile
    private var targetAddress: InetAddress? = null

    // Transient network loss (Wi-Fi roam, AP switch) fails sends with ENETUNREACH for a
    // second or two; that must not kill streaming. Give up only after sustained failure:
    // failureCount consecutive failures spanning at least FAILURE_GIVEUP_WINDOW_MS, and any
    // success resets the count. Reconfiguration (host/port change or toggle cycle) re-arms.
    @Volatile
    private var failureCount = 0

    @Volatile
    private var firstFailureMs = 0L

    @Volatile
    private var dead = false

    // The Visualizer callback runs on the MAIN thread (Handler on the creating Looper), and
    // Android throws NetworkOnMainThreadException for any socket send there — a UDP send is
    // microseconds of work but still forbidden. So the capture thread only serializes the
    // packet and hands it to a single background sender thread through a bounded queue:
    // offer() never blocks, and a full queue drops the oldest-style (new) packet rather than
    // stalling the audio callback or building a stale backlog.
    private data class PendingPacket(
        val bytes: ByteArray,
        val address: InetAddress,
        val port: Int,
    )

    private val pending = java.util.concurrent.ArrayBlockingQueue<PendingPacket>(32)

    @Volatile
    private var senderThread: Thread? = null

    private val buffer = ByteArray(PACKET_SIZE)
    private val byteBuffer = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
    private var seq = 0u

    private fun ensureSenderThread() {
        if (senderThread?.isAlive == true) return
        synchronized(this) {
            if (senderThread?.isAlive == true) return
            senderThread =
                Thread(
                    {
                        while (enabled || pending.isNotEmpty()) {
                            val packet =
                                try {
                                    pending.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                                } catch (_: InterruptedException) {
                                    return@Thread
                                }
                            try {
                                val sock = socket ?: DatagramSocket().also { socket = it }
                                sock.send(DatagramPacket(packet.bytes, PACKET_SIZE, packet.address, packet.port))
                                if (failureCount > 0) {
                                    failureCount = 0
                                    firstFailureMs = 0L
                                }
                            } catch (t: Throwable) {
                                val now = SystemClock.elapsedRealtime()
                                if (failureCount == 0) firstFailureMs = now
                                failureCount++
                                if (failureCount == 1) {
                                    Timber.tag(TAG).w(t, "Beat stream send failed: ${t.message}")
                                }
                                if (failureCount >= FAILURE_GIVEUP_COUNT &&
                                    now - firstFailureMs >= FAILURE_GIVEUP_WINDOW_MS
                                ) {
                                    Timber.tag(TAG).w("Beat stream disabled after sustained send failures")
                                    dead = true
                                    pending.clear()
                                    closeSocket()
                                }
                            }
                        }
                    },
                    "beat-stream-sender",
                ).apply { isDaemon = true; start() }
        }
    }

    /** Applies the current preference values. Call on any settings change. */
    @Synchronized
    fun configure(enabled: Boolean, host: String?, port: Int) {
        this.enabled = enabled
        this.host = host?.trim()?.takeIf { it.isNotEmpty() }
        this.port = port.coerceIn(1, 65535)
        failureCount = 0
        firstFailureMs = 0L
        dead = false
        // Resolve off the capture thread (configure runs on the service collector). A bad
        // hostname resolves to null here and simply never sends — log once, no crash.
        targetAddress =
            this.host?.let {
                runCatching { InetAddress.getByName(it) }
                    .onFailure { t -> Timber.tag(TAG).w(t, "Beat stream host unresolved: $it") }
                    .getOrNull()
            }
        if (!enabled || this.host == null) {
            closeSocket()
        }
    }

    /**
     * Hands one capture's detector outputs to the background sender. Called on the Visualizer
     * callback thread (main thread — see [pending] note), so it must stay cheap: serialize into
     * a fresh packet and offer it to the bounded queue without ever blocking. No-ops immediately
     * when disabled or dead.
     */
    fun sendCapture(
        bass: Float,
        kick: Float,
        onset: Float,
        snare: Float,
        stillCapturing: Boolean,
    ) {
        if (!enabled || dead) return
        val address = targetAddress ?: return
        try {
            byteBuffer.clear()
            byteBuffer.putShort(MAGIC.toShort())
            byteBuffer.putShort(if (stillCapturing) 1 else 0)
            byteBuffer.putInt(seq.toInt())
            // Clamp defensively: detectors already bound to 0..1, but a NaN slip would poison
            // every downstream float renderer. coerceIn maps NaN to NaN, so guard explicitly.
            byteBuffer.putFloat(clamp01(bass))
            byteBuffer.putFloat(clamp01(kick))
            byteBuffer.putFloat(clamp01(onset))
            byteBuffer.putFloat(clamp01(snare))
            seq++
            ensureSenderThread()
            // Copy: the shared buffer is reused next capture while the sender reads async.
            pending.offer(PendingPacket(buffer.copyOf(), address, port))
        } catch (t: Throwable) {
            // Serialization itself should never fail; treat like a send failure ladder anyway.
            val now = SystemClock.elapsedRealtime()
            if (failureCount == 0) firstFailureMs = now
            failureCount++
            if (failureCount == 1) {
                Timber.tag(TAG).w(t, "Beat stream enqueue failed: ${t.message}")
            }
            if (failureCount >= FAILURE_GIVEUP_COUNT && now - firstFailureMs >= FAILURE_GIVEUP_WINDOW_MS) {
                Timber.tag(TAG).w("Beat stream disabled after sustained failures")
                dead = true
                closeSocket()
            }
        }
    }

    @Synchronized
    private fun closeSocket() {
        runCatching { socket?.close() }
        socket = null
    }

    private fun clamp01(v: Float): Float = if (v.isNaN()) 0f else v.coerceIn(0f, 1f)
}
