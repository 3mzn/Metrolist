package com.metrolist.music.beattransfer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Frozen Phase-3 vectors (BEAT_TRANSFER_PHASE3_FREEZE_DRAFT.md §2). Inputs are the
 * RFC 7748 Alice/Bob keys; every value must reproduce exactly, in both apps.
 */
class LinkCryptoVectorTest {
    private fun unhex(s: String) = LinkKeys.unhex(s)!!

    private val alice = unhex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
    private val bob = unhex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
    private val transcript =
        "v2|metro-phone-1|prism-phone-2|" +
            "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a|" +
            "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f|" +
            "00000000000000000000000000000000|11111111111111111111111111111111|00|k:phone,phone"

    @Test fun x25519MatchesRfc7748() {
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", LinkKeys.hex(X25519.publicKey(alice)))
        assertEquals("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f", LinkKeys.hex(X25519.publicKey(bob)))
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", LinkKeys.hex(X25519.shared(alice, X25519.publicKey(bob))!!))
        assertNull(X25519.shared(alice, ByteArray(32)))
    }

    @Test fun frozenPairingSessionKeysAndProofs() {
        val shared = X25519.shared(alice, X25519.publicKey(bob))!!
        val pairing = LinkKeys.pairingKey(shared, transcript)
        assertEquals("1c10d67120d9cbd0b6466cb0d6d4b00e7808a4a23860f64a81b0b4e8a371fd0b", LinkKeys.hex(pairing))
        val (toReceiver, toCaller) = LinkKeys.sessionKeys(shared, pairing, transcript)
        assertEquals("9d0045f128c7686f062f9d41cee03b724f4306d134f2c06c49d16142b77fd7c5", LinkKeys.hex(toReceiver))
        assertEquals("0316f9b0d9a6bc63d910d562115460adcefaa620482d64715b9b1d36bad6dbdd", LinkKeys.hex(toCaller))
        assertEquals("a69c2acb2008e5db17156e52fe311fc142678aa071f9a1d4e92f638335af80ed", LinkKeys.proof(pairing, "c", transcript))
        assertEquals("15c447b2e80054e0e3570fc97c8a4ec0b747cfd1d7a8a301bfc0f0f99c4e9660", LinkKeys.proof(pairing, "s", transcript))
    }

    @Test fun frozenPasskeyCommits() {
        val callerPub = X25519.publicKey(alice)
        val receiverPub = X25519.publicKey(bob)
        assertEquals(1, Passkey.bit("482913", 0))
        assertEquals(
            "582917be222916e262fc50c903f2e2d7ba498951aa3a7132f4ee4189c51c360b",
            Passkey.commit(unhex("22222222222222222222222222222222"), "c", callerPub, receiverPub, 1),
        )
        assertEquals(
            "de1cbe08d9899e6ff94945315ff289908a1761465f7642a94c09e2f4669eff42",
            Passkey.commit(unhex("33333333333333333333333333333333"), "s", receiverPub, callerPub, 1),
        )
    }

    @Test fun frozenSeals() {
        val shared = X25519.shared(alice, X25519.publicKey(bob))!!
        val pairing = LinkKeys.pairingKey(shared, transcript)
        val (toReceiver, toCaller) = LinkKeys.sessionKeys(shared, pairing, transcript)
        val caller = SealedChannel(sendKey = toReceiver, receiveKey = toCaller)
        val receiver = SealedChannel(sendKey = toCaller, receiveKey = toReceiver)
        val hello = caller.seal("hello".toByteArray())
        assertEquals("376e85fd35d0c8d987205d8604cff99eb0eb124b6d", LinkKeys.hex(hello))
        val ok = caller.seal("""{"t":"ok"}""".toByteArray())
        assertEquals("7037cdaf3cb4edad43ce9ca8989fcf84768b75e2aa3130c94b11", LinkKeys.hex(ok))
        assertEquals("d1f03991368f302d56976e0c69c7604682701f8a80", LinkKeys.hex(receiver.seal("hello".toByteArray())))
        assertEquals("dbe9abcf39aa847861d086279d16f998017b8f778677ac0381de", LinkKeys.hex(receiver.seal("""{"t":"ok"}""".toByteArray())))
        // Order discipline still holds on the frozen keys.
        val a = SealedChannel(sendKey = toReceiver, receiveKey = toCaller)
        val b = SealedChannel(sendKey = toCaller, receiveKey = toReceiver)
        val one = a.seal("first".toByteArray())
        val two = a.seal("second".toByteArray())
        assertNull(b.open(two))
        assertArrayEquals("first".toByteArray(), b.open(one))
        assertNull(b.open(one))
        assertTrue(b.open(two.copyOf().also { it[3] = (it[3].toInt() xor 1).toByte() }) == null)
        assertArrayEquals("second".toByteArray(), b.open(two))
    }
}
