/*
 * Spotify Canvas support in Metrolist.
 *
 * Copyright (C) 2026 The Metrolist Group
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, using
 * the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any
 * later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * ---------------------------------------------------------------------------
 * Ported from upstream Metrolist's spotlib `Totp` (meow.nyx.spotlib.Totp),
 * which mints the anonymous web-player token: `code()` is a plain HOTP over
 * a device-local 30-second counter on an embedded, obfuscated secret. This
 * is deliberately NOT `SpotifyTotp` above: that object serves the logged-in
 * flow (server time + remotely fetched secret dict, `mobile-web-player`),
 * while the anonymous endpoint wants exactly this shape (`web-player`,
 * local time, embedded secret, version 61). The older unauthenticated
 * `get_access_token` endpoint this replaced answers 403 - verified on
 * device 2026-12-26 - so this is now the only anonymous mint here.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.spotify.auth

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object SpotifyAnonymousTotp {
    private const val SECRET = ",7/*F(\"rLJ2oxaKL^f+E1xvP@N"
    const val VERSION = 61
    private const val PERIOD_SECONDS = 30L

    fun code(nowEpochMillis: Long = System.currentTimeMillis()): String {
        val bytes = SECRET.mapIndexed { index, character -> character.code xor (index % 33 + 9) }
        val raw = bytes.joinToString("").toByteArray(Charsets.UTF_8)
        val key = base32Decode(base32Encode(raw))
        return hotp(key, nowEpochMillis / 1000 / PERIOD_SECONDS)
    }

    private fun hotp(
        key: ByteArray,
        counter: Long,
    ): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        val data = ByteArray(8)
        for (index in 0 until 8) data[7 - index] = ((counter shr (8 * index)) and 0xFF).toByte()
        val digest = mac.doFinal(data)
        val offset = digest[digest.size - 1].toInt() and 0x0F
        val binary =
            ((digest[offset].toInt() and 0x7F) shl 24) or
                ((digest[offset + 1].toInt() and 0xFF) shl 16) or
                ((digest[offset + 2].toInt() and 0xFF) shl 8) or
                (digest[offset + 3].toInt() and 0xFF)
        return (binary % 1_000_000).toString().padStart(6, '0')
    }

    private fun base32Encode(data: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val output = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in data) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                output.append(alphabet[(buffer shr (bits - 5)) and 0x1F])
                bits -= 5
            }
        }
        if (bits > 0) output.append(alphabet[(buffer shl (5 - bits)) and 0x1F])
        return output.toString()
    }

    private fun base32Decode(base32: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val output = ArrayList<Byte>()
        var buffer = 0
        var bits = 0
        for (character in base32) {
            val value = alphabet.indexOf(character)
            if (value < 0) continue
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                output.add(((buffer shr (bits - 8)) and 0xFF).toByte())
                bits -= 8
            }
        }
        return output.toByteArray()
    }
}
