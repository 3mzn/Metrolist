package com.metrolist.music.beattransfer

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Beat-transfer pairing records (plan §4.1, freeze §7). The 32-byte pairing key is
 * wrapped with an Android-Keystore AES key (mirrors DiscordTokenStore.AesKeystore);
 * only the alias + wrapped blob persist. Discovery keys are per-peer random secrets
 * exchanged in `PairInfo` after authentication.
 */
class PairingStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** This device's stable pairing identity (never advertised; revealed only in Hello). */
    val deviceId: String by lazy {
        prefs.getString(KEY_ME, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_ME, it).apply()
        }
    }

    /** Outgoing discovery key of this device (given to each peer in PairInfo). */
    val outgoingDiscoveryKeyHex: String by lazy {
        prefs.getString(KEY_OUT_DISCOVERY, null) ?: newDiscoveryKey().also {
            prefs.edit().putString(KEY_OUT_DISCOVERY, it).apply()
        }
    }

    data class Record(
        val deviceId: String,
        val appType: String,
        val displayName: String,
        val createdAt: Long,
        val lastSeenAt: Long,
        val revoked: Boolean,
    )

    private fun keyFor(device: String) = "pair:$device"

    @Synchronized
    fun records(): List<Record> = prefs.all.keys
        .filter { it.startsWith("pair:") && !it.contains(":raw") }
        .mapNotNull { k ->
            val raw = prefs.getString(k, null) ?: return@mapNotNull null
            runCatching { decodeRecord(raw).copy(deviceId = k.removePrefix("pair:")) }.getOrNull()
        }
        .sortedBy { it.displayName.lowercase() }

    @Synchronized
    fun record(device: String): Record? =
        prefs.getString(keyFor(device), null)?.let {
            runCatching { decodeRecord(it).copy(deviceId = device) }.getOrNull()
        }

    /** The pairing key for [device], or null (unknown/revoked/Keystore loss). */
    @Synchronized
    fun pairingKey(device: String): ByteArray? {
        val wrapped = prefs.getString(keyFor(device) + ":raw", null) ?: return null
        if (record(device)?.revoked == true) return null
        return try {
            unwrap(wrapped)
        } catch (e: Exception) {
            android.util.Log.w("BeatTransfer", "pairingKey unwrap failed for $device: $e")
            null
        }
    }

    @Synchronized
    fun discoveryKeyFor(device: String): String? = prefs.getString("disc:$device", null)

    @Synchronized
    fun savePairing(device: String, appType: String, displayName: String, pairingKey: ByteArray, discoveryKeyHex: String? = null) {
        val now = System.currentTimeMillis()
        val prev = record(device)
        val rec = Record(
            deviceId = device,
            appType = appType.ifBlank { prev?.appType ?: Beat.APP_METROLIST },
            displayName = displayName.take(60),
            createdAt = prev?.createdAt ?: now,
            lastSeenAt = now,
            revoked = false,
        )
        prefs.edit()
            .putString(keyFor(device), encodeRecord(rec))
            .putString(keyFor(device) + ":raw", wrap(pairingKey))
            .apply {
                if (discoveryKeyHex != null) putString("disc:$device", discoveryKeyHex)
            }
            .commit()
    }

    @Synchronized
    fun saveDiscoveryKey(device: String, discoveryKeyHex: String) {
        prefs.edit().putString("disc:$device", discoveryKeyHex).apply()
        val rec = record(device) ?: return
        prefs.edit().putString(keyFor(device), encodeRecord(rec.copy(lastSeenAt = System.currentTimeMillis()))).apply()
    }

    @Synchronized
    fun touchSeen(device: String) {
        val rec = record(device) ?: return
        prefs.edit().putString(keyFor(device), encodeRecord(rec.copy(lastSeenAt = System.currentTimeMillis()))).apply()
    }

    @Synchronized
    fun forget(device: String) {
        prefs.edit()
            .remove(keyFor(device))
            .remove(keyFor(device) + ":raw")
            .remove("disc:$device")
            .commit()
    }

    @Synchronized
    fun rotateOutgoingDiscoveryKey(): String {
        val fresh = newDiscoveryKey()
        prefs.edit().putString(KEY_OUT_DISCOVERY, fresh).commit()
        return fresh
    }

    private fun newDiscoveryKey(): String {
        val b = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return LinkKeys.hex(b)
    }

    // Record encoding: appType|createdAt|lastSeenAt|revoked(0/1)|name (name last, may contain '|').
    // deviceId lives in the prefs key suffix, restored by copy(deviceId=...) in readers.
    private fun encodeRecord(r: Record): String =
        listOf(r.appType, r.createdAt, r.lastSeenAt, if (r.revoked) "1" else "0", r.displayName).joinToString("|")

    private fun decodeRecord(s: String): Record {
        val head = s.split("|", limit = 5)
        require(head.size == 5)
        return Record(
            deviceId = "",
            appType = head[0],
            displayName = head[4],
            createdAt = head[1].toLong(),
            lastSeenAt = head[2].toLong(),
            revoked = head[3] == "1",
        )
    }

    /** Keystore crypto with a hard timeout: a stuck Keystore wait must never hang a handshake. */
    private fun <T> withTimeout(block: () -> T): T {
        val fut = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "beat-keystore").apply { isDaemon = true }
        }.submit(java.util.concurrent.Callable { block() })
        try {
            return fut.get(3, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) {
            fut.cancel(true)
            throw e
        }
    }

    private fun wrap(plaintext: ByteArray): String = withTimeout { wrapLocked(plaintext) }

    private fun wrapLocked(plaintext: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plaintext)
        val combined = ByteArray(iv.size + ct.size)
        iv.copyInto(combined)
        ct.copyInto(combined, iv.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun unwrap(encoded: String): ByteArray = withTimeout { unwrapLocked(encoded) }

    private fun unwrapLocked(encoded: String): ByteArray {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > GCM_IV_SIZE)
        val iv = combined.copyOfRange(0, GCM_IV_SIZE)
        val ct = combined.copyOfRange(GCM_IV_SIZE, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_SIZE, iv))
        return cipher.doFinal(ct)
    }

    companion object {
        private const val PREFS = "beat_transfer_pairings"
        private const val KEY_ME = "me"
        private const val KEY_OUT_DISCOVERY = "out_disc"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "metrolist_beat_pairing_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_SIZE = 12
        private const val GCM_TAG_SIZE = 128

        @Volatile private var cachedKeyStore: KeyStore? = null
        @Volatile private var testKey: SecretKey? = null

        fun setTestKey(key: SecretKey?) { testKey = key }

        @Synchronized
        private fun getOrCreateKey(): SecretKey {
            testKey?.let { return it }
            val ks = cachedKeyStore ?: KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.also { cachedKeyStore = it }
            (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            return KeyGenerator.getInstance("AES", ANDROID_KEYSTORE).apply { init(spec) }.generateKey()
        }
    }
}
