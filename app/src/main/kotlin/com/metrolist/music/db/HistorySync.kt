package com.metrolist.music.db

import android.icu.text.DateIntervalFormat
import android.icu.text.DateTimePatternGenerator
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeDateTimeUnit
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import android.icu.util.DateInterval
import android.icu.util.TimeZone
import android.os.Build
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.music.db.entities.AlbumEntity
import com.metrolist.music.db.entities.ArtistEntity
import com.metrolist.music.db.entities.Event
import com.metrolist.music.db.entities.SongAlbumMap
import com.metrolist.music.db.entities.SongArtistMap
import com.metrolist.music.db.entities.SongEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs

/**
 * YouTube-history storage for Wrapped statistics, adapted from upstream's HistoryStore:
 * fetched history entries become event rows with source YOUTUBE, zero/unmeasured playTime and
 * the remote date-group label, matched against existing rows by feedback token first and by
 * song/day/remote-order second so re-syncs update instead of duplicating. Fork adaptations:
 * timestamps are naive local wall times (the parsed period start in the current zone), there
 * is no history_snapshot table (song rows are upserted instead), and the single fork account
 * is identified by a hash of the current YouTube cookie.
 */

data class RemoteHistoryDate(
    val startMs: Long,
    val label: String,
)

data class HistorySyncRow(
    val id: Long,
    val songId: String,
    val timestamp: LocalDateTime,
    val source: String,
    val remoteOrder: Int,
    val remoteFeedbackToken: String?,
    val remoteSynced: Boolean,
    val remoteAccountKey: String?,
    val remoteDateLabel: String?,
    val playTimeKnown: Boolean,
)

enum class HistorySyncOutcome {
    SKIPPED,
    UNCHANGED,
    UPDATED,
    FAILED,
}

internal enum class HistoryDateUnit(
    val durationMs: Long,
) {
    SECOND(1_000L),
    MINUTE(60_000L),
    HOUR(3_600_000L),
    DAY(86_400_000L),
    WEEK(7 * 86_400_000L),
    MONTH(30 * 86_400_000L),
    YEAR(365 * 86_400_000L),
}

private fun historyRelativeDateFormatter(locale: Locale): (Double, HistoryDateUnit, Boolean) -> String {
    val formatter = RelativeDateTimeFormatter.getInstance(locale)
    return { amount, unit, numeric ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val relativeUnit = RelativeDateTimeUnit.valueOf(unit.name)
            if (numeric) formatter.formatNumeric(amount, relativeUnit) else formatter.format(amount, relativeUnit)
        } else {
            formatLegacyRelativeDate(formatter, amount, unit, numeric)
        }
    }
}

private fun formatLegacyRelativeDate(
    formatter: RelativeDateTimeFormatter,
    amount: Double,
    unit: HistoryDateUnit,
    numeric: Boolean,
): String {
    if (!numeric) {
        if (unit == HistoryDateUnit.SECOND && amount == 0.0) return formatter.format(Direction.PLAIN, AbsoluteUnit.NOW)
        val absoluteUnit =
            when (unit) {
                HistoryDateUnit.DAY -> AbsoluteUnit.DAY
                HistoryDateUnit.WEEK -> AbsoluteUnit.WEEK
                HistoryDateUnit.MONTH -> AbsoluteUnit.MONTH
                HistoryDateUnit.YEAR -> AbsoluteUnit.YEAR
                else -> null
            }
        val direction =
            when (amount) {
                -2.0 -> Direction.LAST_2
                -1.0 -> Direction.LAST
                0.0 -> Direction.THIS
                1.0 -> Direction.NEXT
                2.0 -> Direction.NEXT_2
                else -> null
            }
        if (absoluteUnit != null && direction != null) formatter.format(direction, absoluteUnit)?.let { return it }
    }
    val relativeUnit =
        when (unit) {
            HistoryDateUnit.SECOND -> RelativeUnit.SECONDS
            HistoryDateUnit.MINUTE -> RelativeUnit.MINUTES
            HistoryDateUnit.HOUR -> RelativeUnit.HOURS
            HistoryDateUnit.DAY -> RelativeUnit.DAYS
            HistoryDateUnit.WEEK -> RelativeUnit.WEEKS
            HistoryDateUnit.MONTH -> RelativeUnit.MONTHS
            HistoryDateUnit.YEAR -> RelativeUnit.YEARS
        }
    return formatter.format(abs(amount), if (amount < 0) Direction.LAST else Direction.NEXT, relativeUnit)
}

private fun historyYearMonthPattern(locale: Locale): String =
    DateTimePatternGenerator.getInstance(locale).getBestPattern("yMMMM")

