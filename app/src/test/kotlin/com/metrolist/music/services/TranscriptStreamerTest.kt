package com.metrolist.music.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class TranscriptStreamerTest {

    private val pkg = "com.example.chat"
    private val cls = "android.widget.EditText"
    private val viewId = ""

    private fun line(ts: Long, kind: String, inserted: String, prefix: Int, deleted: Int): String =
        "$ts\t$pkg\t$cls\t$viewId\t$kind\t$inserted\t$prefix\t$deleted\n"

    private fun typeLine(ts: Long, previous: String, next: String): String {
        var prefix = 0
        val maxPrefix = minOf(previous.length, next.length)
        while (prefix < maxPrefix && previous[prefix] == next[prefix]) prefix++
        var suffix = 0
        while (suffix < previous.length - prefix && suffix < next.length - prefix &&
            previous[previous.length - 1 - suffix] == next[next.length - 1 - suffix]
        ) suffix++
        val inserted = next.substring(prefix, next.length - suffix)
        val deleted = previous.length - prefix - suffix
        return line(ts, "text", inserted, prefix, deleted)
    }

    private fun appendRaw(dir: File, text: String) {
        val raw = File(dir, "nowplaying/state.log")
        raw.parentFile?.mkdirs()
        raw.appendText(text)
    }

    @Test
    fun streams_suffix_retries_failure_and_goes_silent_when_idle() {
        val dir = Files.createTempDirectory("bridge-test").toFile()
        val cache = File(dir, "cache").apply { mkdirs() }
        val uploads = ArrayList<String>()
        var now = 1_000_000L
        val ok: (File) -> Boolean = { file ->
            uploads += file.readText()
            true
        }
        var text = ""

        fun advance(ms: Long) { now += ms }

        fun typeAll(target: String) {
            for (ch in target) {
                val next = text + ch
                appendRaw(dir, typeLine(now, text, next))
                text = next
            }
        }

        fun tick(uploader: (File) -> Boolean = ok) {
            TranscriptStreamer.tick(dir, cache, uploader, clock = { now })
        }

        typeAll("Hello")
        advance(10_000)
        tick()
        assertEquals(1, uploads.size)
        assertTrue(uploads[0].startsWith("=== "))
        assertTrue(uploads[0].endsWith("===\nHello"))

        // Continued typing: only the new suffix is uploaded.
        advance(60_000)
        typeAll(" world")
        advance(10_000)
        tick()
        assertEquals(2, uploads.size)
        assertEquals(" world", uploads[1])

        // Field cleared + new message: new header, no old contents.
        advance(60_000)
        val beforeNew = text
        text = "Bye"
        appendRaw(dir, typeLine(now, beforeNew, text))
        advance(10_000)
        tick()
        assertEquals(3, uploads.size)
        assertTrue(uploads[2].startsWith("=== "))
        assertTrue(uploads[2].endsWith("===\nBye"))

        // Failed upload keeps pending text; retry sends it once, joined with new typing.
        typeAll("!")
        advance(60_000)
        var failOnce = true
        tick {
            if (failOnce) {
                failOnce = false
                false
            } else {
                uploads += it.readText()
                true
            }
        }
        assertEquals(3, uploads.size)
        typeAll("?")
        advance(10_000)
        tick()
        assertEquals(4, uploads.size)
        assertEquals("!?", uploads[3])

        // A half-written trailing line waits for its newline.
        advance(60_000)
        appendRaw(dir, "$now\t$pkg\t$cls\t$viewId\ttext\t")
        advance(10_000)
        tick()
        assertEquals(4, uploads.size)
        appendRaw(dir, "+\t${text.length}\t0\n")
        text += "+"
        advance(10_000)
        tick()
        assertEquals(5, uploads.size)
        assertEquals("+", uploads[4])

        // Typing stops: the rate-limited tail flushes once at the next eligible tick,
        // then the webhook must stay silent for the whole idle stretch.
        typeAll("z")
        advance(10_000)
        tick() // rate-limited, pending "z" stays buffered
        assertEquals(5, uploads.size)
        advance(60_000)
        tick() // still inside the typing window -> tail flushes
        assertEquals(6, uploads.size)
        assertEquals("z", uploads[5])
        val afterTail = uploads.size
        repeat(12) {
            advance(10_000)
            tick()
        }
        assertEquals(afterTail, uploads.size)

        // After "a good while" idle the pending tail, if any, flushes once and sessions close.
        advance(200_000)
        tick()
        val afterIdleClose = uploads.size
        advance(600_000)
        tick()
        assertEquals(afterIdleClose, uploads.size)

        // Typing resumes after the idle close: continuation only, no header or old content.
        appendRaw(dir, typeLine(now, text, text + "y"))
        text += "y"
        advance(10_000)
        tick()
        assertEquals(afterIdleClose + 1, uploads.size)
        assertEquals("y", uploads.last())
    }

    @Test
    fun full_text_column_heals_stale_baselines_and_hint_clears() {
        val dir = Files.createTempDirectory("bridge-hint-test").toFile()
        val cache = File(dir, "cache").apply { mkdirs() }
        val uploads = ArrayList<String>()
        var now = 2_000_000L
        val ok: (File) -> Boolean = { file ->
            uploads += file.readText()
            true
        }
        fun tick() = TranscriptStreamer.tick(dir, cache, ok, clock = { now })

        fun fullLine(inserted: String, prefix: Int, deleted: Int, fullAfter: String) {
            appendRaw(dir, "$now\t$pkg\t$cls\t$viewId\ttext\t$inserted\t$prefix\t$deleted\t$fullAfter\n")
        }

        // Field gains focus showing its hint; the hint event is a clear, never user text.
        fullLine("", 0, 0, "")
        now += 1_000
        // First real edit reports offsets relative to a stale/coalesced baseline ("l" at 1):
        // the full-text column must still recover the whole "Al" prefix.
        fullLine("l", 1, 0, "Al")
        now += 100
        fullLine("ri", 2, 0, "Alri")
        now += 100
        fullLine("ght", 4, 0, "Alright")
        now += 10_000
        tick()
        assertEquals(1, uploads.size)
        assertTrue(uploads[0].startsWith("=== "))
        assertTrue(uploads[0].endsWith("===\nAlright"))
        assertTrue("Message…" !in uploads[0])

        // Continued typing is suffix-only.
        now += 60_000
        fullLine("!", 7, 0, "Alright!")
        now += 10_000
        tick()
        assertEquals(2, uploads.size)
        assertEquals("!", uploads[1])

        // Hint becomes event text after clearing: logged as clear, not "Message…".
        now += 60_000
        fullLine("Message…", 0, 8, "")
        now += 10_000
        tick()
        assertEquals(2, uploads.size)

        // Next message starts fresh with its own header, no placeholder or old text.
        now += 60_000
        fullLine("B", 0, 0, "Bye")
        now += 10_000
        tick()
        assertEquals(3, uploads.size)
        assertTrue(uploads[2].startsWith("=== "))
        assertTrue(uploads[2].endsWith("===\nBye"))
        assertTrue(uploads.none { "Message…" in it })
    }
}
