/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.screens.settings

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.annotation.ExperimentalCoilApi
import coil3.imageLoader
import com.metrolist.music.LocalDatabase
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.constants.CacheWholeSongOnCellularKey
import com.metrolist.music.constants.CacheWholeSongWhilePlayingKey
import com.metrolist.music.constants.EnableSongCacheKey
import com.metrolist.music.constants.DownloadLyricsWithDownloadsKey
import com.metrolist.music.constants.MaxCanvasCacheSizeKey
import com.metrolist.music.constants.MaxImageCacheSizeKey
import com.metrolist.music.constants.MaxSongCacheSizeKey
import com.metrolist.music.constants.MixBeatMatchKey
import com.metrolist.music.constants.MixDjMovesKey
import com.metrolist.music.constants.MixScanOnCellularKey
import com.metrolist.music.db.entities.PlaylistEntity
import com.metrolist.music.di.CanvasCacheEntryPoint
import com.metrolist.music.di.SpotifyCanvasEntryPoint
import com.metrolist.music.extensions.tryOrNull
import com.metrolist.music.ui.component.ActionPromptDialog
import com.metrolist.music.ui.component.IconButton
import com.metrolist.music.ui.component.Material3SettingsGroup
import com.metrolist.music.ui.component.Material3SettingsItem
import com.metrolist.music.ui.dialog.SocialRepositoryEntryPoint
import com.metrolist.music.ui.utils.backToMain
import com.metrolist.music.utils.rememberPreference
import com.metrolist.music.utils.spotify.CanvasCacheCounts
import com.metrolist.music.widget.PartnerWidgetManager
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import timber.log.Timber