private fun historyDateRangeLabel(
    start: Long,
    end: Long,
    locale: Locale,
    zone: String,
): String = DateIntervalFormat.getInstance("yMMMd", locale).apply { timeZone = TimeZone.getTimeZone(zone) }.format(DateInterval(start, end))

/** Ported from upstream's JVM parseHistoryDate (androidMain formatter actuals inlined). */
internal fun parseYouTubeHistoryDate(
    playedText: String,
    nowMs: Long,
    locale: Locale,
    zone: ZoneId = ZoneId.systemDefault(),
): RemoteHistoryDate? {
    fun normalize(text: String) =
        text
            .trim()
            .lowercase(locale)
            .replace('\u00a0', ' ')
            .replace('\u202f', ' ')
    val text = normalize(playedText)
    val monthText = text.map { char -> char.digitToIntOrNull()?.let { '0' + it } ?: char }.joinToString("")
    if (text.isEmpty()) return null
    val format = historyRelativeDateFormatter(locale)
    val headings =
        listOf(
            0L to HistoryDateUnit.SECOND,
            0L to HistoryDateUnit.DAY,
            -1L to HistoryDateUnit.DAY,
            -2L to HistoryDateUnit.DAY,
            0L to HistoryDateUnit.WEEK,
            -1L to HistoryDateUnit.WEEK,
            0L to HistoryDateUnit.MONTH,
            -1L to HistoryDateUnit.MONTH,
            0L to HistoryDateUnit.YEAR,
            -1L to HistoryDateUnit.YEAR,
        )
    val relative =
        headings.firstOrNull { (amount, unit) -> normalize(format(amount.toDouble(), unit, false)) == text }
            ?: run {
                val count =
                    Regex("""\p{N}+""")
                        .find(text)
                        ?.value
                        ?.map { it.digitToIntOrNull() ?: return null }
                        ?.joinToString("")
                        ?.toLongOrNull()
                HistoryDateUnit.entries
                    .firstOrNull { unit ->
                        count != null && count > 0 && count <= nowMs / unit.durationMs &&
                            normalize(format(-count.toDouble(), unit, true)) == text
                    }?.let { -checkNotNull(count) to it }
            }
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val (start, end, unit) =
        if (relative != null) {
            val (amount, unit) = relative
            val startDate =
                when (unit) {
                    HistoryDateUnit.SECOND, HistoryDateUnit.MINUTE, HistoryDateUnit.HOUR -> {
                        Instant.ofEpochMilli(nowMs + amount * unit.durationMs).atZone(zone).toLocalDate()
                    }

                    HistoryDateUnit.DAY -> today.plusDays(amount)
                    HistoryDateUnit.WEEK -> {
                        today.with(TemporalAdjusters.previousOrSame(WeekFields.of(locale).firstDayOfWeek)).plusWeeks(amount)
                    }

                    HistoryDateUnit.MONTH -> today.withDayOfMonth(1).plusMonths(amount)
                    HistoryDateUnit.YEAR -> today.withDayOfYear(1).plusYears(amount)
                }
            val endDate =
                when (unit) {
                    HistoryDateUnit.WEEK -> startDate.plusWeeks(1).minusDays(1)
                    HistoryDateUnit.MONTH -> startDate.plusMonths(1).minusDays(1)
                    HistoryDateUnit.YEAR -> startDate.plusYears(1).minusDays(1)
                    else -> startDate
                }
            Triple(startDate, endDate, unit)
        } else {
            val month =
                sequenceOf(historyYearMonthPattern(locale), "MMMM uuuu", "LLLL uuuu")
                    .mapNotNull { pattern ->
                        runCatching {
                            YearMonth.parse(
                                monthText,
                                DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(locale),
                            )
                        }.getOrNull()
                    }.firstOrNull() ?: return null
            Triple(month.atDay(1), month.atEndOfMonth(), HistoryDateUnit.MONTH)
        }
    val startMs = start.atStartOfDay(zone).toInstant().toEpochMilli()
    if (startMs !in 1..nowMs) return null
    val label =
        when (unit) {
            HistoryDateUnit.MONTH -> DateTimeFormatter.ofPattern(historyYearMonthPattern(locale), locale).format(start)
            else -> historyDateRangeLabel(startMs, end.atStartOfDay(zone).toInstant().toEpochMilli(), locale, zone.id)
        }
    return RemoteHistoryDate(startMs, label)
}

private fun md5Hex(value: String): String =
    MessageDigest.getInstance("MD5").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

