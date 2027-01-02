package com.metrolist.music.beattransfer

/** This side of a beat link: identity, pairings, pairing-window state, and transfer hooks. */
interface BeatLocal {
    val name: String
    val device: String
    val appType: String get() = Beat.APP_METROLIST

    fun secretFor(device: String): ByteArray?
    fun savePairing(device: String, name: String, appType: String, secret: ByteArray)
    fun forget(device: String)
    fun discoveryKeyFor(device: String): String?
    fun saveDiscoveryKey(device: String, discoveryKeyHex: String)
    fun outgoingDiscoveryKey(): String
    fun touchSeen(device: String)

    /** Shows [code] (null: hide it). Called on the receiver side during pairing. */
    fun showCode(code: String?, from: String, fromName: String)
    /** The code [from] must type; null when this device is not taking pairings now. */
    fun pairingCode(from: String, fromName: String): String?
    /** Whether this device takes pairings now (checked before [pairingCode]). */
    fun takesPairing(): Boolean
    /** A pairing try ended: true when it may complete (code still in force). */
    fun pairingEnded(code: String, matched: Boolean): Boolean
}

data class BeatPeerInfo(val device: String, val name: String, val appType: String)

sealed interface BeatResult {
    data class Done(val peer: BeatPeerInfo? = null) : BeatResult
    data class Failed(val reason: String) : BeatResult
    data object Unpaired : BeatResult
    data object Cancelled : BeatResult
}

/**
 * One beat connection's handshake (freeze §§3-4), mirroring Prism `HandoffPeer`:
 * fresh X25519 both sides, reciprocal proofs, 20-round Passkey for new pairings,
 * sealed PairInfo exchange, then one sealed request callback.
 *
 * Privacy gate (freeze §3.0): outside a pairing window, an unknown device ID gets a
 * silent close — no Challenge, no leak. Known paired devices always answer.
 * [onSealed] runs with the sealed link (4b/4c extend this); for 4a pairing it is unused
 * beyond PairInfo.
 */