@OptIn(ExperimentalCoilApi::class, ExperimentalMaterial3Api::class, DelicateCoilApi::class)
@Composable
fun StorageSettings(
    navController: NavController
) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val imageDiskCache = context.imageLoader.diskCache ?: return
    val playerCache = LocalPlayerConnection.current?.service?.playerCache ?: return
    val downloadCache = LocalPlayerConnection.current?.service?.downloadCache ?: return
    // Via the existing entry point rather than the player: the Canvas cache belongs to the Canvas
    // layer, and reaching it through PlayerConnection would couple this screen to playback.
    val canvasCache = remember {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            CanvasCacheEntryPoint::class.java,
        ).canvasCache()
    }
    val spotifyCanvasRepository = remember {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            SpotifyCanvasEntryPoint::class.java,
        ).spotifyCanvasRepository()
    }

    val coroutineScope = rememberCoroutineScope()
    val songCacheString = stringResource(R.string.song_cache).lowercase()
    val imageCacheString = stringResource(R.string.image_cache).lowercase()
    val (maxImageCacheSize, onMaxImageCacheSizeChange) = rememberPreference(
        key = MaxImageCacheSizeKey,
        defaultValue = 512
    )
    val (maxSongCacheSize, onMaxSongCacheSizeChange) = rememberPreference(
        key = MaxSongCacheSizeKey,
        defaultValue = 1024
    )
    val (enableSongCache, onEnableSongCacheChange) = rememberPreference(
        key = EnableSongCacheKey,
        defaultValue = true
    )
    val (cacheWholeSong, onCacheWholeSongChange) = rememberPreference(
        key = CacheWholeSongWhilePlayingKey,
        defaultValue = true
    )
    val (cacheWholeSongOnCellular, onCacheWholeSongOnCellularChange) = rememberPreference(
        key = CacheWholeSongOnCellularKey,
        defaultValue = false
    )
    // 3072 MB. The ladder this slider walks lives below; the default has to be a member of it, or
    // `indexOf` returns -1 and the thumb has no position.
    val (maxCanvasCacheSize, onMaxCanvasCacheSizeChange) = rememberPreference(
        key = MaxCanvasCacheSizeKey,
        defaultValue = 3072
    )
    val canvasCacheString = stringResource(R.string.canvas_cache).lowercase()
    val (downloadLyrics, onDownloadLyricsChange) = rememberPreference(
        key = DownloadLyricsWithDownloadsKey,
        defaultValue = true
    )
    val missingLyricsCount by remember { database.downloadedSongsMissingLyricsCount() }
        .collectAsStateWithLifecycle(initialValue = 0)
    val notFoundLyricsCount by remember {
        database.downloadedSongsLyricsNotFoundCount(
            com.metrolist.music.db.entities.LyricsEntity.LYRICS_NOT_FOUND,
        )
    }.collectAsStateWithLifecycle(initialValue = 0)

    var clearDownloads by remember { mutableStateOf(false) }
    var clearCacheDialog by remember { mutableStateOf(false) }
    var clearImageCacheDialog by remember { mutableStateOf(false) }
    var clearToListenDialog by remember { mutableStateOf(false) }
    var clearCanvasCacheDialog by remember { mutableStateOf(false) }
    var clearCanvasNegativesDialog by remember { mutableStateOf(false) }

    // Widget UI debug test: render own playback into the Partner widget for visual inspection.
    var widgetUiDebugTest by rememberPreference(
        PartnerWidgetManager.WIDGET_UI_DEBUG_TEST_KEY,
        false,
    )

    val songSharingRepository = remember {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            SocialRepositoryEntryPoint::class.java,
        ).songSharingRepository()
    }
    val toListenSongs by remember {
        database.playlistSongs(PlaylistEntity.TO_LISTEN_PLAYLIST_ID)
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    // State for the confirmation dialog
    var showCacheWarningDialog by remember { mutableStateOf(false) }
    var cacheType by remember { mutableStateOf("") }
    var cacheUsage by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var onConfirmAction by remember { mutableStateOf<() -> Unit>({}) }

    var imageCacheSize by remember {
        androidx.compose.runtime.mutableLongStateOf(imageDiskCache.size)
    }
    var playerCacheSize by remember {
        androidx.compose.runtime.mutableLongStateOf(tryOrNull { playerCache.cacheSpace } ?: 0)
    }
    var downloadCacheSize by remember {
        mutableLongStateOf(tryOrNull { downloadCache.cacheSpace } ?: 0)
    }
    var canvasCacheSize by remember {
        mutableLongStateOf(tryOrNull { canvasCache.cacheSpace } ?: 0)
    }
    // Re-read whenever either clear action runs, so the counts cannot drift from the index after
    // a wipe. Polled rather than observed: the index is a DataStore JSON blob with no per-entry
    // flow, and nothing else on this screen changes it while it is open.
    var canvasCounts by remember { mutableStateOf(CanvasCacheCounts()) }
    val imageCacheProgress by animateFloatAsState(
        targetValue =
            (imageCacheSize.toFloat() / (maxImageCacheSize * 1024 * 1024L)).coerceIn(
                0f,
                1f,
            ),
        label = "imageCacheProgress",
    )
    val playerCacheProgress by animateFloatAsState(
        targetValue =
            (playerCacheSize.toFloat() / (maxSongCacheSize * 1024 * 1024L)).coerceIn(
                0f,
                1f,
            ),
        label = "playerCacheProgress",
    )
    // Progress is meaningless against "unlimited", so it reads zero there rather than dividing by
    // Long.MAX_VALUE and showing a bar that is always empty.
    val canvasCacheProgress by animateFloatAsState(
        targetValue =
            if (maxCanvasCacheSize == -1) {
                0f
            } else {
                (canvasCacheSize.toFloat() / (maxCanvasCacheSize * 1024 * 1024L)).coerceIn(0f, 1f)
            },
        label = "canvasCacheProgress",
    )

    LaunchedEffect(maxImageCacheSize) {
        SingletonImageLoader.reset()
        if (maxImageCacheSize == 0) {
            coroutineScope.launch(Dispatchers.IO) {
                imageDiskCache.clear()
            }
        }
    }
    LaunchedEffect(maxSongCacheSize) {
        if (maxSongCacheSize == 0) {
            coroutineScope.launch(Dispatchers.IO) {
                playerCache.keys.forEach { key ->
                    playerCache.removeResource(key)
                }
            }
        }
    }

    LaunchedEffect(imageDiskCache) {
        while (isActive) {
            delay(500)
            imageCacheSize = imageDiskCache.size
        }
    }
    LaunchedEffect(playerCache) {
        while (isActive) {
            delay(500)
            playerCacheSize = tryOrNull { playerCache.cacheSpace } ?: 0
        }
    }
    LaunchedEffect(canvasCache) {
        while (isActive) {
            delay(500)
            canvasCacheSize = tryOrNull { canvasCache.cacheSpace } ?: 0
        }
    }
    // The counts change only when the user acts on this screen or a Canvas is played, so once on
    // entry plus a refresh after each clear is enough — a poll here would read the whole DataStore
    // JSON blob twice a second for a number that barely moves.
    //
    // `runCatching`, not the screen's usual `tryOrNull`: that helper takes a non-suspend lambda
    // and the repository reads are suspending.
    suspend fun refreshCanvasCounts() {
        canvasCounts =
            runCatching { spotifyCanvasRepository.cacheCounts() }.getOrDefault(CanvasCacheCounts())
        canvasCacheSize = runCatching { canvasCache.cacheSpace }.getOrDefault(0)
    }
    LaunchedEffect(Unit) {
        refreshCanvasCounts()
    }
    LaunchedEffect(downloadCache) {
        while (isActive) {
            delay(500)
            downloadCacheSize = tryOrNull { downloadCache.cacheSpace } ?: 0
        }
    }

    if (clearToListenDialog) {
        ActionPromptDialog(
            title = stringResource(R.string.clear_to_listen),
            onDismiss = { clearToListenDialog = false },
            onConfirm = {
                coroutineScope.launch {
                    try {
                        songSharingRepository.clearToListenPlaylist()
                    } catch (e: Exception) {
                        // Nothing was cleared, so tell the user rather than leaving the list
                        // looking emptied when the senders' copies are still pending.
                        Timber.e(e, "Failed to clear the To Listen playlist")
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.clear_to_listen_failed),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
                clearToListenDialog = false
            },
            onCancel = { clearToListenDialog = false },
            content = {
                Text(text = stringResource(R.string.clear_to_listen_dialog))
            },
        )
    }
    if (clearDownloads) {
        ActionPromptDialog(
            title = stringResource(R.string.clear_all_downloads),
            onDismiss = { clearDownloads = false },
            onConfirm = {
                coroutineScope.launch(Dispatchers.IO) {
                    downloadCache.keys.forEach { key ->
                        downloadCache.removeResource(key)
                    }
                }
                clearDownloads = false
            },
            onCancel = { clearDownloads = false },
            content = {
                Text(text = stringResource(R.string.clear_downloads_dialog))
            },
        )
    }
    if (clearCacheDialog) {
        ActionPromptDialog(
            title = stringResource(R.string.clear_song_cache),
            onDismiss = { clearCacheDialog = false },
            onConfirm = {
                coroutineScope.launch(Dispatchers.IO) {
                    playerCache.keys.forEach { key ->
                        playerCache.removeResource(key)
                    }
                }
                clearCacheDialog = false
            },
            onCancel = { clearCacheDialog = false },
            content = {
                Text(text = stringResource(R.string.clear_song_cache_dialog))
            },
        )
    }
    if (clearImageCacheDialog) {
        ActionPromptDialog(
            title = stringResource(R.string.clear_image_cache),
            onDismiss = { clearImageCacheDialog = false },
            onConfirm = {
                coroutineScope.launch(Dispatchers.IO) {
                    val urlsToPreserve = mutableSetOf<String>()
                    val downloadedSongs =
                        try {
                            database.downloadedSongsByNameAsc().first()
                        } catch (e: Exception) {
                            emptyList()
                        }
                    downloadedSongs.forEach { song ->
                        song.song.thumbnailUrl?.let { urlsToPreserve.add(it.encodeUtf8().sha256().hex()) }
                        song.album?.thumbnailUrl?.let { urlsToPreserve.add(it.encodeUtf8().sha256().hex()) }
                    }
                    val directory = imageDiskCache.directory.toFile()
                    if (directory.exists() && directory.isDirectory) {
                        directory.listFiles()?.forEach { file ->
                            if (file.isFile && !file.name.startsWith("journal")) {
                                val isPreserved = urlsToPreserve.any { hash -> file.name.startsWith(hash) }
                                if (!isPreserved) {
                                    file.delete()
                                }
                            }
                        }
                    }
                    imageDiskCache.clear()
                }
                clearImageCacheDialog = false
            },
            onCancel = { clearImageCacheDialog = false },
            content = {
                Text(text = stringResource(R.string.clear_image_cache_dialog))
            },
        )
    }

    if (clearCanvasCacheDialog) {
        ActionPromptDialog(
            title = stringResource(R.string.clear_canvas_cache),
            onDismiss = { clearCanvasCacheDialog = false },
            onConfirm = {
                        coroutineScope.launch(Dispatchers.IO) {
                            // Per-resource removal rather than `clear()`: the same pattern the song
                            // cache uses, and it leaves the cache instance itself usable, so a
                            // playing Canvas is not handed a released cache.
                            canvasCache.keys.forEach { key ->
                                canvasCache.removeResource(key)
                            }
                            withContext(Dispatchers.Main) {
                        refreshCanvasCounts()
                        Toast.makeText(
                            context,
                            R.string.canvas_cache_cleared,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                clearCanvasCacheDialog = false
            },
            onCancel = { clearCanvasCacheDialog = false },
            content = {
                Text(text = stringResource(R.string.clear_canvas_cache_dialog))
            },
        )
    }

    if (clearCanvasNegativesDialog) {
        ActionPromptDialog(
            title = stringResource(R.string.clear_canvas_negatives),
            onDismiss = { clearCanvasNegativesDialog = false },
            onConfirm = {
                coroutineScope.launch(Dispatchers.IO) {
                    val removed =
                        runCatching { spotifyCanvasRepository.clearConfirmedNegatives() }
                            .getOrDefault(0)
                    withContext(Dispatchers.Main) {
                        refreshCanvasCounts()
                        // Reports 0 rather than claiming success: a wipe that removed nothing is a
                        // real outcome, not a failure worth an error.
                        Toast.makeText(
                            context,
                            if (removed > 0) {
                                context.getString(R.string.canvas_negatives_cleared, removed)
                            } else {
                                context.getString(R.string.canvas_negatives_none_to_clear)
                            },
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                clearCanvasNegativesDialog = false
            },
            onCancel = { clearCanvasNegativesDialog = false },
            content = {
                Text(
                    text =
                        if (canvasCounts.confirmedEmpty > 0) {
                            stringResource(
                                R.string.clear_canvas_negatives_dialog,
                                canvasCounts.confirmedEmpty,
                            )
                        } else {
                            stringResource(R.string.canvas_negatives_none_to_clear)
                        },
                )
            },
        )
    }

    // Confirmation Dialog
    if (showCacheWarningDialog) {
        AlertDialog(
            onDismissRequest = { showCacheWarningDialog = false },
            title = { Text(stringResource(R.string.cache_size_warning_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.cache_size_warning_message,
                        Formatter.formatShortFileSize(context, cacheUsage),
                        cacheType,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onConfirmAction()
                        showCacheWarningDialog = false
                    },
                ) {
                    Text(
                        stringResource(R.string.cache_size_warning_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showCacheWarningDialog = false }) {
                    Text(stringResource(id = android.R.string.cancel))
                }
            },
        )
    }

    Column(
        Modifier
            .windowInsetsPadding(
                LocalPlayerAwareWindowInsets.current.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                ),
            ).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(
            Modifier.windowInsetsPadding(
                LocalPlayerAwareWindowInsets.current.only(
                    WindowInsetsSides.Top,
                ),
            ),
        )
        Material3SettingsGroup(
            title = stringResource(R.string.storage),
            items =
                listOf(
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.storage),
                        title = { Text(stringResource(R.string.downloaded_songs)) },
                        description = {
                            Text(text = Formatter.formatShortFileSize(context, downloadCacheSize))
                        },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.clear_all),
                        title = { Text(stringResource(R.string.clear_all_downloads)) },
                        onClick = {
                            clearDownloads = true
                        },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.lyrics),
                        title = { Text(stringResource(R.string.download_lyrics_with_downloads)) },
                        description = {
                            Column {
                                Text(text = stringResource(R.string.download_lyrics_with_downloads_desc))
                                if (missingLyricsCount > 0) {
                                    Text(
                                        text = stringResource(R.string.download_lyrics_pending, missingLyricsCount),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (notFoundLyricsCount > 0) {
                                    Text(
                                        text = stringResource(R.string.download_lyrics_not_found, notFoundLyricsCount),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (missingLyricsCount == 0 && notFoundLyricsCount == 0) {
                                    Text(
                                        text = stringResource(R.string.download_lyrics_ready),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        },
                        trailingContent = {
                            Switch(
                                checked = downloadLyrics,
                                onCheckedChange = onDownloadLyricsChange,
                                thumbContent = {
                                    Icon(
                                        painter = painterResource(
                                            id = if (downloadLyrics) R.drawable.check else R.drawable.close
                                        ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize)
                                    )
                                }
                            )
                        },
                        onClick = { onDownloadLyricsChange(!downloadLyrics) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.clear_all),
                        title = { Text(stringResource(R.string.clear_to_listen)) },
                        description = {
                            Text(
                                text = pluralStringResource(
                                    R.plurals.n_song,
                                    toListenSongs.size,
                                    toListenSongs.size,
                                ),
                            )
                        },
                        onClick = {
                            clearToListenDialog = true
                        },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.palette),
                        title = { Text(stringResource(R.string.widget_ui_debug_test_title)) },                        description = {
                            Text(text = stringResource(R.string.widget_ui_debug_test_subtitle))
                        },
                        trailingContent = {
                            Switch(
                                checked = widgetUiDebugTest,
                                onCheckedChange = { enabled ->
                                    widgetUiDebugTest = enabled
                                    // Toggling off: drop the debug art from the cache (it
                                    // would otherwise repaint as the partner's view), then
                                    // re-resolve the real partner state with one shot.
                                    if (!enabled) {
                                        coroutineScope.launch {
                                            val entryPoint =
                                                EntryPointAccessors.fromApplication(
                                                    context.applicationContext,
                                                    SocialRepositoryEntryPoint::class.java,
                                                )
                                            entryPoint.partnerWidgetManager().writeCachedStatus(null, null)
                                            entryPoint.partnerWidgetManager().renderFromCache()
                                            entryPoint.partnerHeartbeatMonitor().refreshNow()
                                        }
                                    }
                                },
                            )
                        },
                    ),
                ),
        )

        Material3SettingsGroup(
            title = stringResource(R.string.song_cache),
            items = listOf(
                Material3SettingsItem(
                    icon = painterResource(R.drawable.cached),
                    title = { Text(stringResource(R.string.enable_song_cache)) },
                    description = { Text(stringResource(R.string.enable_song_cache_desc)) },
                    trailingContent = {
                        Switch(
                            checked = enableSongCache,
                            onCheckedChange = onEnableSongCacheChange,
                            thumbContent = {
                                Icon(
                                    painter = painterResource(
                                        id = if (enableSongCache) R.drawable.check else R.drawable.close
                                    ),
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    },
                    onClick = { onEnableSongCacheChange(!enableSongCache) }
                ),
                Material3SettingsItem(
                    icon = painterResource(R.drawable.cached),
                    title = { Text(stringResource(R.string.cache_whole_song_while_playing)) },
                    description = { Text(stringResource(R.string.cache_whole_song_while_playing_desc)) },
                    enabled = enableSongCache,
                    trailingContent = {
                        Switch(
                            checked = cacheWholeSong,
                            onCheckedChange = onCacheWholeSongChange,
                            enabled = enableSongCache,
                            thumbContent = {
                                Icon(
                                    painter = painterResource(
                                        id = if (cacheWholeSong) R.drawable.check else R.drawable.close
                                    ),
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    },
                    onClick = { if (enableSongCache) onCacheWholeSongChange(!cacheWholeSong) }
                ),
                Material3SettingsItem(
                    icon = painterResource(R.drawable.cached),
                    title = { Text(stringResource(R.string.cache_whole_song_on_cellular)) },
                    description = { Text(stringResource(R.string.cache_whole_song_on_cellular_desc)) },
                    enabled = enableSongCache && cacheWholeSong,
                    trailingContent = {
                        Switch(
                            checked = cacheWholeSongOnCellular,
                            onCheckedChange = onCacheWholeSongOnCellularChange,
                            enabled = enableSongCache && cacheWholeSong,
                            thumbContent = {
                                Icon(
                                    painter = painterResource(
                                        id = if (cacheWholeSongOnCellular) R.drawable.check else R.drawable.close
                                    ),
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    },
                    onClick = {
                        if (enableSongCache && cacheWholeSong) {
                            onCacheWholeSongOnCellularChange(!cacheWholeSongOnCellular)
                        }
                    }
                ),
                Material3SettingsItem(
                    icon = painterResource(R.drawable.cached),
                    title = { Text(stringResource(R.string.max_song_cache_size)) },
                    enabled = enableSongCache,
                    description = {
                        val songCacheValues =
                            remember { listOf(0, 128, 256, 512, 1024, 2048, 4096, 8192, -1) }
                        Column {
                            Text(
                                text = when (maxSongCacheSize) {
                                    0 -> stringResource(R.string.disable)
                                    -1 -> stringResource(R.string.unlimited)
                                    else -> Formatter.formatShortFileSize(context, maxSongCacheSize * 1024 * 1024L)
                                }
                            )
                            Slider(
                                value = songCacheValues.indexOf(maxSongCacheSize).toFloat(),
                                enabled = enableSongCache,
                                onValueChange = {
                                    val newValue = songCacheValues[it.roundToInt()]
                                    val newLimitInBytes = if (newValue == -1) {
                                        Long.MAX_VALUE
                                    } else {
                                        newValue * 1024 * 1024L
                                    }

                                        if (newLimitInBytes < playerCacheSize) {
                                            cacheUsage = playerCacheSize
                                            cacheType = songCacheString
                                            onConfirmAction = { onMaxSongCacheSizeChange(newValue) }
                                            showCacheWarningDialog = true
                                        } else {
                                            onMaxSongCacheSizeChange(newValue)
                                        }
                                    },
                                    steps = songCacheValues.size - 2,
                                    valueRange = 0f..(songCacheValues.size - 1).toFloat(),
                                )
                                LinearProgressIndicator(
                                    progress = { playerCacheProgress },
                                    modifier = Modifier.fillMaxWidth(),
                                    strokeCap = StrokeCap.Round,
                                )
                                Spacer(modifier = Modifier.padding(2.dp))
                                Text(
                                    text =
                                        if (maxSongCacheSize == -1) {
                                            Formatter.formatShortFileSize(context, playerCacheSize)
                                        } else {
                                            "${Formatter.formatShortFileSize(context, playerCacheSize)} / ${
                                                Formatter.formatShortFileSize(context, 
                                                    maxSongCacheSize * 1024 * 1024L,
                                                )
                                            }"
                                        },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.clear_all),
                        title = { Text(stringResource(R.string.clear_song_cache)) },
                        onClick = {
                            clearCacheDialog = true
                        },
                    ),
                ),
        )

        Material3SettingsGroup(
            title = stringResource(R.string.canvas_cache),
            items = listOf(
                Material3SettingsItem(
                    icon = painterResource(R.drawable.cached),
                    title = { Text(stringResource(R.string.max_canvas_cache_size)) },
                    description = {
                        val canvasCacheValues =
                            remember { listOf(500, 1024, 2560, 3072, 4096, 6144, 8192, -1) }
                        Column {
                            Text(
                                text =
                                    if (maxCanvasCacheSize == -1) {
                                        stringResource(R.string.unlimited)
                                    } else {
                                        Formatter.formatShortFileSize(context, maxCanvasCacheSize * 1024 * 1024L)
                                    },
                            )
                            Slider(
                                value = canvasCacheValues.indexOf(maxCanvasCacheSize).toFloat(),
                                onValueChange = {
                                    val newValue = canvasCacheValues[it.roundToInt()]
                                    val newLimitInBytes = if (newValue == -1) {
                                        Long.MAX_VALUE
                                    } else {
                                        newValue * 1024 * 1024L
                                    }

                                    if (newLimitInBytes < canvasCacheSize) {
                                        cacheUsage = canvasCacheSize
                                        cacheType = canvasCacheString
                                        onConfirmAction = { onMaxCanvasCacheSizeChange(newValue) }
                                        showCacheWarningDialog = true
                                    } else {
                                        onMaxCanvasCacheSizeChange(newValue)
                                    }
                                },
                                steps = canvasCacheValues.size - 2,
                                valueRange = 0f..(canvasCacheValues.size - 1).toFloat(),
                            )
                            LinearProgressIndicator(
                                progress = { canvasCacheProgress },
                                modifier = Modifier.fillMaxWidth(),
                                strokeCap = StrokeCap.Round,
                            )
                            Spacer(modifier = Modifier.padding(2.dp))
                            Text(
                                text =
                                    if (maxCanvasCacheSize == -1) {
                                        Formatter.formatShortFileSize(context, canvasCacheSize)
                                    } else {
                                        "${Formatter.formatShortFileSize(context, canvasCacheSize)} / ${
                                            Formatter.formatShortFileSize(
                                                context,
                                                maxCanvasCacheSize * 1024 * 1024L,
                                            )
                                        }"
                                    },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    },
                ),
                Material3SettingsItem(
                    icon = painterResource(R.drawable.cached),
                    title = { Text(stringResource(R.string.canvas_feature_name)) },
                    description = {
                        // Counts index records, not bytes: the video cache and the verdict index
                        // are independent, and the two clears above act on one each.
                        Column {
                            Text(
                                text =
                                    stringResource(
                                        R.string.canvas_cache_summary,
                                        canvasCounts.withCanvas,
                                        canvasCounts.confirmedEmpty,
                                    ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (canvasCounts.confirmedEmpty == 0) {
                                Text(
                                    text = stringResource(R.string.canvas_negatives_none_to_clear),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                ),
                Material3SettingsItem(
                    icon = painterResource(R.drawable.clear_all),
                    title = { Text(stringResource(R.string.clear_canvas_cache)) },
                    onClick = {
                        clearCanvasCacheDialog = true
                    },
                ),
                Material3SettingsItem(
                    icon = painterResource(R.drawable.clear_all),
                    title = { Text(stringResource(R.string.clear_canvas_negatives)) },
                    onClick = {
                        clearCanvasNegativesDialog = true
                    },
                ),
            ),
        )

        Material3SettingsGroup(
            title = stringResource(R.string.image_cache),
            items =
                listOf(
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.manage_search),
                        title = { Text(stringResource(R.string.max_image_cache_size)) },
                        description = {
                            val imageCacheValues =
                                remember { listOf(0, 128, 256, 512, 1024, 2048, 4096, 8192) }
                            Column {
                                Text(
                                    text =
                                        when (maxImageCacheSize) {
                                            0 -> stringResource(R.string.disable)
                                            else -> Formatter.formatShortFileSize(context, maxImageCacheSize * 1024 * 1024L)
                                        },
                                )
                                Slider(
                                    value = imageCacheValues.indexOf(maxImageCacheSize).toFloat(),
                                    onValueChange = {
                                        val newValue = imageCacheValues[it.roundToInt()]
                                        val newLimitInBytes = newValue * 1024 * 1024L

                                        if (newLimitInBytes < imageCacheSize) {
                                            cacheUsage = imageCacheSize
                                            cacheType = imageCacheString
                                            onConfirmAction = { onMaxImageCacheSizeChange(newValue) }
                                            showCacheWarningDialog = true
                                        } else {
                                            onMaxImageCacheSizeChange(newValue)
                                        }
                                    },
                                    steps = imageCacheValues.size - 2,
                                    valueRange = 0f..(imageCacheValues.size - 1).toFloat(),
                                )
                                LinearProgressIndicator(
                                    progress = { imageCacheProgress },
                                    modifier = Modifier.fillMaxWidth(),
                                    strokeCap = StrokeCap.Round,
                                )
                                Spacer(modifier = Modifier.padding(2.dp))
                                Text(
                                    text = "${Formatter.formatShortFileSize(context, imageCacheSize)} / ${
                                        Formatter.formatShortFileSize(context, 
                                            maxImageCacheSize * 1024 * 1024L,
                                        )
                                    }",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.clear_all),
                        title = { Text(stringResource(R.string.clear_image_cache)) },
                        onClick = {
                            clearImageCacheDialog = true
                        },
                    ),
                ),
        )
    }

    TopAppBar(
        title = { Text(stringResource(R.string.storage)) },
        navigationIcon = {
            IconButton(
                onClick = navController::navigateUp,
                onLongClick = navController::backToMain,
            ) {
                Icon(
                    painterResource(R.drawable.arrow_back),
                    contentDescription = null,
                )
            }
        },
    )
}
