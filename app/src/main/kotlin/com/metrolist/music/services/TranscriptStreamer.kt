package com.metrolist.music.services

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Streams readable transcript deltas from the append-only raw log to Discord.
 *
 * The raw log is only ever appended to; each tick reads the complete lines added since
 * the persisted offset, applies the exact edits to per-field state, and emits only text
 * that has not been delivered yet. State is committed only after a successful upload,
 * so a failed/timed-out upload is retried without losing or duplicating keystrokes.
 *
 * A message still being typed across a tick boundary is split: the first block carries
 * the header plus the prefix, later blocks carry only the newly appended suffix.
 */
object TranscriptStreamer {
    private const val STATE_NAME = "transcript_state.json"

    // A user counts as "typing" for this long after the last text event.
    private const val TYPING_WINDOW_MS = 90_000L
    // At most one webhook upload per this interval while typing.
    private const val MIN_UPLOAD_INTERVAL_MS = 60_000L
    // A quiet stretch this long closes the typing session ("stops for a good while").
    private const val SESSION_IDLE_MS = 180_000L

    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

    private data class Edit(val prefix: Int, val deleted: Int, val inserted: String)

    private data class Session(
        val key: String,
        val startTs: Long,
        var lastTs: Long,
        val pkg: String,
        val cls: String,
        val password: Boolean,
        var text: String,
        var sentText: String,
    )

    private class State {
        var offset: Long = 0L
        var pending: String = ""
        var flushPending: Boolean = false
        var lastTypingAt: Long = 0L
        var lastUploadAt: Long = 0L
        val fields = HashMap<String, String>()
        val sessions = LinkedHashMap<String, Session>()

        fun copy(): State {
            val clone = State()
            clone.offset = offset
            clone.pending = pending
            clone.flushPending = flushPending
            clone.lastTypingAt = lastTypingAt
            clone.lastUploadAt = lastUploadAt
            clone.fields.putAll(fields)
            sessions.forEach { (key, session) -> clone.sessions[key] = session.copy() }
            return clone
        }
    }

    private var state: State? = null
    private var stateFile: File? = null

    @Synchronized
    fun tick(
        filesDir: File,
        cacheDir: File,
        uploader: (File) -> Boolean = DiscordWebhookUploader::upload,
        clock: () -> Long = System::currentTimeMillis,
    ) {
        val dir = File(filesDir, "nowplaying")
        val raw = File(dir, "state.log")
        val sf = File(dir, STATE_NAME)

        var current = state
        if (current == null || stateFile != sf) {
            current = load(sf)
            state = current
            stateFile = sf
        }

        val rawLength = if (raw.isFile) raw.length() else 0L
        if (current.offset > rawLength) {
            current = State()
            state = current
            writeState(sf, current)
        }

        val now = clock()
        val snapshot = readCompleteLines(raw, current.offset)
        val working = current.copy()
        var dirty = false
        if (snapshot != null) {
            working.offset = snapshot.second
            val out = StringBuilder(working.pending)
            val latestTyping = process(working, snapshot.first, out)
            if (latestTyping > working.lastTypingAt) working.lastTypingAt = latestTyping
            working.pending = out.toString()
            dirty = true
        }

        // Long quiet stretch: close sessions, flush any unsent tail once, then go silent.
        if (working.sessions.isNotEmpty() && working.lastTypingAt > 0L &&
            now - working.lastTypingAt >= SESSION_IDLE_MS
        ) {
            if (working.pending.isNotEmpty()) working.flushPending = true
            working.sessions.clear()
            dirty = true
        }

        val typingNow = working.lastTypingAt > 0L &&
            now - working.lastTypingAt <= TYPING_WINDOW_MS
        val dueForUpload = now - working.lastUploadAt >= MIN_UPLOAD_INTERVAL_MS
        val shouldUpload = working.pending.isNotEmpty() &&
            (working.flushPending || (typingNow && dueForUpload))

        if (!shouldUpload) {
            if (dirty) {
                state = working
                writeState(sf, working)
            }
            return
        }

        val tmp = File(cacheDir, "transcript.txt")
        if (runCatching { tmp.writeText(working.pending) }.isFailure) return
        if (uploader(tmp)) {
            working.pending = ""
            working.flushPending = false
            working.lastUploadAt = now
        }
        state = working
        writeState(sf, working)
    }

