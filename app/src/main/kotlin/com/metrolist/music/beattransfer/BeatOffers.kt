package com.metrolist.music.beattransfer

/** What the app does for a received or sent song. Called on beat threads, never the main thread. */
interface BeatHost {
    /** The playing song, or null when nothing plays. */
    fun currentSong(): BeatSong?
    /** A code from [Beat] when this phone can't take a song now, else null. */
    fun refusal(): String?
    fun isOnline(): Boolean
    /** Saves the row, queues the download and plays if allowed. Returns PLAYING or SAVED. */
    fun accept(song: BeatSong, from: String): String
}

data class SendResult(val ok: Boolean, val text: String)

object BeatRules {
    private val SONG_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val OFFER_ID = Regex("^[0-9a-fA-F-]{36}$")
    private val BROWSE_ID = Regex("^[A-Za-z0-9_-]{1,80}$")
    private val IMAGE_HOSTS = listOf("ytimg.com", "googleusercontent.com", "ggpht.com")

    fun offerId(id: String) = OFFER_ID.matches(id)

    /** Why [s] is never sent or taken, or null. */
    fun refusal(s: BeatSong): String? = when {
        s.isLive -> "LIVE"
        s.isEpisode -> "EPISODE"
        s.isVideo -> "VIDEO"
        s.isUpload -> "UPLOAD"
        s.identity != "YOUTUBE" || !SONG_ID.matches(s.songId) -> "NOT_YOUTUBE"
        s.title.isBlank() -> "BAD_SONG"
        else -> null
    }

    /** [s] with everything a peer could abuse cut away; null when refused. */
    fun clean(s: BeatSong): BeatSong? = if (refusal(s) != null) null else s.copy(
        title = s.title.take(300),
        durationSec = s.durationSec.coerceIn(0, 86_400),
        artists = s.artists.take(20).map { BeatArtist(it.id?.takeIf(BROWSE_ID::matches), it.name.take(200)) },
        album = s.album?.let { BeatAlbum(it.id?.takeIf(BROWSE_ID::matches), it.title.take(300)) },
        thumbnailUrl = s.thumbnailUrl?.takeIf(::imageUrl),
        file = null,
        artwork = null,
    )

    private fun imageUrl(url: String): Boolean = url.length <= 2_000 && runCatching {
        val u = java.net.URI(url)
        val host = u.host.lowercase()
        u.scheme == "https" && IMAGE_HOSTS.any { host == it || host.endsWith(".$it") }
    }.getOrDefault(false)

    fun describe(code: String?): String = when (code) {
        "LIVE" -> "Live streams can't be sent"
        "EPISODE" -> "Episodes can't be sent"
        "VIDEO" -> "Music videos can't be sent"
        "UPLOAD" -> "Your uploads can't be sent"
        "NOT_YOUTUBE" -> "Only YouTube Music songs can be sent for now"
        "OFFLINE" -> "The other phone is offline"
        "NOT_READY" -> "Open the app on the other phone"
        Beat.ERR_BUSY -> "The other phone is busy"
        else -> "Couldn't send (${code ?: "no reason"})"
    }
}

/** Offer -> Decide -> Result over an already authenticated, sealed [BLink]. */
class BeatOffers(private val host: () -> BeatHost?) {
    private val busy = java.util.concurrent.atomic.AtomicBoolean()
    private val done = object : LinkedHashMap<String, Pair<BMsg.Decide, BMsg.Result>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<BMsg.Decide, BMsg.Result>>) = size > 64
    }

    /** Receiver side. */
    fun serve(link: BLink, peer: BeatPeerInfo) {
        link.deadline(DEADLINE_MS)
        link.timeout(READ_MS)
        val offer = link.read() as? BMsg.Offer ?: return
        if (!BeatRules.offerId(offer.offerId)) return
        val key = "${peer.device}:${offer.offerId}"
        synchronized(done) { done[key] }?.let { (d, r) -> link.send(d); link.send(r); return }
        fun reject(code: String) {
            link.send(BMsg.Decide(offer.offerId, Beat.DEC_REJECT, code))
        }
        val song = BeatRules.clean(offer.song) ?: return reject(BeatRules.refusal(offer.song) ?: "BAD_SONG")
        val h = host() ?: return reject("NOT_READY")
        if (!busy.compareAndSet(false, true)) return reject(Beat.ERR_BUSY)
        try {
            h.refusal()?.let { return reject(it) }
            if (!h.isOnline()) return reject("OFFLINE")
            val decide = BMsg.Decide(offer.offerId, Beat.DEC_STREAM)
            link.send(decide)
            val outcome = runCatching { h.accept(song, peer.name) }
            val result = BMsg.Result(
                offer.offerId,
                outcome.getOrDefault("FAILED"),
                outcome.exceptionOrNull()?.javaClass?.simpleName,
            )
            // A failure may be retried; a success is only ever done once.
            if (outcome.isSuccess) synchronized(done) { done[key] = decide to result }
            link.send(result)
        } finally {
            busy.set(false)
        }
    }

    /** Sender side. Null: the link dropped, worth one retry with the same [offerId]. */
    fun send(link: BLink, offerId: String, song: BeatSong, senderOnline: Boolean): SendResult? {
        link.deadline(DEADLINE_MS)
        link.timeout(READ_MS)
        if (!link.send(BMsg.Offer(offerId, song, senderOnline))) return null
        val decide = link.read() as? BMsg.Decide ?: return null
        if (decide.offerId != offerId) return null
        if (decide.decision != Beat.DEC_STREAM) return SendResult(false, BeatRules.describe(decide.code))
        val result = link.read() as? BMsg.Result ?: return null
        if (result.offerId != offerId) return null
        return when (result.outcome) {
            "PLAYING" -> SendResult(true, "Playing on the other phone")
            "SAVED" -> SendResult(true, "Saved on the other phone")
            else -> SendResult(false, "The other phone couldn't take it")
        }
    }

    private companion object {
        const val DEADLINE_MS = 30_000L
        const val READ_MS = 20_000
    }
}
