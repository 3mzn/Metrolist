package com.metrolist.music.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.metrolist.lastfm.models.LastFmListen
import com.metrolist.music.db.entities.ArtistEntity
import com.metrolist.music.db.entities.Event
import com.metrolist.music.db.entities.SongArtistMap
import com.metrolist.music.db.entities.SongEntity
import com.metrolist.music.ui.screens.wrapped.wrappedSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/**
 * Upstream #18 snapshot semantics on a real in-memory Room DB: local/YouTube source merging
 * per song/day, episode exclusion (flag + legacy MPSP album), precise-time hour/day buckets,
 * Last.fm de-duplication extras, and longest-session chaining.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WrappedSnapshotTest {
    private lateinit var database: InternalDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        seed()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun seed() {
        val inLibrary = LocalDateTime.of(2026, 1, 1, 0, 0)
        database.runInTransaction {
            database.dao.insert(SongEntity(id = "s1", title = "Song One", inLibrary = inLibrary, isDownloaded = true))
            database.dao.insert(SongEntity(id = "s2", title = "Episode One", inLibrary = inLibrary, isEpisode = true))
            database.dao.insert(SongEntity(id = "s3", title = "Legacy Episode", albumId = "MPSP123", inLibrary = inLibrary))
            database.dao.insert(SongEntity(id = "s4", title = "Video Song", inLibrary = inLibrary, isVideo = true))
            database.dao.insert(ArtistEntity(id = "UCa1", name = "Artist One"))
            database.dao.insert(ArtistEntity(id = "UCa2", name = "Artist Two"))
            database.dao.insert(SongArtistMap(songId = "s1", artistId = "UCa1", position = 0))
            database.dao.insert(SongArtistMap(songId = "s4", artistId = "UCa2", position = 0))
            database.dao.insert(SongArtistMap(songId = "s2", artistId = "UCa1", position = 0))

            fun local(songId: String, dateTime: LocalDateTime, playTime: Long) {
                database.dao.insert(
                    Event(
                        songId = songId,
                        timestamp = dateTime,
                        playTime = playTime,
                        playTimeKnown = true,
                        source = "LOCAL",
                        utcOffsetMinutes = -300,
                    ),
                )
            }

            fun youtube(songId: String, dateTime: LocalDateTime, order: Int) {
                database.dao.insert(
                    Event(
                        songId = songId,
                        timestamp = dateTime,
                        playTime = 0,
                        playTimeKnown = false,
                        source = "YOUTUBE",
                        remoteDateLabel = "This week",
                        remoteOrder = order,
                        remoteSynced = true,
                        remoteAccountKey = "account",
                    ),
                )
            }

            // s1 local: Jan 1 session pair (10:00, 10:05) + Jan 3 single.
            local("s1", LocalDateTime.of(2026, 1, 1, 10, 0), 60_000)
            local("s1", LocalDateTime.of(2026, 1, 1, 10, 5), 60_000)
            local("s1", LocalDateTime.of(2026, 1, 3, 9, 0), 30_000)
            // s1 YouTube: Jan 1 x1 (covered by 2 local that day -> dropped by merge), Jan 2 x2 (kept).
            youtube("s1", LocalDateTime.of(2026, 1, 1, 0, 0), -1)
            youtube("s1", LocalDateTime.of(2026, 1, 2, 0, 0), -1)
            youtube("s1", LocalDateTime.of(2026, 1, 2, 0, 0), -2)
            // Episodes (flagged + legacy MPSP) and a video.
            local("s2", LocalDateTime.of(2026, 1, 2, 12, 0), 999_999)
            local("s3", LocalDateTime.of(2026, 1, 2, 13, 0), 500_000)
            local("s4", LocalDateTime.of(2026, 1, 4, 8, 0), 20_000)
        }
    }

    private val lastFm =
        listOf(
            // s1 on Jan 1: 3 scrobbles vs 2 stored precise plays -> +1 day extra.
            LastFmListen("Song One", "Artist One", null, epochMs("2026-01-01T15:00:00Z"), null),
            LastFmListen("Song One", "Artist One", null, epochMs("2026-01-01T16:00:00Z"), null),
            LastFmListen("Song One", "Artist One", null, epochMs("2026-01-01T17:00:00Z"), null),
            // s1 on Jan 4 (no stored plays that day in the precise buckets' matching): +1.
            LastFmListen("Song One", "Artist One", null, epochMs("2026-01-04T15:00:00Z"), null),
            // Episode scrobble: must be skipped entirely.
            LastFmListen("Episode One", "Artist One", null, epochMs("2026-01-02T15:00:00Z"), null),
            // Unknown song: synthetic group, +2 on Jan 5.
            LastFmListen("Ghost Song", "Ghost Artist", null, epochMs("2026-01-05T15:00:00Z"), null),
            LastFmListen("Ghost Song", "Ghost Artist", null, epochMs("2026-01-05T16:00:00Z"), null),
        )

    private fun epochMs(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun snapshot(excludeVideos: Boolean = true) = runBlocking {
        database.dao.wrappedSnapshot(
            from = LocalDateTime.of(2026, 1, 1, 0, 0),
            to = LocalDateTime.of(2026, 1, 31, 23, 59),
            excludeVideos = excludeVideos,
            lastFm = lastFm,
        )
    }

    @Test
    fun `merged groups dedupe youtube copies per day and exclude episodes and videos`() {
        val snapshot = snapshot()
        val s1 = snapshot.songs.single { it.songId == "s1" }
        // Stored: local 3 + YouTube Jan 2 x2 kept (Jan 1 copy dropped, below local count that day).
        // Last.fm extras add 2 more plays (Jan 1 beyond stored, Jan 4 unmatched day) with no measured time.
        assertEquals(7, s1.playCount)
        assertEquals(150_000L, s1.playTimeMs)
        assertEquals(3, s1.measuredPlayCount)
        assertTrue(snapshot.songs.none { it.songId == "s2" || it.songId == "s3" || it.songId == "s4" })

        // Totals: s1 merged rows (5 stored + 2 last.fm extras) + synthetic ghost group (2).
        assertEquals(9, snapshot.totals.playCount)
        assertEquals(150_000L, snapshot.totals.playTimeMs)
        assertEquals(6, snapshot.lastFmPlays)
        assertEquals(0, snapshot.lastFmAmbiguousPlays)
    }

    @Test
    fun `videos are included when excludeVideos is false`() {
        val snapshot = snapshot(excludeVideos = false)
        val s4 = snapshot.songs.single { it.songId == "s4" }
        assertEquals(1, s4.playCount)
        assertEquals(20_000L, s4.playTimeMs)
    }

    @Test
    fun `wrapped days combine precise local days with lastfm extras only`() {
        val days = snapshot().daily.associate { it.bucket to it.playCount }
        // Jan 1: 2 local precise + 1 last.fm extra. Jan 2: only the episode scrobble (skipped) -> absent.
        // Jan 3: 1 local. Jan 4: 1 last.fm extra. Jan 5: 2 ghost scrobbles.
        assertEquals(mapOf("2026-01-01" to 3, "2026-01-03" to 1, "2026-01-04" to 1, "2026-01-05" to 2), days)
    }

    @Test
    fun `hourly buckets use precise local plays only`() {
        val hours = snapshot(excludeVideos = false).hourly.associate { it.bucket to it.playCount }
        // s1 local: 10:00 + 10:05 -> hour 10 x2; Jan 3 09:00 -> hour 09 x1. s4 video: 08:00 -> hour 08 x1.
        // YouTube grouped plays (midnight rows) never enter hourly.
        assertEquals(mapOf("08" to 1, "09" to 1, "10" to 2), hours)
    }

    @Test
    fun `longest session chains plays within 15 minutes of estimated start`() {
        val session = snapshot().longestSession
        assertNotNull(session)
        // Jan 1 pair: starts 09:59 local (UTC-5) = 14:59Z, total 120s over 2 plays.
        assertEquals(Instant.parse("2026-01-01T14:59:00Z").toEpochMilli(), session!!.startMs)
        assertEquals(120_000L, session.totalPlayTimeMs)
        assertEquals(2, session.playCount)
    }

    @Test
    fun `artists rank by measured listening time`() {
        val artists = snapshot().artists
        // UCa1 first by measured time; the synthetic Last.fm ghost artist (no measured
        // playback, no catalog id) ranks after it.
        assertEquals(listOf("UCa1", null), artists.map { it.id })
        assertEquals(150_000L, artists.first().playTimeMs)
        assertEquals(7, artists.first().playCount)
    }

    @Test
    fun `youtube history date labels parse to period starts`() {
        val zone = ZoneId.of("America/New_York")
        val now = LocalDateTime.of(2026, 12, 28, 12, 0).atZone(zone).toInstant().toEpochMilli()

        val today = parseYouTubeHistoryDate("Today", now, Locale.ENGLISH, zone)
        assertEquals(LocalDateTime.of(2026, 12, 28, 0, 0).atZone(zone).toInstant().toEpochMilli(), today?.startMs)

        val yesterday = parseYouTubeHistoryDate("Yesterday", now, Locale.ENGLISH, zone)
        assertEquals(LocalDateTime.of(2026, 12, 27, 0, 0).atZone(zone).toInstant().toEpochMilli(), yesterday?.startMs)

        // Dec 28 2026 is a Monday; with en-GB (Monday week start) "Last week" starts Monday Dec 21.
        val lastWeek = parseYouTubeHistoryDate("Last week", now, Locale.UK, zone)
        assertEquals(LocalDateTime.of(2026, 12, 21, 0, 0).atZone(zone).toInstant().toEpochMilli(), lastWeek?.startMs)

        val december = parseYouTubeHistoryDate("December 2026", now, Locale.ENGLISH, zone)
        assertEquals(LocalDateTime.of(2026, 12, 1, 0, 0).atZone(zone).toInstant().toEpochMilli(), december?.startMs)
    }
}
