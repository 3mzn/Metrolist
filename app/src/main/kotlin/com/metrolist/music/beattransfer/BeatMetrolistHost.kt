package com.metrolist.music.beattransfer

import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.playback.ExoDownloadService
import com.metrolist.music.playback.MusicService
import com.metrolist.music.playback.queues.ListQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

class BeatMetrolistHost(private val service: MusicService) : BeatHost {
    private fun <T> main(block: () -> T): T = runBlocking(Dispatchers.Main) { block() }

    override fun currentSong(): BeatSong? = main {
        if (!service.isPlayerReady.value) return@main null
        val m = service.currentMediaMetadata.value ?: return@main null
        val length = service.player.duration.takeIf { it != C.TIME_UNSET }?.let { (it / 1000).toInt() }
        BeatSong(
            songId = m.id,
            identity = "YOUTUBE",
            title = m.title,
            durationSec = m.duration.takeIf { it > 0 } ?: length ?: 0,
            artists = m.artists.map { BeatArtist(it.id, it.name) },
            album = m.album?.let { BeatAlbum(it.id, it.title) },
            thumbnailUrl = m.thumbnailUrl,
            explicit = m.explicit,
            isVideo = m.isVideoSong,
            isEpisode = m.isEpisode,
            isUpload = m.uploadEntityId != null,
            isLive = service.player.isCurrentMediaItemLive,
        )
    }

    override fun refusal(): String? = main {
        val audio = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when {
            !service.isPlayerReady.value -> "NOT_READY"
            audio.mode != AudioManager.MODE_NORMAL -> Beat.ERR_BUSY
            service.listenTogetherManager.isInRoom -> Beat.ERR_BUSY
            service.castConnectionHandler?.isCasting?.value == true -> Beat.ERR_BUSY
            else -> null
        }
    }

    override fun isOnline(): Boolean {
        val net = service.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return net.getNetworkCapabilities(net.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    override fun accept(song: BeatSong, from: String): String {
        val metadata = MediaMetadata(
            id = song.songId,
            title = song.title,
            artists = song.artists.map { MediaMetadata.Artist(it.id, it.name) },
            duration = song.durationSec.takeIf { it > 0 } ?: -1,
            thumbnailUrl = song.thumbnailUrl,
            album = song.album?.let { a -> a.id?.let { MediaMetadata.Album(it, a.title) } },
            explicit = song.explicit,
        )
        // IGNORE on conflict: an existing row (likes, library) is left as it is.
        service.database.transaction { insert(metadata) }
        val visible = main { service.mixAppVisible }
        if (service.downloadUtil.downloads.value[song.songId]?.state != Download.STATE_COMPLETED) {
            val request = DownloadRequest.Builder(song.songId, song.songId.toUri())
                .setCustomCacheKey(song.songId)
                .setData(song.title.toByteArray())
                .build()
            DownloadService.sendAddDownload(service, ExoDownloadService::class.java, request, !visible)
        }
        val asked = main {
            // Owner decision: a received song always starts playing; reveal only if the app is visible.
            service.playQueue(ListQueue(title = "From $from", items = listOf(metadata.toMediaItem()), startIndex = 0, position = 0L))
            if (visible) service.beatTransferManager.reveal.tryEmit(Unit)
            true
        }
        if (!asked) return "SAVED"
        repeat(40) {
            if (main { service.player.currentMediaItem?.mediaId == song.songId && service.player.isPlaying }) return "PLAYING"
            Thread.sleep(200)
        }
        return "SAVED"
    }
}