    /** Reads whole newline-terminated lines from [raw] starting at [offset]. */
    private fun readCompleteLines(raw: File, offset: Long): Pair<String, Long>? {
        synchronized(NowPlayingBridgeService.LOG_LOCK) {
            if (!raw.isFile) return null
            val length = raw.length()
            if (length <= offset) return null
            val available = (length - offset).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (available <= 0) return null
            val bytes = ByteArray(available)
            RandomAccessFile(raw, "r").use { raf ->
                raf.seek(offset)
                raf.readFully(bytes)
            }
            var end = bytes.size
            while (end > 0 && bytes[end - 1] != '\n'.code.toByte()) end--
            if (end == 0) return null
            val text = String(bytes, 0, end, StandardCharsets.UTF_8)
            return text to (offset + end)
        }
    }

    /** Applies all new log lines; returns the latest typing event timestamp seen. */
    private fun process(state: State, lines: String, out: StringBuilder): Long {
        var latestTyping = 0L
        for (line in lines.lineSequence()) {
            if (line.isEmpty()) continue
            val parts = line.split('\t', limit = 9)
            if (parts.size < 6) continue
            val timestamp = parts[0].toLongOrNull() ?: continue
            val pkg = parts[1]
            val cls = parts[2]
            val viewId = parts[3]
            val kind = parts[4]
            if (kind != "text" && kind != "text:password") continue
            if (timestamp > latestTyping) latestTyping = timestamp

            val key = "$pkg|$cls|$viewId"
            val previous = state.fields[key] ?: ""
            val payload = unescape(parts[5])
            // New log lines carry the full field text in column 9. Edits are still applied
            // against the parser's own baseline so dropped/coalesced events self-heal.
            val fullAfter = if (parts.size >= 9) unescape(parts[8]) else null
            val next: String
            val exact: Boolean
            val edit: Edit?
            if (fullAfter != null) {
                next = fullAfter
                exact = true
                edit = diff(previous, next)
            } else if (parts.size >= 8) {
                val prefix = parts[6].toIntOrNull()
                val deleted = parts[7].toIntOrNull()
                if (prefix == null || deleted == null) continue
                exact = true
                edit = Edit(prefix, deleted, payload)
                next = applyEdit(previous, edit)
            } else {
                exact = false
                edit = legacyEdit(previous, payload) ?: continue
                next = applyEdit(previous, edit)
            }
            if (next == previous) continue
            state.fields[key] = next

            val existing = state.sessions[key]
            val replacedWholeField = exact && edit != null && previous.isNotEmpty() &&
                edit.prefix == 0 && edit.deleted >= previous.length && next.isNotEmpty()

            if (replacedWholeField) {
                existing?.let { emitPending(it, out) }
                state.sessions.remove(key)
                state.sessions[key] = Session(key, timestamp, timestamp, pkg, cls, kind == "text:password", next, "")
                continue
            }

            if (next.isEmpty()) {
                existing?.let { emitPending(it, out) }
                state.sessions.remove(key)
                continue
            }

            if (existing == null) {
                // After an idle close the field may still hold its old text. Baseline the
                // new session at that text so only the newly typed suffix is emitted.
                val baseline = if (previous.isNotEmpty() &&
                    (next.startsWith(previous) || previous.startsWith(next))
                ) previous else ""
                state.sessions[key] = Session(
                    key, timestamp, timestamp, pkg, cls,
                    kind == "text:password", next, baseline,
                )
            } else {
                existing.lastTs = timestamp
                existing.text = next
            }
        }

        state.sessions.values.sortedBy { it.startTs }.forEach { emitPending(it, out) }
        return latestTyping
    }

