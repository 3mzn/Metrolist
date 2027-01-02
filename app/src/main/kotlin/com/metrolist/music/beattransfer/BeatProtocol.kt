package com.metrolist.music.beattransfer

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.net.Socket
import java.util.Base64
import java.util.UUID

/**
 * Beat-transfer wire messages (freeze v2, `BEAT_TRANSFER_PHASE3_FREEZE_DRAFT.md` §5).
 * One JSON message per line, discriminator `"t"`. Sealed lines travel as
 * `"e:" + Base64(ciphertext||tag)`. Unknown fields are ignored.
 * Phase 4a implements the handshake + pairing subset; offer/file messages follow in 4b/4c.
 */
@Serializable
sealed class BMsg {
    @Serializable @SerialName("hello")
    data class Hello(
        val name: String,
        val device: String,
        val version: Int = Beat.VERSION,
        val key: String = "",
        val nonce: String = "",
        val tv: Boolean = false,
        val kind: String = "phone",
    ) : BMsg()

    @Serializable @SerialName("challenge")
    data class Challenge(
        val name: String,
        val device: String,
        val nonce: String,
        val key: String = "",
        val tv: Boolean = false,
        val kind: String = "phone",
    ) : BMsg()

    @Serializable @SerialName("auth")
    data class Auth(val mac: String) : BMsg()

    @Serializable @SerialName("auth_ok")
    data class AuthOk(val mac: String) : BMsg()

    @Serializable @SerialName("pair_request")
    data object PairRequest : BMsg()

    @Serializable @SerialName("enter_code")
    data object EnterCode : BMsg()

    @Serializable @SerialName("commit")
    data class Commit(val c: String) : BMsg()

    @Serializable @SerialName("reveal")
    data class Reveal(val n: String) : BMsg()

    @Serializable @SerialName("paired")
    data object Paired : BMsg()

    @Serializable @SerialName("ok")
    data object Ok : BMsg()

    @Serializable @SerialName("denied")
    data class Denied(val reason: String, val unpaired: Boolean = false) : BMsg()

    /** Sealed, right after AuthOk both ways: per-peer discovery key exchange + rotation. */
    @Serializable @SerialName("pair_info")
    data class PairInfo(val discoveryKey: String, val appType: String) : BMsg()

    /** Phase 4b/4c (declared now so schemas freeze early). */
    @Serializable @SerialName("offer")
    data class Offer(
        val offerId: String,
        val song: BeatSong,
        val senderOnline: Boolean,
        val file: BeatFileInfo? = null,
        val expiresInMs: Long = 30_000,
    ) : BMsg()

    @Serializable @SerialName("decide")
    data class Decide(val offerId: String, val decision: String, val code: String? = null) : BMsg()

    @Serializable @SerialName("addr")
    data class Addr(val offerId: String, val addrs: List<String>, val port: Int) : BMsg()

    @Serializable @SerialName("extend")
    data class Extend(val offerId: String, val progress: Long, val total: Long) : BMsg()

    @Serializable @SerialName("extend_ok")
    data class ExtendOk(val offerId: String) : BMsg()

    @Serializable @SerialName("extend_denied")
    data class ExtendDenied(val offerId: String, val code: String) : BMsg()

    @Serializable @SerialName("progress")
    data class Progress(
        val offerId: String,
        val state: String,
        val done: Long? = null,
        val total: Long? = null,
        val code: String? = null,
    ) : BMsg()

    @Serializable @SerialName("manifest")
    data class Manifest(
        val offerId: String,
        val size: Long,
        val sha256: String,
        val mime: String,
        val codec: String,
        val itag: Int? = null,
        val bitrate: Int = 0,
        val sampleRate: Int? = null,
        val effectiveSongId: String = "",
        val artwork: BeatArtwork? = null,
    ) : BMsg()

    @Serializable @SerialName("resume_query")
    data class ResumeQuery(
        val offerId: String,
        val fileSha256: String,
        val offset: Long,
        val prefixSha256: String,
    ) : BMsg()

    @Serializable @SerialName("resume_go")
    data class ResumeGo(val offerId: String, val offset: Long) : BMsg()

    @Serializable @SerialName("restart")
    data class Restart(val offerId: String) : BMsg()

    @Serializable @SerialName("cancel")
    data class Cancel(val offerId: String, val reason: String) : BMsg()

    @Serializable @SerialName("result")
    data class Result(val offerId: String, val outcome: String, val code: String? = null) : BMsg()

    @Serializable @SerialName("nack")
    data class Nack(val messageId: String, val code: String) : BMsg()
}

@Serializable
data class BeatSong(
    val songId: String,
    val identity: String, // YOUTUBE | LOCAL_FILE
    val title: String,
    val durationSec: Int,
    val artists: List<BeatArtist> = emptyList(),
    val album: BeatAlbum? = null,
    val thumbnailUrl: String? = null,
    val explicit: Boolean = false,
    val isVideo: Boolean = false,
    val isEpisode: Boolean = false,
    val isUpload: Boolean = false,
    val isLive: Boolean = false,
    val file: BeatFileInfo? = null,
    val artwork: BeatArtwork? = null,
)

@Serializable
data class BeatArtist(val id: String? = null, val name: String)

@Serializable
data class BeatAlbum(val id: String? = null, val title: String)

@Serializable
data class BeatFileInfo(val size: Long, val sha256: String, val mime: String, val bitrate: Int)

@Serializable
data class BeatArtwork(val size: Long, val sha256: String, val mime: String)

