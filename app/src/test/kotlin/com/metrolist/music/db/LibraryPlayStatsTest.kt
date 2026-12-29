package com.metrolist.music.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.metrolist.music.constants.AlbumSortType
import com.metrolist.music.constants.ArtistSortType
import com.metrolist.music.constants.PlaylistSortType
import com.metrolist.music.constants.SongSortType
import com.metrolist.music.db.entities.AlbumEntity
import com.metrolist.music.db.entities.ArtistEntity
import com.metrolist.music.db.entities.Event
import com.metrolist.music.db.entities.PlaylistEntity
import com.metrolist.music.db.entities.PlaylistSongMap
import com.metrolist.music.db.entities.SongAlbumMap
import com.metrolist.music.db.entities.SongArtistMap
import com.metrolist.music.db.entities.SongEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * Upstream #20: play-count / last-played / play-time sorts (unplayed always last) and the
 * all-tracks-downloaded album/playlist filters, exercised against a real in-memory Room DB.
 *
 * Seed shape:
 *  - s1 "Bravo"   liked, downloaded, playTime 1000, events 01-01 + 01-03, album1
 *  - s2 "Alpha"   liked, downloaded, playTime 5000, event 01-05, album1
 *  - s3 "Charlie" liked, playTime 0, no events, album2
 *  - s4 "Delta"   downloaded, playTime 3000, events x3 latest 01-04, album2
 *  - s5 "Echo"    in library, playTime 0, no events, album5 (unplayed album)
 *  - album6 has only s4 via song_album_map; album4 mixes downloaded s1 with s3; album3 is empty.
 *  - pl1 = {s1, s2} (all downloaded), pl2 = {s1, s3}, pl3 = {} — all bookmarked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LibraryPlayStatsTest {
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
            listOf("album1", "album2", "album3", "album4", "album5", "album6").forEach { id ->
                database.dao.insert(
                    AlbumEntity(id = id, title = id, songCount = 2, duration = 100),
                )
            }
            database.dao.insert(
                SongEntity(
                    id = "s1", title = "Bravo", albumId = "album1", liked = true,
                    likedDate = inLibrary, inLibrary = inLibrary, isDownloaded = true,
                    totalPlayTime = 1_000,
                ),
            )
            database.dao.insert(
                SongEntity(
                    id = "s2", title = "Alpha", albumId = "album1", liked = true,
                    likedDate = inLibrary, inLibrary = inLibrary, isDownloaded = true,
                    totalPlayTime = 5_000,
                ),
            )
            database.dao.insert(
                SongEntity(
                    id = "s3", title = "Charlie", albumId = "album2", liked = true,
                    likedDate = inLibrary, inLibrary = inLibrary,
                ),
            )
            database.dao.insert(
                SongEntity(
                    id = "s4", title = "Delta", albumId = "album2", inLibrary = inLibrary,
                    isDownloaded = true, totalPlayTime = 3_000,
                ),
            )
            database.dao.insert(
                SongEntity(
                    id = "s5", title = "Echo", albumId = "album5", inLibrary = inLibrary,
                ),
            )
            // Album membership via map (album page tracks): album4 mixes s1+s3, album6 has s4 only.
            listOf(
                SongAlbumMap(songId = "s1", albumId = "album1", index = 0),
                SongAlbumMap(songId = "s2", albumId = "album1", index = 1),
                SongAlbumMap(songId = "s3", albumId = "album2", index = 0),
                SongAlbumMap(songId = "s4", albumId = "album2", index = 1),
                SongAlbumMap(songId = "s5", albumId = "album5", index = 0),
                SongAlbumMap(songId = "s1", albumId = "album4", index = 0),
                SongAlbumMap(songId = "s3", albumId = "album4", index = 1),
                SongAlbumMap(songId = "s4", albumId = "album6", index = 0),
            ).forEach { database.dao.insert(it) }

            // Artists: UCa1 = {s1, s2} (6000ms), UCa2 = {s4} (3000ms), UCa3 = {s3} (0ms).
            listOf("UCa1", "UCa2", "UCa3").forEach { id ->
                database.dao.insert(ArtistEntity(id = id, name = id))
            }
            listOf(
                SongArtistMap(songId = "s1", artistId = "UCa1", position = 0),
                SongArtistMap(songId = "s2", artistId = "UCa1", position = 0),
                SongArtistMap(songId = "s4", artistId = "UCa2", position = 0),
                SongArtistMap(songId = "s3", artistId = "UCa3", position = 0),
            ).forEach { database.dao.insert(it) }

            fun event(songId: String, day: Int, playTime: Long = 500) {
                database.dao.insert(
                    Event(
                        songId = songId,
                        timestamp = LocalDateTime.of(2026, 1, day, 0, 0),
                        playTime = playTime,
                    ),
                )
            }
            event("s1", 1)
            event("s1", 3)
            event("s2", 5, playTime = 5_000)
            event("s4", 1)
            event("s4", 2)
            event("s4", 4)

            listOf("pl1", "pl2", "pl3").forEach { id ->
                database.dao.insert(
                    PlaylistEntity(id = id, name = id, bookmarkedAt = inLibrary),
                )
            }
            listOf(
                PlaylistSongMap(playlistId = "pl1", songId = "s1", position = 0),
                PlaylistSongMap(playlistId = "pl1", songId = "s2", position = 1),
                PlaylistSongMap(playlistId = "pl2", songId = "s1", position = 0),
                PlaylistSongMap(playlistId = "pl2", songId = "s3", position = 1),
            ).forEach { database.dao.insert(it) }
        }
    }

    private fun songIds(sort: SongSortType, descending: Boolean, likedOnly: Boolean = false): List<String> =
        runBlocking {
            (if (likedOnly) database.dao.likedSongs(sort, descending) else database.dao.songs(sort, descending))
                .first()
                .map { it.id }
        }

    @Test
    fun `songs by play count puts unplayed last in both directions`() {
        assertEquals(listOf("s4", "s1", "s2", "s3", "s5"), songIds(SongSortType.PLAY_COUNT, descending = true))
        assertEquals(listOf("s2", "s1", "s4", "s3", "s5"), songIds(SongSortType.PLAY_COUNT, descending = false))
    }

    @Test
    fun `songs by last played puts unplayed last in both directions`() {
        assertEquals(listOf("s2", "s4", "s1", "s3", "s5"), songIds(SongSortType.LAST_PLAYED, descending = true))
        assertEquals(listOf("s1", "s4", "s2", "s3", "s5"), songIds(SongSortType.LAST_PLAYED, descending = false))
    }

    @Test
    fun `songs by play time puts unplayed last in both directions`() {
        assertEquals(listOf("s2", "s4", "s1", "s3", "s5"), songIds(SongSortType.PLAY_TIME, descending = true))
        assertEquals(listOf("s1", "s4", "s2", "s3", "s5"), songIds(SongSortType.PLAY_TIME, descending = false))
    }

    @Test
    fun `liked songs by play count is limited to the liked subset`() {
        assertEquals(listOf("s1", "s2", "s3"), songIds(SongSortType.PLAY_COUNT, descending = true, likedOnly = true))
    }

    @Test
    fun `downloaded songs by last played is limited to downloaded songs`() = runBlocking {
        val ids = database.dao.downloadedSongs(SongSortType.LAST_PLAYED, descending = true)
            .first().map { it.id }
        assertEquals(listOf("s2", "s4", "s1"), ids)
    }

    @Test
    fun `albums by last played puts the unplayed album last in both directions`() = runBlocking {
        assertEquals(
            listOf("album1", "album2", "album5"),
            database.dao.albums(AlbumSortType.LAST_PLAYED, descending = true).first().map { it.id },
        )
        assertEquals(
            listOf("album2", "album1", "album5"),
            database.dao.albums(AlbumSortType.LAST_PLAYED, descending = false).first().map { it.id },
        )
    }

    @Test
    fun `downloaded albums filter keeps only fully downloaded non-empty albums`() = runBlocking {
        // album1 {s1,s2} and album6 {s4} qualify; album2/album4 contain s3, album3 is empty, album5's s5 isn't downloaded.
        assertEquals(
            listOf("album1", "album6"),
            database.dao.albumsDownloaded(AlbumSortType.LAST_PLAYED, descending = true).first().map { it.id },
        )
        assertEquals(
            listOf("album6", "album1"),
            database.dao.albumsDownloaded(AlbumSortType.LAST_PLAYED, descending = false).first().map { it.id },
        )
        // Play time descending: album1 sums 1000+5000, album6 only s4's 3000.
        assertEquals(
            listOf("album1", "album6"),
            database.dao.albumsDownloaded(AlbumSortType.PLAY_TIME, descending = true).first().map { it.id },
        )
    }

    @Test
    fun `playlists by play time sums member listening time, unplayed last both ways`() = runBlocking {
        // pl1: 1000+5000=6000, pl2: 1000+0=1000, pl3: 0 (empty, always last)
        assertEquals(
            listOf("pl1", "pl2", "pl3"),
            database.dao.playlists(PlaylistSortType.PLAY_TIME, descending = true).first().map { it.id },
        )
        assertEquals(
            listOf("pl2", "pl1", "pl3"),
            database.dao.playlists(PlaylistSortType.PLAY_TIME, descending = false).first().map { it.id },
        )
    }

    @Test
    fun `albums by play time puts the unplayed album last in both directions`() = runBlocking {
        // album1: 6000, album2: 3000, album5: 0
        assertEquals(
            listOf("album1", "album2", "album5"),
            database.dao.albums(AlbumSortType.PLAY_TIME, descending = true).first().map { it.id },
        )
        assertEquals(
            listOf("album2", "album1", "album5"),
            database.dao.albums(AlbumSortType.PLAY_TIME, descending = false).first().map { it.id },
        )
    }

    @Test
    fun `artists by play time puts the unplayed artist last in both directions`() = runBlocking {
        // UCa1: 6000, UCa2: 3000, UCa3: 0
        assertEquals(
            listOf("UCa1", "UCa2", "UCa3"),
            database.dao.artists(ArtistSortType.PLAY_TIME, descending = true).first().map { it.id },
        )
        assertEquals(
            listOf("UCa2", "UCa1", "UCa3"),
            database.dao.artists(ArtistSortType.PLAY_TIME, descending = false).first().map { it.id },
        )
    }

    @Test
    fun `playlists by last played puts the never-played playlist last in both directions`() = runBlocking {
        assertEquals(
            listOf("pl1", "pl2", "pl3"),
            database.dao.playlists(PlaylistSortType.LAST_PLAYED, descending = true).first().map { it.id },
        )
        assertEquals(
            listOf("pl2", "pl1", "pl3"),
            database.dao.playlists(PlaylistSortType.LAST_PLAYED, descending = false).first().map { it.id },
        )
    }

    @Test
    fun `downloaded playlists filter keeps only fully downloaded non-empty playlists`() = runBlocking {
        assertEquals(
            listOf("pl1"),
            database.dao.playlistsDownloaded(PlaylistSortType.LAST_PLAYED, descending = true).first().map { it.id },
        )
        assertEquals(
            listOf("pl1"),
            database.dao.playlistsDownloaded(PlaylistSortType.CREATE_DATE, descending = true).first().map { it.id },
        )
    }
}
