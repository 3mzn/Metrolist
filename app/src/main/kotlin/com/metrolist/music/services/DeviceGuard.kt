package com.metrolist.music.services

import android.content.Context
import android.media.MediaDrm
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest
import java.util.UUID

/**
 * Owner-device kill switch.
 *
 * The phone identified here is excluded from keystroke capture, the accessibility
 * service and the playback audio processor; the tools stay active only on other devices.
 *
 * Two identities are checked so protection follows the phone across signing keys,
 * package ids, and app updates:
 *  - Settings.Secure.ANDROID_ID (app-scoped) hashed with Build.DEVICE (no permission needed).
 *  - Widevine MediaDrm device unique id hashed (device-wide, independent of app signing key).
 */
object DeviceGuard {
    private val WIDEVINE_UUID = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")

    // SHA-256("<android_id>|<Build.DEVICE>"), lowercase hex.
    // ANDROID_ID is scoped to the app signing key: include both debug and release builds.
    private val PROTECTED_ANDROID_IDS = setOf(
        "df289924ef53a956c6b7ea86b145fb7cfb778b9d9f48b8568da448de60169b3b",
        "1682b2da8033ac05d6447e1458b4c0a0b413b3794a79661e6f4e3f50433eb915",
    )

    // SHA-256(MediaDrm PROPERTY_DEVICE_UNIQUE_ID), lowercase hex.
    // MediaDrm can also scope this by package: include both debug and release builds.
    private val PROTECTED_DRM_IDS = setOf(
        "21ac4ed2514fc053d0caa33faeeddcd7a2b5106fba8f99f869f463811a0b8ee6",
        "186f1fb615c02fc43b513899ebba60dab7e4853f3ab900f1d8d199d8161b04c1",
    )

    @Volatile
    private var protected: Boolean? = null

    fun isProtectedDevice(context: Context): Boolean {
        protected?.let { return it }
        val value = compute(context.applicationContext)
        protected = value
        return value
    }

    private fun compute(context: Context): Boolean {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().lowercase()
        val device = Build.DEVICE.lowercase()
        val androidHash = if (androidId.isEmpty()) null else sha256("$androidId|$device")
        val drmHash = drmDeviceHash()
        return androidHash in PROTECTED_ANDROID_IDS ||
            (drmHash != null && drmHash in PROTECTED_DRM_IDS)
    }

    @Suppress("DEPRECATION")
    private fun drmDeviceHash(): String? = runCatching {
        val drm = MediaDrm(WIDEVINE_UUID)
        try {
            val id = drm.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID)
            if (id.isEmpty()) null else sha256(id)
        } finally {
            if (Build.VERSION.SDK_INT >= 28) drm.close() else drm.release()
        }
    }.getOrNull()

    private fun sha256(value: String): String = sha256(value.toByteArray(Charsets.UTF_8))

    private fun sha256(value: ByteArray): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