/** Matches incoming YouTube history entries to existing rows (upstream HistorySyncIndex, snapshot-free). */
internal class HistorySyncIndex(
    rows: List<HistorySyncRow>,
    incomingTokens: Set<String>,
) {
    private val tokens = mutableMapOf<String, HistorySyncRow>()
    private val days = mutableMapOf<Pair<String, LocalDate>, MutableMap<Long, HistorySyncRow>>()
    private val matchedIds = mutableSetOf<Long>()
    private val reservedIds = rows.filter { it.remoteFeedbackToken in incomingTokens }.mapTo(hashSetOf()) { it.id }

    init {
        rows.forEach(::add)
    }

    fun match(
        token: String?,
        songId: String,
        day: LocalDate,
        remoteOrder: Int,
    ): HistorySyncRow? {
        val exact = token?.takeIf(String::isNotBlank)?.let(tokens::get)
        val candidates = days[songId to day]?.values.orEmpty().filter { it.id !in matchedIds && it.id !in reservedIds }
        return (exact ?: candidates.firstOrNull { it.remoteOrder == remoteOrder } ?: candidates.firstOrNull())
            ?.also { matchedIds.add(it.id) }
    }

    fun markInserted(row: HistorySyncRow) {
        add(row)
        matchedIds.add(row.id)
    }

    fun add(row: HistorySyncRow) {
        row.remoteFeedbackToken?.takeIf(String::isNotBlank)?.let { token ->
            val previous = tokens[token]
            if (previous == null || (previous.playTimeKnown && !row.playTimeKnown) || previous.id == row.id) tokens[token] = row
        }
        if (row.source == "YOUTUBE") {
            val key = row.songId to row.timestamp.toLocalDate()
            days.getOrPut(key) { mutableMapOf() }[row.id] = row
        }
    }

    fun update(
        row: HistorySyncRow,
        date: RemoteHistoryDate,
        timestamp: LocalDateTime,
        remoteOrder: Int,
        accountKey: String,
        token: String?,
    ) {
        row.remoteFeedbackToken?.let(tokens::remove)
        if (row.source == "YOUTUBE") {
            val key = row.songId to row.timestamp.toLocalDate()
            val matches = days.getValue(key)
            matches.remove(row.id)
            if (matches.isEmpty()) days.remove(key)
        }
        add(
            row.copy(
                timestamp = timestamp,
                source = "YOUTUBE",
                remoteSynced = true,
                remoteAccountKey = accountKey,
                remoteDateLabel = date.label,
                remoteOrder = remoteOrder,
                remoteFeedbackToken = token,
            ),
        )
    }
}

private val historySyncMutex = Mutex()
private var lastHistorySyncMs = 0L
private var lastHistorySyncAccountKey: String? = null

/**
 * Refreshes stored YouTube-history plays (upstream refreshYouTubeHistory). Returns SKIPPED when
 * sync is disabled (caller passes [syncEnabled] = ytmSync && !pauseListenHistory, upstream's
 * gate), signed out, or throttled (5 minutes per account); FAILED when the fetch is incomplete,
 * in which case nothing is applied.
 */
suspend fun MusicDatabase.refreshYouTubeHistory(syncEnabled: Boolean): HistorySyncOutcome =
    historySyncMutex.withLock {
        if (!syncEnabled) return@withLock HistorySyncOutcome.SKIPPED
        val cookie = YouTube.cookie?.takeIf(String::isNotBlank) ?: return@withLock HistorySyncOutcome.SKIPPED
        val accountKey = md5Hex(cookie)
        val now = System.currentTimeMillis()
        if (accountKey == lastHistorySyncAccountKey && now - lastHistorySyncMs < 5 * 60_000L) {
            return@withLock HistorySyncOutcome.SKIPPED
        }

        fun requireCurrentAccount() {
            if (YouTube.cookie != cookie) {
                throw CancellationException("History account changed")
            }
        }

        val (sections, complete) =
            YouTube.musicHistoryComplete().getOrNull() ?: return@withLock HistorySyncOutcome.FAILED
        requireCurrentAccount()
        if (!complete) return@withLock HistorySyncOutcome.FAILED

        val locale = Locale.forLanguageTag(YouTube.locale.hl)
        val zone = ZoneId.systemDefault()
        val dates = mutableMapOf<String, RemoteHistoryDate?>()
        var globalIndex = 0
        val entries =
            sections.flatMap { section ->
                section.songs.map { song ->
                    val date = dates.getOrPut(section.title) { parseYouTubeHistoryDate(section.title, now, locale, zone) }
                    Triple(song, date, -globalIndex++)
                }
            }

        var changed = false
        withTransaction {
            // Build the match index: rows owning incoming tokens, plus this period's YouTube rows by day.
            val rows = mutableMapOf<Long, HistorySyncRow>()
            val incomingTokens = entries.mapNotNull { it.first.historyRemoveToken }.distinct()
            incomingTokens.chunked(400).forEach { chunk ->
                historyEventsByTokens(chunk).forEach { rows[it.id] = it }
            }
            entries
                .filter { it.second != null && it.second!!.startMs > 0 }
                .groupBy { Instant.ofEpochMilli(it.second!!.startMs).atZone(zone).toLocalDate() }
                .forEach { (day, dayEntries) ->
                    val from = day.atStartOfDay()
                    val to = day.plusDays(1).atStartOfDay()
                    dayEntries.map { it.first.id }.distinct().chunked(500).forEach { ids ->
                        historyYouTubeRows(from, to, ids, accountKey).forEach { rows[it.id] = it }
                    }
                }
            val index =
                HistorySyncIndex(
                    rows.values.sortedWith(
                        compareByDescending<HistorySyncRow> { it.timestamp }.thenByDescending { it.remoteOrder }.thenByDescending { it.id },
                    ),
                    incomingTokens.toSet(),
                )

            for ((song, date, remoteOrder) in entries) {
                requireCurrentAccount()
                if (applyYouTubeHistoryEntry(song, date, remoteOrder, accountKey, zone, index)) changed = true
            }
            requireCurrentAccount()
        }

        lastHistorySyncMs = System.currentTimeMillis()
        lastHistorySyncAccountKey = accountKey
        if (changed) HistorySyncOutcome.UPDATED else HistorySyncOutcome.UNCHANGED
    }

