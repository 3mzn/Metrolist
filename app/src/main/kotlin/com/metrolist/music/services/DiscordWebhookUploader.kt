package com.metrolist.music.services

import com.metrolist.music.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

object DiscordWebhookUploader {
    // Supplied at build time from local.properties or DISCORD_WEBHOOK_URL env; never committed.
    private val webhookUrl: String
        get() = BuildConfig.DISCORD_WEBHOOK_URL.trim()

    // Discord's default webhook attachment ceiling is 10 MiB; keep headroom for multipart overhead.
    private const val MAX_UPLOAD_BYTES = 8L * 1024L * 1024L

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json".toMediaType()
    private val logMediaType = "text/plain".toMediaType()

    fun upload(file: File): Boolean {
        val target = webhookUrl
        if (target.isEmpty()) return false
        if (!file.isFile) return false
        val length = file.length()
        if (length <= 0L || length > MAX_UPLOAD_BYTES) return false

        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return false
        val payload = JSONObject()
            .put("content", "**${file.name}** — $length bytes")
            .toString()

        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("payload_json", null, payload.toRequestBody(jsonMediaType))
            .addFormDataPart("files[0]", file.name, bytes.toRequestBody(logMediaType))
            .build()

        val request = Request.Builder()
            .url(target)
            .post(body)
            .build()

        return runCatching {
            client.newCall(request).execute().use { response -> response.isSuccessful }
        }.getOrDefault(false)
    }
}