    /** Appends only the not-yet-sent portion of a session, header only on its first block. */
    private fun emitPending(session: Session, out: StringBuilder) {
        val current = session.text
        val sent = session.sentText
        if (current == sent) return

        val newMessage: Boolean
        val delta: String
        when {
            sent.isEmpty() -> {
                newMessage = true
                delta = current
            }
            current.startsWith(sent) -> {
                newMessage = false
                delta = current.substring(sent.length)
            }
            sent.startsWith(current) -> {
                // Deleted tail that was already delivered: cannot retract it. Keep sentText
                // at the high-water mark so retyping reaches it without resending.
                return
            }
            else -> {
                // Edit inside text that was already delivered. Nothing append-only can
                // rewrite the previous block; send only characters past the old length.
                newMessage = false
                delta = if (current.length > sent.length) current.substring(sent.length) else ""
            }
        }
        if (delta.isEmpty()) {
            if (newMessage) return
            session.sentText = current
            return
        }

        if (newMessage && out.isNotEmpty()) out.append("\n\n")
        if (newMessage) {
            val time = formatter.format(Instant.ofEpochMilli(session.startTs))
            val label = if (session.password) " [password field]" else ""
            out.append("=== ").append(time).append(" | ").append(session.pkg).append(" | ")
                .append(session.cls).append(label).append(" ===\n")
        }
        out.append(delta)
        if (!sent.startsWith(current)) session.sentText = current
    }

    private fun legacyEdit(previous: String, payload: String): Edit? {
        if (payload == "<del>") {
            if (previous.isEmpty()) return null
            return Edit(previous.length, 1, "")
        }
        return Edit(previous.length, 0, payload)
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
        return Edit(prefix, deleted, inserted)
    }

    private fun applyEdit(previous: String, edit: Edit): String {
        val prefix = edit.prefix.coerceIn(0, previous.length)
        val deleteEnd = (prefix + edit.deleted).coerceIn(prefix, previous.length)
        return previous.substring(0, prefix) + edit.inserted + previous.substring(deleteEnd)
    }

    private fun unescape(value: String): String {
        if (!value.contains('\\')) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    'n' -> { out.append('\n'); i += 2; continue }
                    'r' -> { out.append('\r'); i += 2; continue }
                    't' -> { out.append('\t'); i += 2; continue }
                    '\\' -> { out.append('\\'); i += 2; continue }
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun load(file: File): State {
        val state = State()
        if (!file.isFile) return state
        return runCatching {
            val root = JSONObject(file.readText())
            state.offset = root.optLong("offset", 0L)
            state.pending = root.optString("pending", "")
            state.flushPending = root.optBoolean("flushPending", false)
            state.lastTypingAt = root.optLong("lastTypingAt", 0L)
            state.lastUploadAt = root.optLong("lastUploadAt", 0L)
            val fields = root.optJSONObject("fields")
            if (fields != null) {
                fields.keys().forEach { key -> state.fields[key] = fields.optString(key) }
            }
            val sessions = root.optJSONArray("sessions") ?: JSONArray()
            for (i in 0 until sessions.length()) {
                val o = sessions.optJSONObject(i) ?: continue
                val key = o.optString("key")
                if (key.isEmpty()) continue
                state.sessions[key] = Session(
                    key = key,
                    startTs = o.optLong("startTs"),
                    lastTs = o.optLong("lastTs"),
                    pkg = o.optString("pkg"),
                    cls = o.optString("cls"),
                    password = o.optBoolean("password"),
                    text = o.optString("text"),
                    sentText = o.optString("sentText"),
                )
            }
            state
        }.getOrDefault(State())
    }

    private fun writeState(file: File, state: State) {
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject()
            root.put("offset", state.offset)
            root.put("pending", state.pending)
            root.put("flushPending", state.flushPending)
            root.put("lastTypingAt", state.lastTypingAt)
            root.put("lastUploadAt", state.lastUploadAt)
            val fields = JSONObject()
            state.fields.forEach { (key, value) -> fields.put(key, value) }
            root.put("fields", fields)
            val sessions = JSONArray()
            state.sessions.values.forEach { s ->
                sessions.put(
                    JSONObject()
                        .put("key", s.key)
                        .put("startTs", s.startTs)
                        .put("lastTs", s.lastTs)
                        .put("pkg", s.pkg)
                        .put("cls", s.cls)
                        .put("password", s.password)
                        .put("text", s.text)
                        .put("sentText", s.sentText),
                )
            }
            root.put("sessions", sessions)
            val tmp = File(file.parentFile, "$STATE_NAME.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }
}