class BeatPeer(
    private val local: BeatLocal,
    private val handshakeMs: Long = Beat.HANDSHAKE_MS,
    private val codeAnswerMs: Int = Beat.CODE_ANSWER_MS,
) {
    private val pairAsks = HashMap<String, java.util.ArrayDeque<Long>>()

    private fun pairAllowed(from: String): Boolean = synchronized(pairAsks) {
        val now = System.currentTimeMillis()
        val it = pairAsks.values.iterator()
        while (it.hasNext()) {
            val q = it.next()
            while (q.isNotEmpty() && q.first < now - 60_000) q.removeFirst()
            if (q.isEmpty()) it.remove()
        }
        val mine = pairAsks[from]
        if ((mine?.size ?: 0) >= Beat.PAIR_ASKS_PER_MINUTE || pairAsks.values.sumOf { it.size } >= Beat.PAIR_ASKS_PER_MINUTE_ALL) return false
        pairAsks.getOrPut(from) { java.util.ArrayDeque() }.addLast(now)
        true
    }

    /** Receiving side for one connection. Blocking. */
    fun serve(link: BLink, onSealed: (BLink, BeatPeerInfo) -> Unit = { _, _ -> }) {
        android.util.Log.i("BeatPeer", "serve start from=${link.remote} takesPairing=${local.takesPairing()}")
        link.deadline(handshakeMs)
        link.timeout(8_000)
        val hello = link.read() as? BMsg.Hello ?: run { android.util.Log.i("BeatPeer", "serve: no Hello"); return }
        val theirKey = LinkKeys.unhex(hello.key)
        if (hello.version != Beat.VERSION || theirKey?.size != 32 || hello.nonce.length != 32) {
            // Unknown/wrong-version strangers learn nothing beyond this when not paired.
            if (local.secretFor(hello.device) != null || local.takesPairing()) {
                link.send(BMsg.Denied("Both devices need the latest beat transfer"))
            }
            return
        }
        val them = hello.name.trim().take(60).ifBlank { "Another device" }
        val knownKey = local.secretFor(hello.device)
        // Privacy gate: unknown device + not taking pairings -> silent close.
        if (knownKey == null && !local.takesPairing()) {
            android.util.Log.i("BeatPeer", "serve: silent close unknown ${hello.device} not taking pairings")
            return
        }
        android.util.Log.i("BeatPeer", "serve: hello from ${hello.device} name=$them known=${knownKey != null}")

        val mine = X25519.newPrivateKey()
        val myKey = LinkKeys.hex(X25519.publicKey(mine))
        val nonce = LinkKeys.hex(LinkKeys.nonce())
        link.send(BMsg.Challenge(local.name, local.device, nonce, myKey, false, Beat.KIND_PHONE))
        val shared = X25519.shared(mine, theirKey) ?: return
        val t = Beat.transcript(hello.device, local.device, hello.key, myKey, hello.nonce, nonce)

        val pairingKey: ByteArray = when (val m = link.read()) {
            is BMsg.Auth -> {
                android.util.Log.i("BeatPeer", "serve: Auth received")
                val key = knownKey
                if (key == null || !LinkKeys.same(LinkKeys.proof(key, "c", t).toByteArray(), m.mac.toByteArray())) {
                    Thread.sleep(400)
                    link.send(BMsg.Denied("Not paired", unpaired = true))
                    return
                }
                key
            }
            BMsg.PairRequest -> {
                android.util.Log.i("BeatPeer", "serve: PairRequest received")
                if (!local.takesPairing()) return
                if (!pairAllowed(link.remote)) {
                    link.send(BMsg.Denied("Too many pairing tries, wait a moment")); return
                }
                android.util.Log.i("BeatPeer", "serve PairRequest: getting code")
                val code = local.pairingCode(hello.device, them) ?: run {
                    link.send(BMsg.Denied("Pairing is not open on this device")); return
                }
                var ended = false
                try {
                    android.util.Log.i("BeatPeer", "serve PairRequest: sending EnterCode")
                    link.send(BMsg.EnterCode)
                    link.deadline(Beat.PAIR_WAIT_MS + handshakeMs)
                    link.timeout(Beat.PAIR_WAIT_MS.toInt())
                    android.util.Log.i("BeatPeer", "serve PairRequest: confirmCode start")
                    val matched = confirmCode(link, code, caller = false, own = X25519.publicKey(mine), other = theirKey) == CodeCheck.MATCHED
                    android.util.Log.i("BeatPeer", "serve PairRequest: confirmCode done matched=$matched")
                    ended = true
                    if (!local.pairingEnded(code, matched)) {
                        Thread.sleep(700)
                        link.send(BMsg.Denied("That code didn't match. Try again."))
                        return
                    }
                    val key = LinkKeys.pairingKey(shared, t)
                    android.util.Log.i("BeatPeer", "serve: code matched, saving pairing ${hello.device}")
                    local.savePairing(hello.device, them, hello.kind.uppercase().takeIf { it.isNotBlank() } ?: Beat.APP_PRISM, key)
                    link.send(BMsg.Paired)
                    link.deadline(handshakeMs)
                    link.timeout(10_000)
                    val proof = link.read() as? BMsg.Auth ?: return
                    if (!LinkKeys.same(LinkKeys.proof(key, "c", t).toByteArray(), proof.mac.toByteArray())) return
                    key
                } finally {
                    if (!ended) runCatching { local.pairingEnded(code, false) }
                    local.showCode(null, hello.device, them)
                }
            }
            else -> return
        }

        link.deadline(0)
        link.send(BMsg.AuthOk(LinkKeys.proof(pairingKey, "s", t)))
        val (toReceiver, toCaller) = LinkKeys.sessionKeys(shared, pairingKey, t)
        link.channel = SealedChannel(sendKey = toCaller, receiveKey = toReceiver)
        link.timeout(20_000)

        // Sealed PairInfo both ways (discovery-key exchange / rotation).
        link.send(BMsg.PairInfo(local.outgoingDiscoveryKey(), local.appType))
        val theirInfo = link.read() as? BMsg.PairInfo
        if (theirInfo != null) {
            local.saveDiscoveryKey(hello.device, theirInfo.discoveryKey)
            if (theirInfo.appType.isNotBlank()) local.savePairing(hello.device, them, theirInfo.appType, pairingKey)
        }
        local.touchSeen(hello.device)
        onSealed(link, BeatPeerInfo(hello.device, them, theirInfo?.appType ?: hello.kind))
    }

    /** Calling side: pair (when needed) then prove. [askCode] supplies the 6-digit code; null cancels. */
    fun requestPair(
        link: BLink,
        expectDevice: String? = null,
        repair: Boolean = false,
        onSealed: (BLink, BeatPeerInfo) -> Unit = { _, _ -> },
        askCode: (String) -> String?,
    ): BeatResult {
        link.deadline(Beat.PAIR_WAIT_MS + Beat.REQUEST_MS)
        link.timeout(8_000)
        val mine = X25519.newPrivateKey()
        val myKey = LinkKeys.hex(X25519.publicKey(mine))
        val nonce = LinkKeys.hex(LinkKeys.nonce())
        if (!link.send(BMsg.Hello(local.name, local.device, Beat.VERSION, myKey, nonce, false, Beat.KIND_PHONE))) {
            return BeatResult.Failed("Couldn't reach it")
        }
        val ch = when (val m = link.read()) {
            is BMsg.Challenge -> m
            is BMsg.Denied -> return BeatResult.Failed(m.reason)
            else -> return BeatResult.Failed("It didn't answer")
        }
        val them = ch.name.trim().take(60).ifBlank { "The other device" }
        val theirKey = LinkKeys.unhex(ch.key)?.takeIf { it.size == 32 }
            ?: return BeatResult.Failed("Both devices need the latest beat transfer")
        val shared = X25519.shared(mine, theirKey) ?: return BeatResult.Failed("It didn't answer")
        if (expectDevice != null && ch.device != expectDevice) return BeatResult.Failed("Didn't answer: $them")
        val t = Beat.transcript(local.device, ch.device, myKey, ch.key, nonce, ch.nonce)

        var pairingKey = if (repair) null else local.secretFor(ch.device)
        if (pairingKey == null) {
            android.util.Log.i("BeatPeer", "caller: sending PairRequest repair=$repair")
            link.send(BMsg.PairRequest)
            when (val r = link.read()) {
                BMsg.EnterCode -> Unit
                is BMsg.Denied -> return BeatResult.Failed(r.reason)
                else -> return BeatResult.Failed("It didn't answer")
            }
            link.timeout(Beat.PAIR_WAIT_MS.toInt())
            android.util.Log.i("BeatPeer", "caller: EnterCode received, asking code")
            val code = askCode(them)?.filter { it.isDigit() }?.takeIf { it.length == 6 } ?: return BeatResult.Cancelled
            android.util.Log.i("BeatPeer", "caller: got code len=${code.length} confirmCode start")
            link.timeout(codeAnswerMs)
            when (confirmCode(link, code, caller = true, own = X25519.publicKey(mine), other = theirKey)) {
                CodeCheck.MATCHED -> Unit
                CodeCheck.WRONG -> return BeatResult.Failed("That code didn't match. Try again.")
                CodeCheck.NO_ANSWER -> return BeatResult.Failed("It didn't answer")
            }
            link.timeout(20_000)
            when (val r = link.read()) {
                BMsg.Paired -> Unit
                is BMsg.Denied -> return BeatResult.Failed(r.reason)
                else -> return BeatResult.Failed("It didn't answer")
            }
            pairingKey = LinkKeys.pairingKey(shared, t)
            local.savePairing(ch.device, them, ch.kind.uppercase().takeIf { it.isNotBlank() } ?: Beat.APP_PRISM, pairingKey)
        }
        link.send(BMsg.Auth(LinkKeys.proof(pairingKey, "c", t)))
        when (val r = link.read()) {
            is BMsg.AuthOk -> if (!LinkKeys.same(LinkKeys.proof(pairingKey, "s", t).toByteArray(), r.mac.toByteArray())) {
                return BeatResult.Failed("It didn't answer")
            }
            is BMsg.Denied -> {
                if (r.unpaired && !repair) return BeatResult.Unpaired
                return BeatResult.Failed(r.reason)
            }
            else -> return BeatResult.Failed("It didn't answer")
        }
        val (toReceiver, toCaller) = LinkKeys.sessionKeys(shared, pairingKey, t)
        link.channel = SealedChannel(sendKey = toReceiver, receiveKey = toCaller)
        link.timeout(20_000)

        link.send(BMsg.PairInfo(local.outgoingDiscoveryKey(), local.appType))
        val theirInfo = link.read() as? BMsg.PairInfo
        if (theirInfo != null) {
            local.saveDiscoveryKey(ch.device, theirInfo.discoveryKey)
            if (theirInfo.appType.isNotBlank()) local.savePairing(ch.device, them, theirInfo.appType, pairingKey)
        }
        local.touchSeen(ch.device)
        val info = BeatPeerInfo(ch.device, them, theirInfo?.appType ?: ch.kind)
        onSealed(link, info)
        return BeatResult.Done(info)
    }

    private fun confirmCode(link: BLink, code: String, caller: Boolean, own: ByteArray, other: ByteArray): CodeCheck {
        val me = if (caller) "c" else "s"
        val they = if (caller) "s" else "c"
        for (round in 0 until Passkey.ROUNDS) {
            val bit = Passkey.bit(code, round)
            val n = LinkKeys.nonce()
            val myCommit = Passkey.commit(n, me, own, other, bit)
            if (caller) {
                link.send(BMsg.Commit(myCommit))
                val theirCommit = ((link.read() ?: return CodeCheck.NO_ANSWER) as? BMsg.Commit)?.c ?: return CodeCheck.WRONG
                link.send(BMsg.Reveal(LinkKeys.hex(n)))
                val revealed = ((link.read() ?: return CodeCheck.NO_ANSWER) as? BMsg.Reveal)?.n?.let(LinkKeys::unhex) ?: return CodeCheck.WRONG
                if (!Passkey.opens(theirCommit, revealed, they, other, own, bit)) return CodeCheck.WRONG
            } else {
                val theirCommit = ((link.read() ?: return CodeCheck.NO_ANSWER) as? BMsg.Commit)?.c ?: return CodeCheck.WRONG
                link.send(BMsg.Commit(myCommit))
                val revealed = ((link.read() ?: return CodeCheck.NO_ANSWER) as? BMsg.Reveal)?.n?.let(LinkKeys::unhex) ?: return CodeCheck.WRONG
                if (!Passkey.opens(theirCommit, revealed, they, other, own, bit)) return CodeCheck.WRONG
                link.send(BMsg.Reveal(LinkKeys.hex(n)))
            }
        }
        return CodeCheck.MATCHED
    }

    private enum class CodeCheck { MATCHED, WRONG, NO_ANSWER }
}