object BWire {
    val json = Json { classDiscriminator = "t"; ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(m: BMsg): String = json.encodeToString(BMsg.serializer(), m)
    fun decode(line: String): BMsg? = runCatching { json.decodeFromString(BMsg.serializer(), line) }.getOrNull()
}

/** One beat-transfer connection (TCP): plain handshake lines, then sealed lines. */
class BLink(private val socket: Socket) : Closeable {
    private val reader = LineReader(socket.getInputStream().buffered(), PLAIN_MAX_LINE).apply { endOnTooLong = true }
    private val writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)

    @Volatile
    var channel: SealedChannel? = null
        set(value) {
            field = value
            reader.max = if (value != null) SEALED_MAX_LINE else PLAIN_MAX_LINE
        }

    val remote: String get() = socket.inetAddress?.hostAddress ?: "?"

    fun timeout(ms: Int) { runCatching { socket.soTimeout = ms } }

    @Volatile private var closer: java.util.concurrent.ScheduledFuture<*>? = null

    fun deadline(ms: Long) {
        closer?.cancel(false)
        closer = if (ms > 0) DEADLINES.schedule({ close() }, ms, java.util.concurrent.TimeUnit.MILLISECONDS) else null
    }

    fun send(m: BMsg): Boolean = synchronized(writer) {
        val text = BWire.encode(m)
        val line = channel?.let { "e:" + Base64.getEncoder().encodeToString(it.seal(text.toByteArray())) } ?: text
        runCatching { writer.write(line); writer.write("\n"); writer.flush() }.isSuccess
    }

    fun read(): BMsg? {
        while (true) {
            val line = runCatching { reader.readLine() }.getOrNull() ?: return null
            if (line.isBlank()) continue
            val ch = channel ?: return BWire.decode(line)
            if (!line.startsWith("e:")) return null
            val plain = runCatching { Base64.getDecoder().decode(line.substring(2)) }.getOrNull()?.let(ch::open) ?: return null
            return BWire.decode(plain.decodeToString())
        }
    }

    override fun close() {
        closer?.cancel(false)
        runCatching { socket.close() }
    }

    companion object {
        const val PLAIN_MAX_LINE = 16 * 1024
        const val SEALED_MAX_LINE = 4 * 1024 * 1024
        private val DEADLINES = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "beat-deadlines").apply { isDaemon = true }
        }
    }
}

/** Buffered line reader with a hard length cap (mirrors Prism's LineReader contract). */
class LineReader(private val input: java.io.InputStream, @Volatile var max: Int) {
    @Volatile var endOnTooLong: Boolean = false
    private val buf = ByteArrayOutputStreamCompat()

    fun readLine(): String? {
        buf.reset()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() > 0) buf.toStringUtf8() else null
            if (b == '\n'.code) return buf.toStringUtf8()
            if (b == '\r'.code) continue
            buf.write(b)
            if (buf.size() > max) {
                if (endOnTooLong) return null
                // Drain to end of line without growing further.
                var c: Int
                do { c = input.read() } while (c >= 0 && c != '\n'.code)
                return buf.toStringUtf8()
            }
        }
    }

    private class ByteArrayOutputStreamCompat : java.io.ByteArrayOutputStream() {
        fun toStringUtf8(): String = toString(Charsets.UTF_8)
    }
}

object Beat {
    /** Prism Connect v2 wire version. Both apps must speak 2. */
    const val VERSION = 2
    const val KIND_PHONE = "phone"
    const val APP_METROLIST = "METROLIST"
    const val APP_PRISM = "PRISM"

    /** Port 0 = ephemeral (used in tests / same-phone loopback). */
    const val PORT = 47322
    const val SERVICE_TYPE = "_beattransfer._tcp"
    const val MAX_LINKS = 6
    const val MAX_LINKS_PER_ADDRESS = 3

    const val HANDSHAKE_MS = 15_000L
    const val PAIR_WAIT_MS = 180_000L
    const val CODE_ANSWER_MS = 30_000
    const val REQUEST_MS = 60_000L
    const val PAIR_ASKS_PER_MINUTE = 5
    const val PAIR_ASKS_PER_MINUTE_ALL = 20

    const val DEC_STREAM = "STREAM"
    const val DEC_FILE = "FILE"
    const val DEC_FETCH_FIRST = "FETCH_FIRST"
    const val DEC_PENDING = "PENDING"
    const val DEC_REJECT = "REJECT"

    const val ERR_BUSY = "BUSY"
    const val ERR_EXPIRED = "EXPIRED"
    const val ERR_UNKNOWN_PEER = "UNKNOWN_PEER"
    const val ERR_BAD_VERSION = "BAD_VERSION"
    const val ERR_TOO_LARGE = "TOO_LARGE"
    const val ERR_NO_SPACE = "NO_SPACE"
    const val ERR_LIVE = "LIVE"
    const val ERR_FETCH_FAILED = "FETCH_FAILED"
    const val ERR_HASH_MISMATCH = "HASH_MISMATCH"
    const val ERR_REVOKED = "REVOKED"

    fun newCode(): String = (100_000 + java.security.SecureRandom().nextInt(900_000)).toString()
    fun newOfferId(): String = UUID.randomUUID().toString()
    fun newRandomId(): String = UUID.randomUUID().toString()

    /** Exact Prism transcript (HandoffPeer.transcript), phone/phone kinds. */
    fun transcript(
        callerDevice: String,
        receiverDevice: String,
        callerKey: String,
        receiverKey: String,
        callerNonce: String,
        receiverNonce: String,
    ): String = "v$VERSION|$callerDevice|$receiverDevice|$callerKey|$receiverKey|$callerNonce|$receiverNonce|00|k:phone,phone"
}
