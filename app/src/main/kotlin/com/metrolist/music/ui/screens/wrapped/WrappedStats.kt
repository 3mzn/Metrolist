package com.metrolist.music.ui.screens.wrapped

import com.metrolist.lastfm.models.LastFmListen
import com.metrolist.music.db.DatabaseDao
import com.metrolist.music.db.entities.HistoryArtistCredit
import com.metrolist.music.db.entities.HistoryBucket
import com.metrolist.music.db.entities.HistoryEpisodeKey
import com.metrolist.music.db.entities.HistoryStatGroup
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Wrapped statistics snapshot, ported from upstream's HistoryStats (wrappedStatisticsSnapshot):
 * per-song/artist/album aggregates ranked by measured listening time, merged local + YouTube
 * history sources (in SQL), Last.fm scrobbles merged per song/day, precise-time day/hour
 * buckets, and the longest listening session. Fork adaptations: no history_snapshot or
 * blocked-content exclusions (features this fork doesn't have), timestamps are naive local
 * wall times (recorded zone is the wall time itself; utcOffsetMinutes recovers the epoch for
 * session math), and podcast episodes are excluded everywhere (upstream PR #6938).
 */

data class HistoryTotals(
    val playCount: Int,
    val playTimeMs: Long,
)

data class HistoryArtistStatistic(
    val name: String,
    val playCount: Int,
    val playTimeMs: Long,
    val thumbnailUrl: String?,
    val id: String?,
)

data class HistoryAlbumStatistic(
    val album: String,
    val artists: String,
    val thumbnailUrl: String?,
    val playCount: Int,
    val playTimeMs: Long,
    val id: String?,
    val artistNames: List<String>,
) {
    /** Upstream field name for the album title. */
    val name: String get() = album
}

data class HistorySession(
    val startMs: Long,
    val playCount: Int,
    val totalPlayTimeMs: Long,
)

data class WrappedSnapshot(
    val songs: List<HistoryStatGroup>,
    val artists: List<HistoryArtistStatistic>,
    val albums: List<HistoryAlbumStatistic>,
    val totals: HistoryTotals,
    val daily: List<HistoryBucket>,
    val hourly: List<HistoryBucket>,
    val lastFmPlays: Int = 0,
    val lastFmAmbiguousPlays: Int = 0,
    val longestSession: HistorySession? = null,
)

private val WHITESPACE_REGEX = Regex("\\s+")

/** A pause longer than this between plays ends a listening session (upstream SESSION_GAP_MS). */
private const val SESSION_GAP_MS = 15 * 60_000L

private fun HistoryStatGroup.creditNames(credits: Map<String, List<HistoryArtistCredit>>): List<String> =
    credits[songId].orEmpty().map { it.name }.map(String::trim).filter(String::isNotBlank).distinct()
        .ifEmpty { artists.split(",").map(String::trim).filter(String::isNotBlank) }

private fun HistoryStatGroup.credits(
    metadata: Map<String, List<HistoryArtistCredit>>,
): List<HistoryArtistCredit> =
    metadata[songId].orEmpty().map { credit ->
        if (credit.id.startsWith("LH:") || credit.id.startsWith("LA") || credit.id == "unknown") {
            credit.copy(id = "history-artist:${credit.name}")
        } else {
            credit
        }
    }.ifEmpty {
        creditNames(metadata).map { HistoryArtistCredit(songId, "history-artist:$it", it, null) }
    }

private fun artistStatistics(
    groups: List<HistoryStatGroup>,
    artistMetadata: List<HistoryArtistCredit>,
): List<HistoryArtistStatistic> {
    val metadata = artistMetadata.groupBy { it.songId }
    return groups
        .flatMap { group -> group.credits(metadata).distinctBy { it.id }.map { it to group } }
        .groupBy { it.first.id }
        .map { (id, plays) ->
            HistoryArtistStatistic(
                plays.first().first.name,
                plays.sumOf { it.second.playCount },
                plays.sumOf { it.second.playTimeMs },
                plays.firstNotNullOfOrNull { it.first.thumbnailUrl } ?: plays.first().second.thumbnailUrl,
                id.takeUnless { it.startsWith("history-artist:") || it.startsWith("LA") },
            )
        }.sortedByDescending { it.playCount }
}

private fun albumStatistics(
    groups: List<HistoryStatGroup>,
    credits: Map<String, List<String>>,
): List<HistoryAlbumStatistic> =
    groups
        .filter { !it.album.isNullOrBlank() }
        .groupBy { it.albumId to it.album.takeIf { _ -> it.albumId == null } }
        .values
        .flatMap { albumGroups ->
            if (albumGroups.first().albumId != null) return@flatMap listOf(albumGroups)
            val leads = albumGroups.map { it.creditNamesById(credits).firstOrNull() ?: it.artists }.toSet()
            val aliases =
                leads.associateWith { lead ->
                    var end = lead.indexOf(", ")
                    while (end >= 0 && lead.substring(0, end) !in leads) end = lead.indexOf(", ", end + 2)
                    if (end >= 0) lead.substring(0, end) else lead
                }
            albumGroups.groupBy { aliases.getValue(it.creditNamesById(credits).firstOrNull() ?: it.artists) }.values
        }.map { plays ->
            val latest = plays.first()
            HistoryAlbumStatistic(
                requireNotNull(latest.album),
                latest.creditNamesById(credits).joinToString(", "),
                latest.thumbnailUrl,
                plays.sumOf { it.playCount },
                plays.sumOf { it.playTimeMs },
                // Foreign backups can carry release IDs that aren't YouTube browse IDs.
                id = latest.albumId?.takeIf { it.isAlbumBrowseId() || it.startsWith("FEmusic_library_privately_owned_release") },
                artistNames = latest.creditNamesById(credits),
            )
        }.sortedByDescending { it.playCount }

private fun HistoryStatGroup.creditNamesById(credits: Map<String, List<String>>): List<String> =
    credits[songId]?.map(String::trim)?.filter(String::isNotBlank)?.distinct()
        ?: artists.split(",").map(String::trim).filter(String::isNotBlank)

private data class LastFmMerge(
    val groups: List<HistoryStatGroup>,
    val included: Int,
    val ambiguous: Int,
    val includedPlays: List<Pair<String, Long>>,
)

private fun md5Hex(value: String): String =
    MessageDigest.getInstance("MD5").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

/**
 * Merges Last.fm scrobbles into stored groups (upstream mergeLastFmHistory, fork-adapted):
 * per normalized title+artist identity, scrobbles matching exactly one stored song add only
 * the plays beyond the stored count for that song/day; unmatched identities become synthetic
 * groups with zero measured time; ambiguous identities are counted and skipped. Scrobbles of
 * known podcast episodes are skipped entirely (upstream PR #6938).
 */
private fun mergeLastFmHistory(
    stored: List<HistoryStatGroup>,
    listens: List<LastFmListen>,
    metadata: List<HistoryArtistCredit>,
    dailyCounts: Map<String, Int>,
    episodeKeys: List<HistoryEpisodeKey>,
): LastFmMerge {
    if (listens.isEmpty()) return LastFmMerge(stored, 0, 0, emptyList())

    fun normalize(value: String) = value.trim().lowercase().replace(WHITESPACE_REGEX, " ")
    fun key(title: String, artist: String) = normalize(title) to normalize(artist)

    val names = metadata.groupBy({ it.songId }, { it.name })
    val episodeIdentities =
        episodeKeys.flatMap { episode ->
            val episodeNames = episode.artists.split(",").map(String::trim).filter(String::isNotBlank)
                .ifEmpty { listOf(episode.artists) }
            episodeNames.map { key(episode.title, it) }
        }.toSet()

    val albums =
        stored
            .filter { it.albumId != null && !it.album.isNullOrBlank() }
            .flatMap { group -> (group.creditNamesById(names) + group.artists).map { key(checkNotNull(group.album), it) to group.albumId } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, ids) -> ids.distinct().singleOrNull() }

    fun keys(group: HistoryStatGroup) = (group.creditNamesById(names) + group.artists).map { key(group.title, it) }
    val candidates = stored.flatMap { group -> keys(group).map { it to group } }.groupBy({ it.first }, { it.second })

    val zone = ZoneId.systemDefault()
    fun day(timestampMs: Long): LocalDate =
        Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate()

    val result = stored.toMutableList()
    val resolved = mutableMapOf<String, Pair<HistoryStatGroup, MutableList<LastFmListen>>>()
    var included = 0
    var ambiguous = 0
    val includedPlays = mutableListOf<Pair<String, Long>>()
    for ((identity, tracks) in listens.groupBy { key(it.title, it.artist) }) {
        if (identity in episodeIdentities) continue
        val matches = candidates[identity].orEmpty().distinctBy { it.songId }
        if (matches.size > 1) {
            ambiguous += tracks.size
            continue
        }
        included += tracks.size
        val latest = tracks.maxBy { it.timestampMs }
        val template =
            matches.singleOrNull() ?: HistoryStatGroup(
                songId = "lastfm:${md5Hex(Json.encodeToString(listOf(identity.first, identity.second)))}",
                title = latest.title,
                artists = latest.artist,
                album = latest.album,
                albumId = latest.album?.let { albums[key(it, latest.artist)] },
                thumbnailUrl = latest.thumbnail,
                duration = null,
                playCount = 0,
                playTimeMs = 0,
                measuredPlayCount = 0,
                lastEventId = -1,
                lastPlayedAt = Instant.ofEpochMilli(latest.timestampMs).atZone(zone).toLocalDateTime(),
            )
        resolved.getOrPut(template.songId) { template to mutableListOf() }.second.addAll(tracks)
        includedPlays += tracks.map { template.songId to it.timestampMs }
    }
    for ((template, tracks) in resolved.values) {
        for ((date, plays) in tracks.groupBy { day(it.timestampMs) }) {
            val extra = (plays.size - (dailyCounts["${template.songId} $date"] ?: 0)).coerceAtLeast(0)
            if (extra > 0) {
                val added = plays.sortedByDescending { it.timestampMs }.take(extra)
                for ((album, albumPlays) in added.groupBy { it.album }) {
                    val latest = albumPlays.maxBy { it.timestampMs }
                    result +=
                        template.copy(
                            album = album,
                            albumId = album?.let { albums[key(it, latest.artist)] },
                            thumbnailUrl =
                                latest.thumbnail ?: template.thumbnailUrl.takeIf {
                                    album?.let(::normalize) == template.album?.let(::normalize)
                                },
                            playCount = albumPlays.size,
                            playTimeMs = 0,
                            measuredPlayCount = 0,
                            lastPlayedAt = Instant.ofEpochMilli(latest.timestampMs).atZone(zone).toLocalDateTime(),
                        )
                }
            }
        }
    }
    return LastFmMerge(result.sortedByDescending { it.lastPlayedAt }, included, ambiguous, includedPlays)
}

/**
 * Local day buckets for Wrapped from precise-time plays, plus Last.fm extras beyond the stored
 * per-song/day count (upstream wrappedDays; fork matching uses the recorded wall day).
 */
private fun wrappedDays(
    storedBuckets: List<HistoryBucket>,
    scrobbles: List<Pair<String, Long>>,
): List<HistoryBucket> {
    val zone = ZoneId.systemDefault()
    val days = mutableMapOf<String, Int>()
    val storedPlays = mutableMapOf<String, Int>()
    for (bucket in storedBuckets) {
        val day = bucket.bucket.substringAfterLast(' ')
        days[day] = (days[day] ?: 0) + bucket.playCount
        storedPlays[bucket.bucket] = (storedPlays[bucket.bucket] ?: 0) + bucket.playCount
    }
    val scrobbled =
        scrobbles.groupingBy { (songId, time) -> "$songId ${Instant.ofEpochMilli(time).atZone(zone).toLocalDate()}" }
    for ((key, plays) in scrobbled.eachCount()) {
        val extra = plays - (storedPlays[key] ?: 0)
        if (extra > 0) {
            val day = key.substringAfterLast(' ')
            days[day] = (days[day] ?: 0) + extra
        }
    }
    return days.entries.sortedBy { it.key }.map { HistoryBucket(it.key, it.value) }
}

/** Epoch ms of a stored naive-local timestamp, using its recorded UTC offset when known. */
private fun epochMsOf(timestamp: LocalDateTime, utcOffsetMinutes: Int?): Long {
    val naiveEpochMs = timestamp.toEpochSecond(ZoneOffset.UTC) * 1000
    val offsetMinutes =
        utcOffsetMinutes
            ?: ZoneId.systemDefault().rules
                .getOffset(Instant.ofEpochMilli(naiveEpochMs)).totalSeconds / 60
    return naiveEpochMs - offsetMinutes * 60_000L
}

/** Finds the session with the most measured listening time, splitting plays at pauses longer than [SESSION_GAP_MS]. */
private fun longestSession(plays: List<com.metrolist.music.db.entities.HistoryPlay>): HistorySession? {
    data class TimedPlay(val epochMs: Long, val playTime: Long)

    val sessions = mutableListOf<MutableList<TimedPlay>>()
    for (play in plays) {
        val timed = TimedPlay(epochMsOf(play.timestamp, play.utcOffsetMinutes), play.playTime)
        val previous = sessions.lastOrNull()?.last()
        // Plays are recorded when they finish, so a play started its listening time before its timestamp.
        if (previous == null || timed.epochMs - timed.playTime - previous.epochMs > SESSION_GAP_MS) {
            sessions += mutableListOf(timed)
        } else {
            sessions.last() += timed
        }
    }
    return sessions
        .maxByOrNull { session -> session.sumOf { it.playTime } }
        ?.let { session ->
            HistorySession(
                session.first().let { it.epochMs - it.playTime },
                session.size,
                session.sumOf { it.playTime },
            )
        }
}

/**
 * Builds the full Wrapped snapshot for [from]..[to] (naive local bounds). [lastFm] listens are
 * merged with the upstream per-song/day de-duplication; pass an empty list when Last.fm is not
 * connected/available.
 */
suspend fun DatabaseDao.wrappedSnapshot(
    from: LocalDateTime,
    to: LocalDateTime,
    excludeVideos: Boolean,
    lastFm: List<LastFmListen> = emptyList(),
): WrappedSnapshot {
    val stored = historyStatGroups(from, to, excludeVideos)
    val storedIds = stored.map { it.songId }.distinct()
    val metadata =
        storedIds.chunked(500).flatMap { historyArtistCredits(it) }
    val dailyCounts =
        if (lastFm.isEmpty()) {
            emptyMap()
        } else {
            historySongDayCounts(from, to, excludeVideos).associate { it.bucket to it.playCount }
        }
    val episodeKeys = if (lastFm.isEmpty()) emptyList() else historyEpisodeKeys()
    val merged = mergeLastFmHistory(stored, lastFm, metadata, dailyCounts, episodeKeys)
    val groups = merged.groups

    val songs =
        groups
            .groupBy { it.songId }
            .values
            .map { plays ->
                plays.maxBy { it.lastPlayedAt }.copy(
                    thumbnailUrl = plays.sortedByDescending { it.lastPlayedAt }.firstNotNullOfOrNull { it.thumbnailUrl },
                    playCount = plays.sumOf { it.playCount },
                    playTimeMs = plays.sumOf { it.playTimeMs },
                    measuredPlayCount = plays.sumOf { it.measuredPlayCount },
                )
            }.sortedWith(compareByDescending<HistoryStatGroup> { it.playCount }.thenByDescending { it.lastPlayedAt })
            .sortedByDescending { it.playTimeMs }

    val creditsBySong = metadata.groupBy({ it.songId }, { it.name })
    val artists = artistStatistics(groups, metadata).sortedByDescending { it.playTimeMs }
    val albums = albumStatistics(groups, creditsBySong).sortedByDescending { it.playTimeMs }

    return WrappedSnapshot(
        songs = songs,
        artists = artists,
        albums = albums,
        totals = HistoryTotals(groups.sumOf { it.playCount }, groups.sumOf { it.playTimeMs }),
        daily = wrappedDays(historyWrappedDayBuckets(from, to, excludeVideos), merged.includedPlays),
        hourly = historyHourlyBuckets(from, to, excludeVideos),
        lastFmPlays = merged.included,
        lastFmAmbiguousPlays = merged.ambiguous,
        longestSession = longestSession(historySessionPlays(from, to, excludeVideos)),
    )
}