private suspend fun MusicDatabase.applyYouTubeHistoryEntry(
    song: SongItem,
    date: RemoteHistoryDate?,
    remoteOrder: Int,
    accountKey: String,
    zone: ZoneId,
    known: HistorySyncIndex,
): Boolean {
    if (song.id.isBlank() || date == null || date.startMs <= 0L) return false
    val timestamp = Instant.ofEpochMilli(date.startMs).atZone(zone).toLocalDateTime()
    val token = song.historyRemoveToken?.takeIf(String::isNotBlank)
    val existing = known.match(token, song.id, timestamp.toLocalDate(), remoteOrder)
    if (existing != null) {
        if (existing.source != "YOUTUBE") return false
        if (token != null && token != existing.remoteFeedbackToken &&
            eventIdForToken(token)?.let { it != existing.id } == true
        ) {
            return false
        }
        if (existing.timestamp == timestamp && existing.remoteDateLabel == date.label &&
            existing.remoteOrder == remoteOrder && existing.remoteSynced && existing.remoteAccountKey == accountKey &&
            existing.remoteFeedbackToken == token
        ) {
            return false
        }
        updateHistoryEvent(existing.id, timestamp, date.label, remoteOrder, accountKey, token)
        known.update(existing, date, timestamp, remoteOrder, accountKey, token)
        return true
    }
    if (token != null && eventIdForToken(token) != null) return false
    if (songEntity(song.id) == null) {
        insert(
            SongEntity(
                id = song.id,
                title = song.title,
                duration = song.duration ?: -1,
                thumbnailUrl = song.thumbnail,
                albumId = song.album?.id,
                albumName = song.album?.name,
                explicit = song.explicit,
                isEpisode = song.isEpisode,
                isVideo = song.isVideoSong,
            ),
        )
        song.artists.forEachIndexed { position, artist ->
            val artistId = artist.id ?: return@forEachIndexed
            if (artistEntity(artistId) == null) {
                insert(ArtistEntity(id = artistId, name = artist.name))
            }
            insert(SongArtistMap(songId = song.id, artistId = artistId, position = position))
        }
        song.album?.let { album ->
            if (albumEntity(album.id) == null) {
                insert(AlbumEntity(id = album.id, title = album.name, songCount = 0, duration = 0))
            }
            insert(SongAlbumMap(songId = song.id, albumId = album.id, index = 0))
        }
    }
    val id =
        insert(
            Event(
                songId = song.id,
                timestamp = timestamp,
                playTime = 0,
                playTimeKnown = false,
                source = "YOUTUBE",
                utcOffsetMinutes = null,
                remoteDateLabel = date.label,
                remoteOrder = remoteOrder,
                remoteFeedbackToken = token,
                remoteSynced = true,
                remoteAccountKey = accountKey,
            ),
        )
    if (id <= 0) return false
    known.markInserted(
        HistorySyncRow(
            id = id,
            songId = song.id,
            timestamp = timestamp,
            source = "YOUTUBE",
            remoteOrder = remoteOrder,
            remoteFeedbackToken = token,
            remoteSynced = true,
            remoteAccountKey = accountKey,
            remoteDateLabel = date.label,
            playTimeKnown = false,
        ),
    )
    return true
}
