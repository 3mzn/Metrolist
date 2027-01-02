/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.screens.settings

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import com.metrolist.music.constants.HomeRingEnabledKey
import com.metrolist.music.constants.HomeRingHotspotKey
import com.metrolist.music.constants.HomeRingIntensityKey
import com.metrolist.music.constants.HomeRingStrobeEnabledKey
import com.metrolist.music.constants.HomeRingStrobeIntensityKey
import com.metrolist.music.constants.HomeRingStrobeRefractoryKey
import com.metrolist.music.constants.HomeRingStrokeRingsKey
import com.metrolist.music.ui.player.BeatStreamer
import com.metrolist.music.ui.player.CoverBassPulse
import com.metrolist.music.wallpaper.HomeRingSettings
import com.metrolist.music.wallpaper.MetrolistWallpaperService
import android.widget.Toast
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.R
import com.metrolist.music.constants.ChipSortTypeKey
import com.metrolist.music.constants.CropAlbumArtKey
import com.metrolist.music.constants.DefaultOpenTabKey
import com.metrolist.music.constants.DensityScale
import com.metrolist.music.constants.DensityScaleKey
import com.metrolist.music.constants.DynamicThemeKey
import com.metrolist.music.constants.EnableDynamicIconKey
import com.metrolist.music.constants.EnableHighRefreshRateKey
import com.metrolist.music.constants.EnableLandscapeScalingKey
import com.metrolist.music.constants.ExperimentalLyricsKey
import com.metrolist.music.constants.GridItemSize
import com.metrolist.music.constants.GridItemsSizeKey
import com.metrolist.music.constants.HidePlayerThumbnailKey
import com.metrolist.music.constants.HideStatusBarOnFullscreenKey
import com.metrolist.music.constants.LibraryFilter
import com.metrolist.music.constants.ListenTogetherInTopBarKey
import com.metrolist.music.constants.LyricsAnimationStyle
import com.metrolist.music.constants.LyricsAnimationStyleKey
import com.metrolist.music.constants.LyricsActiveByRealTimingKey
import com.metrolist.music.constants.LyricsAlwaysShowBackgroundLinesKey
import com.metrolist.music.constants.LyricsClickKey
import com.metrolist.music.constants.LyricsNeutralColorKey
import com.metrolist.music.constants.LyricsShowTranslationsKey
import com.metrolist.music.constants.GlobalLyricsOffsetMsKey
import com.metrolist.music.constants.LyricsGlowEffectKey
import com.metrolist.music.constants.LyricsLineSpacingKey
import com.metrolist.music.constants.LyricsScrollKey
import com.metrolist.music.constants.LyricsTextPositionKey
import com.metrolist.music.constants.LyricsTextSizeKey
import com.metrolist.music.constants.MiniPlayerBackgroundStyle
import com.metrolist.music.constants.MiniPlayerBackgroundStyleKey
import com.metrolist.music.constants.BorderGlowIntensity
import com.metrolist.music.constants.MiniPlayerBorderGlowIntensityKey
import com.metrolist.music.constants.MiniPlayerBorderGlowKey
import com.metrolist.music.constants.MiniPlayerBorderHotspotKey
import com.metrolist.music.constants.CoverPulseIntensity
import com.metrolist.music.constants.PlayerCoverPulseIntensityKey
import com.metrolist.music.constants.BeatStreamEnabledKey
import com.metrolist.music.constants.BeatStreamHostKey
import com.metrolist.music.constants.BeatStreamPortKey
import com.metrolist.music.constants.BeatTransferEnabledKey
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.music.LocalPlayerConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.metrolist.music.constants.PlayerCoverPulseKey
import com.metrolist.music.constants.PlayerBackgroundStyle
import com.metrolist.music.constants.PlayerBackgroundStyleKey
import com.metrolist.music.constants.PlayerButtonsStyle
import com.metrolist.music.constants.PlayerButtonsStyleKey
import com.metrolist.music.constants.PureBlackMiniPlayerKey
import com.metrolist.music.constants.RespectAgentPositioningKey
import com.metrolist.music.constants.SelectedThemeColorKey
import com.metrolist.music.constants.ShowCachedPlaylistKey
import com.metrolist.music.constants.ShowDownloadedPlaylistKey
import com.metrolist.music.constants.ShowLikedPlaylistKey
import com.metrolist.music.constants.ShowTopPlaylistKey
import com.metrolist.music.constants.ShowUploadedPlaylistKey
import com.metrolist.music.constants.SliderStyle
import com.metrolist.music.constants.SliderStyleKey
import com.metrolist.music.constants.SlimNavBarKey
import com.metrolist.music.constants.SquigglySliderKey
import com.metrolist.music.constants.SwipeSensitivityKey
import com.metrolist.music.constants.SwipeThumbnailKey
import com.metrolist.music.constants.SwipeToRemoveSongKey
import com.metrolist.music.constants.SwipeToSongKey
import com.metrolist.music.constants.SpotifyCanvasEnabledKey
import com.metrolist.music.constants.UseNewMiniPlayerDesignKey
import com.metrolist.music.constants.UseNewPlayerDesignKey
import com.metrolist.music.ui.component.DefaultDialog
import com.metrolist.music.ui.component.EnumDialog
import com.metrolist.music.ui.component.IconButton
import com.metrolist.music.ui.component.Material3SettingsGroup
import com.metrolist.music.ui.component.Material3SettingsItem
import com.metrolist.music.ui.component.PlayerSliderTrack
import com.metrolist.music.ui.component.SquigglySlider
import com.metrolist.music.ui.component.WavySlider
import com.metrolist.music.ui.theme.DefaultThemeColor
import com.metrolist.music.ui.theme.PlayerSliderColors
import com.metrolist.music.ui.utils.backToMain
import com.metrolist.music.utils.IconUtils
import com.metrolist.music.utils.rememberEnumPreference
import com.metrolist.music.utils.rememberPreference
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceSettings(
    navController: NavController,
    activity: Activity,
    snackbarHostState: SnackbarHostState,
) {
    val (dynamicTheme, onDynamicThemeChange) =
        rememberPreference(
            DynamicThemeKey,
            defaultValue = true,
        )
    val (enableDynamicIcon, onEnableDynamicIconPrefChange) =
        rememberPreference(
            EnableDynamicIconKey,
            defaultValue = true,
        )
    val iconContext = LocalContext.current
    val onEnableDynamicIconChange: (Boolean) -> Unit = { newValue ->
        onEnableDynamicIconPrefChange(newValue)
        IconUtils.setIcon(iconContext, newValue)
    }
    val (enableHighRefreshRate, onEnableHighRefreshRateChange) =
        rememberPreference(
            EnableHighRefreshRateKey,
            defaultValue = true,
        )
    val (enableLandscapeScaling, onEnableLandscapeScalingChange) =
        rememberPreference(
            EnableLandscapeScalingKey,
            defaultValue = false,
        )
    val (selectedThemeColorInt) =
        rememberPreference(
            SelectedThemeColorKey,
            defaultValue = DefaultThemeColor.toArgb(),
        )
    // Check if user has selected a custom color (not the default/dynamic color)
    val isUsingCustomColor = selectedThemeColorInt != DefaultThemeColor.toArgb()

    val (useNewPlayerDesign, onUseNewPlayerDesignChange) =
        rememberPreference(
            UseNewPlayerDesignKey,
            defaultValue = true,
        )
    val (miniPlayerBackground, onMiniPlayerBackgroundChange) =
        rememberEnumPreference(
            MiniPlayerBackgroundStyleKey,
            defaultValue = MiniPlayerBackgroundStyle.DEFAULT,
        )

    val availableMiniPlayerBackgroundStyles =
        MiniPlayerBackgroundStyle.entries.filter {
            it != MiniPlayerBackgroundStyle.BLUR || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        }

    var showMiniPlayerBackgroundDialog by rememberSaveable { mutableStateOf(false) }

    val (useNewMiniPlayerDesign, onUseNewMiniPlayerDesignChange) =
        rememberPreference(
            UseNewMiniPlayerDesignKey,
            defaultValue = true,
        )
    val (borderGlow, onBorderGlowChange) =
        rememberPreference(
            MiniPlayerBorderGlowKey,
            defaultValue = true,
        )
    val (borderGlowIntensity, onBorderGlowIntensityChange) =
        rememberEnumPreference(
            MiniPlayerBorderGlowIntensityKey,
            defaultValue = BorderGlowIntensity.MEDIUM,
        )
    var showBorderGlowIntensityDialog by rememberSaveable { mutableStateOf(false) }
    val (hotspotMult, onHotspotMultChange) =
        rememberPreference(MiniPlayerBorderHotspotKey, 10f)
    var showHotspotDialog by rememberSaveable { mutableStateOf(false) }
    val (hidePlayerThumbnail, onHidePlayerThumbnailChange) =
        rememberPreference(
            HidePlayerThumbnailKey,
            defaultValue = false,
        )
    val (cropAlbumArt, onCropAlbumArtChange) =
        rememberPreference(
            CropAlbumArtKey,
            defaultValue = false,
        )
    val (playerBackground, onPlayerBackgroundChange) =
        rememberEnumPreference(
            PlayerBackgroundStyleKey,
            defaultValue = PlayerBackgroundStyle.DEFAULT,
        )
    val (coverPulse, onCoverPulseChange) =
        rememberPreference(
            PlayerCoverPulseKey,
            defaultValue = true,
        )
    // Home-screen ring visualizer — SPEC_HOME_WALLPAPER_RINGS.md
    val (homeRingOn, onHomeRingChange) =
        rememberPreference(
            HomeRingEnabledKey,
            defaultValue = false,
        )
    val (homeRingStrokeRings, onHomeRingStrokeRingsChange) =
        rememberPreference(
            HomeRingStrokeRingsKey,
            defaultValue = emptySet<String>(),
        )
    var showHomeRingStrokeDialog by rememberSaveable { mutableStateOf(false) }
    val (homeRingHotspot, onHomeRingHotspotChange) =
        rememberPreference(HomeRingHotspotKey, 10f)
    var showHomeRingHotspotDialog by rememberSaveable { mutableStateOf(false) }
    val (homeRingIntensity, onHomeRingIntensityChange) =
        rememberEnumPreference(
            HomeRingIntensityKey,
            defaultValue = BorderGlowIntensity.MEDIUM,
        )
    var showHomeRingIntensityDialog by rememberSaveable { mutableStateOf(false) }
    val (homeRingStrobeEnabled, onHomeRingStrobeEnabledChange) =
        rememberPreference(HomeRingStrobeEnabledKey, defaultValue = false)
    val (homeRingStrobeIntensity, onHomeRingStrobeIntensityChange) =
        rememberPreference(HomeRingStrobeIntensityKey, HomeRingSettings.DEFAULT_STROBE_ALPHA)
    var showHomeRingStrobeDialog by rememberSaveable { mutableStateOf(false) }
    val (homeRingStrobeRefractory, onHomeRingStrobeRefractoryChange) =
        rememberPreference(HomeRingStrobeRefractoryKey, CoverBassPulse.DEFAULT_STROBE_REFRACTORY_MS)
    val (pulseIntensity, onPulseIntensityChange) =
        rememberEnumPreference(
            PlayerCoverPulseIntensityKey,
            defaultValue = CoverPulseIntensity.MEDIUM,
        )
    var showPulseIntensityDialog by rememberSaveable { mutableStateOf(false) }

    // Beat streaming: relay CoverBassPulse outputs to a Linux beatbridge over Wi-Fi UDP.
    val (beatStreamEnabled, onBeatStreamEnabledChange) =
        rememberPreference(
            BeatStreamEnabledKey,
            defaultValue = false,
        )
    val (beatStreamHost, onBeatStreamHostChange) =
        rememberPreference(
            BeatStreamHostKey,
            defaultValue = "",
        )
    val (beatStreamPort, onBeatStreamPortChange) =
        rememberPreference(
            BeatStreamPortKey,
            defaultValue = BeatStreamer.DEFAULT_PORT,
        )
    var showBeatStreamHostDialog by rememberSaveable { mutableStateOf(false) }
    var showBeatStreamPortDialog by rememberSaveable { mutableStateOf(false) }

    // Beat transfer pairing (Phase 4a): toggle + typed-code pairing over LAN/NSD.
    val (beatTransferEnabled, onBeatTransferEnabledChange) =
        rememberPreference(BeatTransferEnabledKey, defaultValue = false)
    val beatManager = LocalPlayerConnection.current?.service?.beatTransferManager
    var beatPairStep by rememberSaveable { mutableStateOf(0) } // 0 idle, 1 pick device, 2 enter code, 3 show code
    var beatFound by remember { mutableStateOf<List<com.metrolist.music.beattransfer.BeatTransferManager.Found>>(emptyList()) }
    var beatTarget by remember { mutableStateOf<com.metrolist.music.beattransfer.BeatTransferManager.Found?>(null) }
    var beatCodeInput by rememberSaveable { mutableStateOf("") }
    var beatStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var beatRemoveTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val beatScope = rememberCoroutineScope()
    val beatContext = LocalContext.current
    val beatShownCode: Pair<String, String>? by beatManager?.shownCode?.collectAsStateWithLifecycle(null)
        ?: remember { mutableStateOf<Pair<String, String>?>(null) }
    var beatPaired by remember { mutableStateOf<List<com.metrolist.music.beattransfer.PairingStore.Record>>(emptyList()) }
    LaunchedEffect(beatManager, beatTransferEnabled) {
        beatPaired = beatManager?.store?.records() ?: emptyList()
    }

    // SPEC_COVER_PULSE: runtime RECORD_AUDIO request fired when the pulse
    // toggle is flipped ON. Denied = silent static (Thumbnail pre-checks the
    // grant before driving the Visualizer; re-flipping the toggle re-asks).
    val pulsePermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            // No-op: grant state is re-read wherever it is needed.
        }
    val onCoverPulseToggle: (Boolean) -> Unit = { enabled ->
        onCoverPulseChange(enabled)
        if (enabled &&
            ContextCompat.checkSelfPermission(iconContext, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pulsePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Beat streaming drives the same Visualizer as the cover pulse, so enabling it must
    // request RECORD_AUDIO too (streaming with no capture would send nothing, silently).
    val onBeatStreamToggle: (Boolean) -> Unit = { enabled ->
        onBeatStreamEnabledChange(enabled)
        if (enabled) {
            if (ContextCompat.checkSelfPermission(iconContext, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                pulsePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
            showBeatStreamHostDialog = true
        }
    }

    val (defaultOpenTab, onDefaultOpenTabChange) =
        rememberEnumPreference(
            DefaultOpenTabKey,
            defaultValue = NavigationTab.HOME,
        )
    val (playerButtonsStyle, onPlayerButtonsStyleChange) =
        rememberEnumPreference(
            PlayerButtonsStyleKey,
            defaultValue = PlayerButtonsStyle.DEFAULT,
        )
    val (lyricsPosition, onLyricsPositionChange) =
        rememberEnumPreference(
            LyricsTextPositionKey,
            defaultValue = LyricsPosition.CENTER,
        )
    val (lyricsClick, onLyricsClickChange) = rememberPreference(LyricsClickKey, defaultValue = true)
    val (lyricsAlwaysShowBackground, onLyricsAlwaysShowBackgroundChange) =
        rememberPreference(LyricsAlwaysShowBackgroundLinesKey, defaultValue = false)
    val (lyricsActiveByRealTiming, onLyricsActiveByRealTimingChange) =
        rememberPreference(LyricsActiveByRealTimingKey, defaultValue = false)
    val (lyricsNeutralColor, onLyricsNeutralColorChange) =
        rememberPreference(LyricsNeutralColorKey, defaultValue = false)
    val (lyricsShowTranslations, onLyricsShowTranslationsChange) =
        rememberPreference(LyricsShowTranslationsKey, defaultValue = true)
    val (lyricsScroll, onLyricsScrollChange) =
        rememberPreference(
            LyricsScrollKey,
            defaultValue = true,
        )
    val (hideStatusBarOnFullscreen, onHideStatusBarOnFullscreenChange) =
        rememberPreference(
            HideStatusBarOnFullscreenKey,
            defaultValue = false,
        )
    val (respectAgentPositioning, onRespectAgentPositioningChange) = rememberPreference(RespectAgentPositioningKey, defaultValue = true)
    val (experimentalLyrics, onExperimentalLyricsChange) = rememberPreference(ExperimentalLyricsKey, defaultValue = true)

    val (lyricsGlowEffect, onLyricsGlowEffectChange) = rememberPreference(LyricsGlowEffectKey, defaultValue = false)
    val (globalLyricsOffsetMs, onGlobalLyricsOffsetChange) =
        rememberPreference(GlobalLyricsOffsetMsKey, defaultValue = 0)
    var showGlobalLyricsOffsetDialog by remember { mutableStateOf(false) }
    val (lyricsAnimationStyle, onLyricsAnimationStyleChange) =
        rememberEnumPreference(
            LyricsAnimationStyleKey,
            defaultValue = LyricsAnimationStyle.APPLE,
        )
    val (lyricsTextSize, onLyricsTextSizeChange) = rememberPreference(LyricsTextSizeKey, defaultValue = 36f)
    val (lyricsLineSpacing, onLyricsLineSpacingChange) = rememberPreference(LyricsLineSpacingKey, defaultValue = 1.3f)

    var showExperimentalLyricsBetaDialog by remember { mutableStateOf(false) }
    var showLyricsAnimationStyleDialog by remember { mutableStateOf(false) }
    var showLyricsTextSizeDialog by remember { mutableStateOf(false) }
    var showLyricsLineSpacingDialog by remember { mutableStateOf(false) }

    val (sliderStyle, onSliderStyleChange) =
        rememberEnumPreference(
            SliderStyleKey,
            defaultValue = SliderStyle.DEFAULT,
        )
    val (squigglySlider, onSquigglySliderChange) =
        rememberPreference(
            SquigglySliderKey,
            defaultValue = false,
        )
    val (swipeThumbnail, onSwipeThumbnailChange) =
        rememberPreference(
            SwipeThumbnailKey,
            defaultValue = true,
        )
    // SPEC_SPOTIFY_CANVAS spec 8.3: on by default, so the Canvas works with no settings visit.
    val (canvasEnabled, onCanvasEnabledChange) =
        rememberPreference(
            SpotifyCanvasEnabledKey,
            defaultValue = true,
        )
    val (swipeSensitivity, onSwipeSensitivityChange) =
        rememberPreference(
            SwipeSensitivityKey,
            defaultValue = 0.73f,
        )
    val (gridItemSize, onGridItemSizeChange) =
        rememberEnumPreference(
            GridItemsSizeKey,
            defaultValue = GridItemSize.SMALL,
        )

    val (slimNav, onSlimNavChange) =
        rememberPreference(
            SlimNavBarKey,
            defaultValue = false,
        )

    // Density scale preferences
    val context = activity as Context
    val sharedPreferences = remember { context.getSharedPreferences("metrolist_settings", Context.MODE_PRIVATE) }
    val prefDensityScale =
        remember(sharedPreferences) {
            sharedPreferences.getFloat("density_scale_factor", 1.0f)
        }
    val (densityScale, setDensityScale) = rememberPreference(DensityScaleKey, defaultValue = prefDensityScale)
    var showRestartDialog by rememberSaveable { mutableStateOf(false) }
    var showDensityScaleDialog by rememberSaveable { mutableStateOf(false) }

    val onDensityScaleChange: (Float) -> Unit = { newScale ->
        setDensityScale(newScale)
        // Write to SharedPreferences for DensityScaler to read on next startup
        sharedPreferences.edit {
            putFloat("density_scale_factor", newScale)
        }
        showRestartDialog = true
    }

    val (listenTogetherInTopBar, onListenTogetherInTopBarChange) =
        rememberPreference(
            ListenTogetherInTopBarKey,
            defaultValue = true,
        )

    val (swipeToSong, onSwipeToSongChange) =
        rememberPreference(
            SwipeToSongKey,
            defaultValue = false,
        )

    val (swipeToRemoveSong, onSwipeToRemoveSongChange) =
        rememberPreference(
            SwipeToRemoveSongKey,
            defaultValue = false,
        )

    val (showLikedPlaylist, onShowLikedPlaylistChange) =
        rememberPreference(
            ShowLikedPlaylistKey,
            defaultValue = true,
        )
    val (showDownloadedPlaylist, onShowDownloadedPlaylistChange) =
        rememberPreference(
            ShowDownloadedPlaylistKey,
            defaultValue = true,
        )
    val (showTopPlaylist, onShowTopPlaylistChange) =
        rememberPreference(
            ShowTopPlaylistKey,
            defaultValue = true,
        )
    val (showCachedPlaylist, onShowCachedPlaylistChange) =
        rememberPreference(
            ShowCachedPlaylistKey,
            defaultValue = true,
        )
    val (showUploadedPlaylist, onShowUploadedPlaylistChange) =
        rememberPreference(
            ShowUploadedPlaylistKey,
            defaultValue = true,
        )

    val availableBackgroundStyles =
        PlayerBackgroundStyle.entries.filter {
            it != PlayerBackgroundStyle.BLUR || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        }

    val (defaultChip, onDefaultChipChange) =
        rememberEnumPreference(
            key = ChipSortTypeKey,
            defaultValue = LibraryFilter.LIBRARY,
        )

    var showSliderOptionDialog by rememberSaveable {
        mutableStateOf(false)
    }

    var showPlayerBackgroundDialog by rememberSaveable {
        mutableStateOf(false)
    }

    var showPlayerButtonsStyleDialog by rememberSaveable {
        mutableStateOf(false)
    }

    var showLyricsPositionDialog by rememberSaveable {
        mutableStateOf(false)
    }

    if (showLyricsPositionDialog) {
        EnumDialog(
            onDismiss = { showLyricsPositionDialog = false },
            onSelect = {
                onLyricsPositionChange(it)
                showLyricsPositionDialog = false
            },
            title = stringResource(R.string.lyrics_text_position),
            current = lyricsPosition,
            values = LyricsPosition.values().toList(),
            valueText = {
                when (it) {
                    LyricsPosition.LEFT -> stringResource(R.string.left)
                    LyricsPosition.CENTER -> stringResource(R.string.center)
                    LyricsPosition.RIGHT -> stringResource(R.string.right)
                }
            },
        )
    }

    if (showLyricsAnimationStyleDialog) {
        EnumDialog(
            onDismiss = { showLyricsAnimationStyleDialog = false },
            onSelect = {
                onLyricsAnimationStyleChange(it)
                showLyricsAnimationStyleDialog = false
            },
            title = stringResource(R.string.lyrics_animation_style_title),
            current = lyricsAnimationStyle,
            values = LyricsAnimationStyle.values().toList(),
            valueText = {
                when (it) {
                    LyricsAnimationStyle.NONE -> stringResource(R.string.lyrics_animation_none)
                    LyricsAnimationStyle.SIMPLE -> stringResource(R.string.lyrics_animation_simple)
                    LyricsAnimationStyle.EXPRESSIVE -> stringResource(R.string.lyrics_animation_expressive)
                    LyricsAnimationStyle.BRACCATO -> stringResource(R.string.lyrics_animation_braccato)
                    LyricsAnimationStyle.APPLE -> stringResource(R.string.lyrics_animation_apple)
                }
            },
        )
    }

    if (showGlobalLyricsOffsetDialog) {
        DefaultDialog(
            onDismiss = { showGlobalLyricsOffsetDialog = false },
            buttons = {
                TextButton(onClick = { onGlobalLyricsOffsetChange(0) }) {
                    Text(stringResource(R.string.reset))
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = { showGlobalLyricsOffsetDialog = false }) {
                    Text(stringResource(R.string.close))
                }
            },
        ) {
            Column {
                Text(
                    text = stringResource(R.string.global_lyrics_offset),
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.global_lyrics_offset_description),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onGlobalLyricsOffsetChange(globalLyricsOffsetMs - 50) }) {
                        Text(stringResource(R.string.lyrics_editor_earlier))
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "${globalLyricsOffsetMs}ms",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { onGlobalLyricsOffsetChange(globalLyricsOffsetMs + 50) }) {
                        Text(stringResource(R.string.lyrics_editor_later))
                    }
                }
                Slider(
                    value = globalLyricsOffsetMs.coerceIn(-3000, 3000).toFloat(),
                    onValueChange = { onGlobalLyricsOffsetChange(it.toInt()) },
                    valueRange = -3000f..3000f,
                    steps = 119,
                )
            }
        }
    }

    if (showLyricsTextSizeDialog) {
        var tempTextSize by remember { mutableFloatStateOf(lyricsTextSize) }

        DefaultDialog(
            onDismiss = {
                tempTextSize = lyricsTextSize
                showLyricsTextSizeDialog = false
            },
            buttons = {
                TextButton(
                    onClick = {
                        tempTextSize = 36f
                    },
                ) {
                    Text(stringResource(R.string.reset))
                }

                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = {
                        tempTextSize = lyricsTextSize
                        showLyricsTextSizeDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        onLyricsTextSizeChange(tempTextSize)
                        showLyricsTextSizeDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.lyrics_text_size),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                Text(
                    text = "${tempTextSize.roundToInt()} sp",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                Slider(
                    value = tempTextSize,
                    onValueChange = { tempTextSize = it },
                    valueRange = 12f..48f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (showLyricsLineSpacingDialog) {
        var tempLineSpacing by remember { mutableFloatStateOf(lyricsLineSpacing) }

        DefaultDialog(
            onDismiss = {
                tempLineSpacing = lyricsLineSpacing
                showLyricsLineSpacingDialog = false
            },
            buttons = {
                TextButton(
                    onClick = {
                        tempLineSpacing = 1.3f
                    },
                ) {
                    Text(stringResource(R.string.reset))
                }

                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = {
                        tempLineSpacing = lyricsLineSpacing
                        showLyricsLineSpacingDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        onLyricsLineSpacingChange(tempLineSpacing)
                        showLyricsLineSpacingDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.lyrics_line_spacing),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                Text(
                    text = String.format(Locale.US, "%.1f", tempLineSpacing),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                Slider(
                    value = tempLineSpacing,
                    onValueChange = { tempLineSpacing = it },
                    valueRange = 1.0f..3.0f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (showPlayerButtonsStyleDialog) {
        EnumDialog(
            onDismiss = { showPlayerButtonsStyleDialog = false },
            onSelect = {
                onPlayerButtonsStyleChange(it)
                showPlayerButtonsStyleDialog = false
            },
            title = stringResource(R.string.player_buttons_style),
            current = playerButtonsStyle,
            values = PlayerButtonsStyle.values().toList(),
            valueText = {
                when (it) {
                    PlayerButtonsStyle.DEFAULT -> stringResource(R.string.default_style)
                    PlayerButtonsStyle.PRIMARY -> stringResource(R.string.primary_color_style)
                    PlayerButtonsStyle.TERTIARY -> stringResource(R.string.tertiary_color_style)
                }
            },
        )
    }

    if (showPlayerBackgroundDialog) {
        EnumDialog(
            onDismiss = { showPlayerBackgroundDialog = false },
            onSelect = {
                onPlayerBackgroundChange(it)
                showPlayerBackgroundDialog = false
            },
            title = stringResource(R.string.player_background_style),
            current = playerBackground,
            values = availableBackgroundStyles,
            valueText = {
                when (it) {
                    PlayerBackgroundStyle.DEFAULT -> stringResource(R.string.follow_theme)
                    PlayerBackgroundStyle.GRADIENT -> stringResource(R.string.gradient)
                    PlayerBackgroundStyle.BLUR -> stringResource(R.string.player_background_blur)
                }
            },
        )
    }

    if (showMiniPlayerBackgroundDialog) {
        EnumDialog(
            onDismiss = { showMiniPlayerBackgroundDialog = false },
            onSelect = {
                onMiniPlayerBackgroundChange(it)
                showMiniPlayerBackgroundDialog = false
            },
            title = stringResource(R.string.mini_player_background_style),
            current = miniPlayerBackground,
            values = availableMiniPlayerBackgroundStyles,
            valueText = {
                when (it) {
                    MiniPlayerBackgroundStyle.DEFAULT -> stringResource(R.string.follow_theme)
                    MiniPlayerBackgroundStyle.TRANSPARENT -> stringResource(R.string.transparent)
                    MiniPlayerBackgroundStyle.BLUR -> stringResource(R.string.player_background_blur)
                    MiniPlayerBackgroundStyle.GRADIENT -> stringResource(R.string.gradient)
                    MiniPlayerBackgroundStyle.PURE_BLACK -> stringResource(R.string.pure_black)
                }
            },
        )
    }

    // SPEC_MINI_BORDER B2: border glow intensity slider dialog.
    if (showBorderGlowIntensityDialog) {
        var tempBorderGlow by remember { mutableFloatStateOf(borderGlowIntensity.ordinal.toFloat()) }

        DefaultDialog(
            onDismiss = {
                tempBorderGlow = borderGlowIntensity.ordinal.toFloat()
                showBorderGlowIntensityDialog = false
            },
            buttons = {
                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = {
                        tempBorderGlow = borderGlowIntensity.ordinal.toFloat()
                        showBorderGlowIntensityDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        onBorderGlowIntensityChange(BorderGlowIntensity.entries[tempBorderGlow.roundToInt()])
                        showBorderGlowIntensityDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.mini_player_border_glow_intensity),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                Text(
                    text =
                        when (BorderGlowIntensity.entries[tempBorderGlow.roundToInt()]) {
                            BorderGlowIntensity.LOW -> stringResource(R.string.mini_player_border_glow_low)
                            BorderGlowIntensity.MEDIUM -> stringResource(R.string.mini_player_border_glow_medium)
                            BorderGlowIntensity.HIGH -> stringResource(R.string.mini_player_border_glow_high)
                        },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                Slider(
                    value = tempBorderGlow,
                    onValueChange = { tempBorderGlow = it },
                    valueRange = 0f..2f,
                    steps = 1,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // Hotspot intensity slider dialog (1x–30x, default 10x).
    if (showHotspotDialog) {
        var tempHotspot by remember { mutableFloatStateOf(hotspotMult) }

        DefaultDialog(
            onDismiss = {
                tempHotspot = hotspotMult
                showHotspotDialog = false
            },
            buttons = {
                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = {
                        tempHotspot = hotspotMult
                        showHotspotDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        onHotspotMultChange(tempHotspot)
                        showHotspotDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.mini_player_border_hotspot),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )

                Text(
                    text = "${tempHotspot.roundToInt()}x",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                Slider(
                    value = tempHotspot,
                    onValueChange = { tempHotspot = it },
                    valueRange = 1f..30f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // Live wallpaper: glow intensity Low/Med/High, mirroring the MiniPlayer dialog above.
    if (showHomeRingIntensityDialog) {
        var tempHomeIntensity by remember { mutableFloatStateOf(homeRingIntensity.ordinal.toFloat()) }

        DefaultDialog(
            onDismiss = {
                tempHomeIntensity = homeRingIntensity.ordinal.toFloat()
                showHomeRingIntensityDialog = false
            },
            buttons = {
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        tempHomeIntensity = homeRingIntensity.ordinal.toFloat()
                        showHomeRingIntensityDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        onHomeRingIntensityChange(BorderGlowIntensity.entries[tempHomeIntensity.roundToInt()])
                        showHomeRingIntensityDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.home_ring_intensity),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                Text(
                    text =
                        when (BorderGlowIntensity.entries[tempHomeIntensity.roundToInt()]) {
                            BorderGlowIntensity.LOW -> stringResource(R.string.mini_player_border_glow_low)
                            BorderGlowIntensity.MEDIUM -> stringResource(R.string.mini_player_border_glow_medium)
                            BorderGlowIntensity.HIGH -> stringResource(R.string.mini_player_border_glow_high)
                        },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                Slider(
                    value = tempHomeIntensity,
                    onValueChange = { tempHomeIntensity = it },
                    valueRange = 0f..2f,
                    steps = 1,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // Live wallpaper: snare strobe peak alpha. Capped at 0.6 — these are small flashes,
    // never a full-screen strobe (photosensitivity).
    if (showHomeRingStrobeDialog) {
        var tempStrobe by remember { mutableFloatStateOf(homeRingStrobeIntensity) }
        var tempStrobeRefractory by remember { mutableFloatStateOf(homeRingStrobeRefractory.toFloat()) }

        DefaultDialog(
            onDismiss = {
                tempStrobe = homeRingStrobeIntensity
                showHomeRingStrobeDialog = false
            },
            buttons = {
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        tempStrobe = homeRingStrobeIntensity
                        showHomeRingStrobeDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        onHomeRingStrobeIntensityChange(tempStrobe)
                        onHomeRingStrobeRefractoryChange(tempStrobeRefractory.toLong())
                        showHomeRingStrobeDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.home_ring_strobe_intensity),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                Text(
                    text = stringResource(R.string.home_ring_strobe_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                Slider(
                    value = tempStrobe,
                    onValueChange = { tempStrobe = it },
                    valueRange = 0.25f..0.6f,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.home_ring_strobe_refractory),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                Slider(
                    value = tempStrobeRefractory,
                    onValueChange = { tempStrobeRefractory = it },
                    valueRange = 50f..500f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // Live wallpaper: orbiting-dot strength, 1x–30x, default 10x (same shape as the
    // MiniPlayer hotspot slider but its own preference — they must not affect each other).
    if (showHomeRingHotspotDialog) {
        var tempHomeHotspot by remember { mutableFloatStateOf(homeRingHotspot) }

        DefaultDialog(
            onDismiss = {
                tempHomeHotspot = homeRingHotspot
                showHomeRingHotspotDialog = false
            },
            buttons = {
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        tempHomeHotspot = homeRingHotspot
                        showHomeRingHotspotDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        onHomeRingHotspotChange(tempHomeHotspot)
                        showHomeRingHotspotDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.home_ring_hotspot),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Text(
                    text = "${tempHomeHotspot.roundToInt()}x",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                Slider(
                    value = tempHomeHotspot,
                    onValueChange = { tempHomeHotspot = it },
                    // Wallpaper goes to 60x; the ring's own alpha is clamped in the shader,
                    // so a strong setting saturates into a longer comet tail rather than
                    // blowing out. The MiniPlayer slider above stays at 30x.
                    valueRange = 1f..60f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // Which rings get the crisp core stroke. A checklist rather than one switch, because
    // the effect suits the wide flat rings better than the small rounded ones - and because
    // a subset ("only the two wide ones") is the common case.
    if (showHomeRingStrokeDialog) {
        var tempRings by remember { mutableStateOf(homeRingStrokeRings) }

        DefaultDialog(
            onDismiss = { showHomeRingStrokeDialog = false },
            buttons = {
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        onHomeRingStrokeRingsChange(emptySet())
                        showHomeRingStrokeDialog = false
                    },
                ) {
                    Text(stringResource(R.string.home_ring_stroke_none_btn))
                }
                TextButton(
                    onClick = {
                        onHomeRingStrokeRingsChange(tempRings)
                        showHomeRingStrokeDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.home_ring_stroke),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                HOME_RING_STROKE_OPTIONS.forEach { (id, labelRes) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                tempRings = if (id in tempRings) tempRings - id else tempRings + id
                            }
                            .padding(vertical = 10.dp),
                    ) {
                        Checkbox(
                            checked = id in tempRings,
                            onCheckedChange = {
                                tempRings = if (id in tempRings) tempRings - id else tempRings + id
                            },
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }

    // SPEC_COVER_PULSE Phase 1: Low/Med/High intensity via slider dialog
    // (mirrors the swipe-sensitivity slider dialog pattern).
    if (showBeatStreamHostDialog || showBeatStreamPortDialog) {
        val editingHost = showBeatStreamHostDialog
        var tempValue by rememberSaveable(editingHost) {
            mutableStateOf(if (editingHost) beatStreamHost else beatStreamPort.toString())
        }

        AlertDialog(
            onDismissRequest = {
                if (editingHost) showBeatStreamHostDialog = false else showBeatStreamPortDialog = false
            },
            title = {
                Text(
                    stringResource(
                        if (editingHost) R.string.beat_stream_host else R.string.beat_stream_port,
                    ),
                )
            },
            text = {
                OutlinedTextField(
                    value = tempValue,
                    onValueChange = { tempValue = it },
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = if (editingHost) KeyboardType.Text else KeyboardType.Number,
                        ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (editingHost) {
                            onBeatStreamHostChange(tempValue.trim())
                            showBeatStreamHostDialog = false
                            showBeatStreamPortDialog = true
                        } else {
                            tempValue.toIntOrNull()?.let { onBeatStreamPortChange(it.coerceIn(1, 65535)) }
                            showBeatStreamPortDialog = false
                        }
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        if (editingHost) showBeatStreamHostDialog = false else showBeatStreamPortDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    // Beat transfer pairing dialogs (Phase 4a).
    if (beatPairStep == 1 && beatFound.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { beatPairStep = 0 },
            title = { Text(stringResource(R.string.beat_transfer_pair_device)) },
            text = {
                Column {
                    beatFound.forEach { found ->
                        TextButton(onClick = {
                            beatTarget = found
                            beatPairStep = 2
                            beatCodeInput = ""
                        }) { Text(found.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { beatPairStep = 0 }) { Text(stringResource(R.string.beat_transfer_cancel)) }
            },
        )
    }
    if (beatPairStep == 2 && beatTarget != null) {
        AlertDialog(
            onDismissRequest = { beatPairStep = 1 },
            title = { Text(stringResource(R.string.beat_transfer_enter_code)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = beatCodeInput,
                        onValueChange = { beatCodeInput = it.filter(Char::isDigit).take(6) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    )
                    beatStatus?.let { Text(it) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = beatCodeInput.length == 6,
                    onClick = {
                        val target = beatTarget ?: return@TextButton
                        beatStatus = null
                        beatScope.launch(Dispatchers.IO) {
                            val result: com.metrolist.music.beattransfer.BeatResult = runCatching {
                                beatManager?.pairWith(target.host, target.port, beatCodeInput)
                            }.getOrElse { com.metrolist.music.beattransfer.BeatResult.Failed(it.message ?: "error") }
                                ?: com.metrolist.music.beattransfer.BeatResult.Failed("error")
                            withContext(Dispatchers.Main) {
                                when (result) {
                                    is com.metrolist.music.beattransfer.BeatResult.Done -> {
                                        beatPaired = beatManager?.store?.records() ?: emptyList()
                                        beatPairStep = 0
                                        beatStatus = context.getString(R.string.beat_transfer_paired)
                                    }
                                    is com.metrolist.music.beattransfer.BeatResult.Failed ->
                                        beatStatus = if (result.reason.contains("match")) {
                                            context.getString(R.string.beat_transfer_wrong_code)
                                        } else result.reason
                                    else -> beatStatus = context.getString(R.string.beat_transfer_failed)
                                }
                            }
                        }
                    },
                ) { Text(stringResource(R.string.beat_transfer_pair)) }
            },
            dismissButton = {
                TextButton(onClick = { beatPairStep = 1 }) { Text(stringResource(R.string.beat_transfer_cancel)) }
            },
        )
    }
    if (beatRemoveTarget != null) {
        AlertDialog(
            onDismissRequest = { beatRemoveTarget = null },
            title = { Text(stringResource(R.string.beat_transfer_remove_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    beatManager?.removeDevice(beatRemoveTarget!!)
                    beatPaired = beatManager?.store?.records() ?: emptyList()
                    beatRemoveTarget = null
                }) { Text(stringResource(R.string.beat_transfer_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { beatRemoveTarget = null }) { Text(stringResource(R.string.beat_transfer_cancel)) }
            },
        )
    }
    beatStatus?.let { msg ->
        LaunchedEffect(msg) {
            snackbarHostState.showSnackbar(msg)
            beatStatus = null
        }
    }

    if (showPulseIntensityDialog) {
        var tempIntensity by remember { mutableFloatStateOf(pulseIntensity.ordinal.toFloat()) }

        DefaultDialog(
            onDismiss = {
                tempIntensity = pulseIntensity.ordinal.toFloat()
                showPulseIntensityDialog = false
            },
            buttons = {
                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = {
                        tempIntensity = pulseIntensity.ordinal.toFloat()
                        showPulseIntensityDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        onPulseIntensityChange(CoverPulseIntensity.entries[tempIntensity.roundToInt()])
                        showPulseIntensityDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.player_cover_pulse_intensity),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                Text(
                    text =
                        when (CoverPulseIntensity.entries[tempIntensity.roundToInt()]) {
                            CoverPulseIntensity.LOW -> stringResource(R.string.player_cover_pulse_low)
                            CoverPulseIntensity.MEDIUM -> stringResource(R.string.player_cover_pulse_medium)
                            CoverPulseIntensity.HIGH -> stringResource(R.string.player_cover_pulse_high)
                        },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                Slider(
                    value = tempIntensity,
                    onValueChange = { tempIntensity = it },
                    valueRange = 0f..2f,
                    steps = 1,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    var showDefaultOpenTabDialog by rememberSaveable {
        mutableStateOf(false)
    }

    if (showDefaultOpenTabDialog) {
        EnumDialog(
            onDismiss = { showDefaultOpenTabDialog = false },
            onSelect = {
                onDefaultOpenTabChange(it)
                showDefaultOpenTabDialog = false
            },
            title = stringResource(R.string.default_open_tab),
            current = defaultOpenTab,
            values = NavigationTab.values().toList(),
            valueText = {
                when (it) {
                    NavigationTab.HOME -> stringResource(R.string.home)
                    NavigationTab.SEARCH -> stringResource(R.string.search)
                    NavigationTab.LIBRARY -> stringResource(R.string.filter_library)
                }
            },
        )
    }

    var showDefaultChipDialog by rememberSaveable {
        mutableStateOf(false)
    }

    if (showDefaultChipDialog) {
        EnumDialog(
            onDismiss = { showDefaultChipDialog = false },
            onSelect = {
                onDefaultChipChange(it)
                showDefaultChipDialog = false
            },
            title = stringResource(R.string.default_lib_chips),
            current = defaultChip,
            values = LibraryFilter.values().toList(),
            valueText = {
                when (it) {
                    LibraryFilter.SONGS -> stringResource(R.string.songs)
                    LibraryFilter.ARTISTS -> stringResource(R.string.artists)
                    LibraryFilter.ALBUMS -> stringResource(R.string.albums)
                    LibraryFilter.PLAYLISTS -> stringResource(R.string.playlists)
                    LibraryFilter.PODCASTS -> stringResource(R.string.filter_podcasts)
                    LibraryFilter.LIBRARY -> stringResource(R.string.filter_library)
                }
            },
        )
    }

    var showGridSizeDialog by rememberSaveable {
        mutableStateOf(false)
    }

    if (showGridSizeDialog) {
        EnumDialog(
            onDismiss = { showGridSizeDialog = false },
            onSelect = {
                onGridItemSizeChange(it)
                showGridSizeDialog = false
            },
            title = stringResource(R.string.grid_cell_size),
            current = gridItemSize,
            values = GridItemSize.values().toList(),
            valueText = {
                when (it) {
                    GridItemSize.BIG -> stringResource(R.string.big)
                    GridItemSize.SMALL -> stringResource(R.string.small)
                }
            },
        )
    }

    if (showRestartDialog) {
        DefaultDialog(
            onDismiss = { showRestartDialog = false },
            buttons = {
                TextButton(
                    onClick = { showRestartDialog = false },
                ) {
                    Text(text = stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        showRestartDialog = false
                        val intent =
                            context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            }
                        context.startActivity(intent)
                        Runtime.getRuntime().exit(0)
                    },
                ) {
                    Text(text = stringResource(R.string.restart))
                }
            },
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.restart_required),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(R.string.density_restart_message),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

    if (showDensityScaleDialog) {
        DefaultDialog(
            onDismiss = { showDensityScaleDialog = false },
            buttons = {
                TextButton(
                    onClick = { showDensityScaleDialog = false },
                ) {
                    Text(text = stringResource(android.R.string.cancel))
                }
            },
        ) {
            Column {
                DensityScale.entries.forEach { scale ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onDensityScaleChange(scale.value)
                                    showDensityScaleDialog = false
                                }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = scale.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color =
                                if (densityScale == scale.value) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                        )
                    }
                }
            }
        }
    }

    if (showSliderOptionDialog) {
        DefaultDialog(
            buttons = {
                TextButton(
                    onClick = { showSliderOptionDialog = false },
                ) {
                    Text(text = stringResource(android.R.string.cancel))
                }
            },
            onDismiss = {
                showSliderOptionDialog = false
            },
        ) {
            val sliderPreviewColors =
                PlayerSliderColors.getSliderColors(
                    MaterialTheme.colorScheme.primary,
                    PlayerBackgroundStyle.DEFAULT,
                    isSystemInDarkTheme(),
                )

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier =
                            Modifier
                                .aspectRatio(1f)
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .border(
                                    1.dp,
                                    if (sliderStyle == SliderStyle.DEFAULT &&
                                        !squigglySlider
                                    ) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                    RoundedCornerShape(16.dp),
                                ).clickable {
                                    onSliderStyleChange(SliderStyle.DEFAULT)
                                    onSquigglySliderChange(false)
                                    showSliderOptionDialog = false
                                }.padding(12.dp),
                    ) {
                        val sliderValue = 0.35f
                        Slider(
                            value = sliderValue,
                            valueRange = 0f..1f,
                            onValueChange = { /* preview only */ },
                            colors = sliderPreviewColors,
                            enabled = false,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = stringResource(R.string.default_),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier =
                            Modifier
                                .aspectRatio(1f)
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .border(
                                    1.dp,
                                    if (sliderStyle == SliderStyle.WAVY &&
                                        !squigglySlider
                                    ) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                    RoundedCornerShape(16.dp),
                                ).clickable {
                                    onSliderStyleChange(SliderStyle.WAVY)
                                    onSquigglySliderChange(false)
                                    showSliderOptionDialog = false
                                }.padding(12.dp),
                    ) {
                        val sliderValue = 0.5f
                        WavySlider(
                            value = sliderValue,
                            valueRange = 0f..1f,
                            onValueChange = { /* preview only */ },
                            colors = sliderPreviewColors,
                            modifier = Modifier.weight(1f),
                            isPlaying = true,
                            enabled = false,
                        )
                        Text(
                            text = stringResource(R.string.wavy),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier =
                            Modifier
                                .aspectRatio(1f)
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .border(
                                    1.dp,
                                    if (sliderStyle ==
                                        SliderStyle.SLIM
                                    ) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                    RoundedCornerShape(16.dp),
                                ).clickable {
                                    onSliderStyleChange(SliderStyle.SLIM)
                                    onSquigglySliderChange(false)
                                    showSliderOptionDialog = false
                                }.padding(12.dp),
                    ) {
                        val sliderValue = 0.65f
                        Slider(
                            value = sliderValue,
                            valueRange = 0f..1f,
                            onValueChange = { /* preview only */ },
                            thumb = { Spacer(modifier = Modifier.size(0.dp)) },
                            track = { sliderState ->
                                PlayerSliderTrack(
                                    sliderState = sliderState,
                                    colors = sliderPreviewColors,
                                )
                            },
                            colors = sliderPreviewColors,
                            enabled = false,
                            modifier = Modifier.weight(1f),
                        )

                        Text(
                            text = stringResource(R.string.slim),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier =
                            Modifier
                                .aspectRatio(1f)
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .border(
                                    1.dp,
                                    if (sliderStyle == SliderStyle.WAVY &&
                                        squigglySlider
                                    ) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                    RoundedCornerShape(16.dp),
                                ).clickable {
                                    onSliderStyleChange(SliderStyle.WAVY)
                                    onSquigglySliderChange(true)
                                    showSliderOptionDialog = false
                                }.padding(12.dp),
                    ) {
                        val sliderValue = 0.5f
                        SquigglySlider(
                            value = sliderValue,
                            valueRange = 0f..1f,
                            onValueChange = { /* preview only */ },
                            modifier = Modifier.weight(1f),
                            enabled = false,
                            colors = sliderPreviewColors,
                            isPlaying = true,
                        )
                        Text(
                            text = stringResource(R.string.squiggly),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    Column(
        Modifier
            .windowInsetsPadding(LocalPlayerAwareWindowInsets.current)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Material3SettingsGroup(
            title = stringResource(R.string.theme),
            items =
                buildList {
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.speed),
                            title = { Text(stringResource(R.string.enable_high_refresh_rate)) },
                            description = { Text(stringResource(R.string.enable_high_refresh_rate_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = enableHighRefreshRate,
                                    onCheckedChange = onEnableHighRefreshRateChange,
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (enableHighRefreshRate) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onEnableHighRefreshRateChange(!enableHighRefreshRate) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.fullscreen),
                            title = { Text(stringResource(R.string.enable_landscape_scaling)) },
                            description = { Text(stringResource(R.string.enable_landscape_scaling_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = enableLandscapeScaling,
                                    onCheckedChange = onEnableLandscapeScalingChange,
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (enableLandscapeScaling) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onEnableLandscapeScalingChange(!enableLandscapeScaling) },
                        ),
                    )
                    // Only show dynamic theme option when using the default/dynamic color
                    // When a custom color is selected, dynamic theme is automatically disabled
                    if (!isUsingCustomColor) {
                        add(
                            Material3SettingsItem(
                                icon = painterResource(R.drawable.palette),
                                title = { Text(stringResource(R.string.enable_dynamic_theme)) },
                                trailingContent = {
                                    Switch(
                                        checked = dynamicTheme,
                                        onCheckedChange = onDynamicThemeChange,
                                        thumbContent = {
                                            Icon(
                                                painter =
                                                    painterResource(
                                                        id = if (dynamicTheme) R.drawable.check else R.drawable.close,
                                                    ),
                                                contentDescription = null,
                                                modifier = Modifier.size(SwitchDefaults.IconSize),
                                            )
                                        },
                                    )
                                },
                                onClick = { onDynamicThemeChange(!dynamicTheme) },
                            ),
                        )
                    }
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.palette),
                            title = { Text(stringResource(R.string.enable_dynamic_icon)) },
                            description = { Text(stringResource(R.string.enable_dynamic_icon_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = enableDynamicIcon,
                                    onCheckedChange = onEnableDynamicIconChange,
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (enableDynamicIcon) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onEnableDynamicIconChange(!enableDynamicIcon) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.palette),
                            title = { Text(stringResource(R.string.theme)) },
                            description = { Text(stringResource(R.string.theme_desc)) },
                            onClick = { navController.navigate("settings/appearance/theme") },
                        ),
                    )
                },
        )

        Spacer(modifier = Modifier.height(27.dp))

        val (pureBlackMiniPlayer, onPureBlackMiniPlayerChange) =
            rememberPreference(
                PureBlackMiniPlayerKey,
                defaultValue = false,
            )

        Material3SettingsGroup(
            title = stringResource(id = R.string.mini_player),
            items =
                buildList {
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.nav_bar),
                            title = { Text(stringResource(R.string.new_mini_player_design)) },
                            trailingContent = {
                                Switch(
                                    checked = useNewMiniPlayerDesign,
                                    onCheckedChange = onUseNewMiniPlayerDesignChange,
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (useNewMiniPlayerDesign) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onUseNewMiniPlayerDesignChange(!useNewMiniPlayerDesign) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.gradient),
                            title = {
                                Text(
                                    text = stringResource(R.string.mini_player_background_style),
                                    color =
                                        if (!useNewMiniPlayerDesign) {
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                )
                            },
                            description = {
                                Text(
                                    text =
                                        if (!useNewMiniPlayerDesign) {
                                            stringResource(R.string.mini_player_background_not_available)
                                        } else {
                                            when (miniPlayerBackground) {
                                                MiniPlayerBackgroundStyle.DEFAULT -> stringResource(R.string.follow_theme)
                                                MiniPlayerBackgroundStyle.TRANSPARENT -> stringResource(R.string.transparent)
                                                MiniPlayerBackgroundStyle.BLUR -> stringResource(R.string.player_background_blur)
                                                MiniPlayerBackgroundStyle.GRADIENT -> stringResource(R.string.gradient)
                                                MiniPlayerBackgroundStyle.PURE_BLACK -> stringResource(R.string.pure_black)
                                            }
                                        },
                                    color =
                                        if (!useNewMiniPlayerDesign) {
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                )
                            },
                            onClick = { if (useNewMiniPlayerDesign) showMiniPlayerBackgroundDialog = true },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.music_note),
                            title = { Text(stringResource(R.string.mini_player_border_glow)) },
                            description = { Text(stringResource(R.string.mini_player_border_glow_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = borderGlow,
                                    onCheckedChange = onBorderGlowChange,
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (borderGlow) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onBorderGlowChange(!borderGlow) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.sliders),
                            title = { Text(stringResource(R.string.mini_player_border_glow_intensity)) },
                            description = {
                                Text(
                                    when (borderGlowIntensity) {
                                        BorderGlowIntensity.LOW -> stringResource(R.string.mini_player_border_glow_low)
                                        BorderGlowIntensity.MEDIUM -> stringResource(R.string.mini_player_border_glow_medium)
                                        BorderGlowIntensity.HIGH -> stringResource(R.string.mini_player_border_glow_high)
                                    },
                                )
                            },
                            onClick = { showBorderGlowIntensityDialog = true },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.sliders),
                            title = { Text(stringResource(R.string.mini_player_border_hotspot)) },
                            description = { Text("${hotspotMult.roundToInt()}x") },
                            onClick = { showHotspotDialog = true },
                        ),
                    )
                },
        )

        Spacer(modifier = Modifier.height(27.dp))

        // ── Live wallpaper ────────────────────────────────────────────────
        // SPEC_HOME_WALLPAPER_RINGS.md. Enabling fires the system live-wallpaper prompt
        // directly at our component, so the user never browses a picker.
        Material3SettingsGroup(
            title = stringResource(id = R.string.home_ring_group),
            items =
                buildList {
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.music_note),
                            title = { Text(stringResource(R.string.home_ring_wallpaper)) },
                            description = {
                                Text(
                                    if (homeRingOn) {
                                        stringResource(R.string.home_ring_wallpaper_on)
                                    } else {
                                        stringResource(R.string.home_ring_wallpaper_off)
                                    },
                                )
                            },
                            trailingContent = {
                                Switch(
                                    checked = homeRingOn,
                                    onCheckedChange = { requested ->
                                        if (requested) {
                                            applyHomeWallpaper(context, onHomeRingChange)
                                        } else {
                                            // Android has no API to *unset* a live wallpaper, so
                                            // "off" must actually clear it. A preference flip alone
                                            // leaves the service bound and the rings drawing.
                                            runCatching {
                                                WallpaperManager.getInstance(context).clear()
                                            }.onFailure {
                                                Toast.makeText(
                                                    context,
                                                    R.string.home_ring_disable_failed,
                                                    Toast.LENGTH_LONG,
                                                ).show()
                                            }
                                            onHomeRingChange(false)
                                        }
                                    },
                                    thumbContent = {
                                        Icon(
                                            painter = painterResource(
                                                id = if (homeRingOn) R.drawable.check else R.drawable.close,
                                            ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = {
                                if (homeRingOn) {
                                    runCatching {
                                        WallpaperManager.getInstance(context).clear()
                                    }.onFailure {
                                        Toast.makeText(
                                            context,
                                            R.string.home_ring_disable_failed,
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                    onHomeRingChange(false)
                                } else {
                                    applyHomeWallpaper(context, onHomeRingChange)
                                }
                            },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.sliders),
                            title = { Text(stringResource(R.string.home_ring_intensity)) },
                            description = {
                                Text(
                                    when (homeRingIntensity) {
                                        BorderGlowIntensity.LOW -> stringResource(R.string.mini_player_border_glow_low)
                                        BorderGlowIntensity.MEDIUM -> stringResource(R.string.mini_player_border_glow_medium)
                                        BorderGlowIntensity.HIGH -> stringResource(R.string.mini_player_border_glow_high)
                                    },
                                )
                            },
                            onClick = { showHomeRingIntensityDialog = true },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.sliders),
                            title = { Text(stringResource(R.string.home_ring_hotspot)) },
                            description = { Text("${homeRingHotspot.roundToInt()}x") },
                            onClick = { showHomeRingHotspotDialog = true },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.graphic_eq),
                            title = { Text(stringResource(R.string.home_ring_stroke)) },
                            description = {
                                Text(
                                    if (homeRingStrokeRings.isEmpty()) {
                                        stringResource(R.string.home_ring_stroke_none)
                                    } else {
                                        stringResource(R.string.home_ring_stroke_count, homeRingStrokeRings.size)
                                    },
                                )
                            },
                            onClick = { showHomeRingStrokeDialog = true },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.graphic_eq),
                            title = { Text(stringResource(R.string.home_ring_strobe)) },
                            description = {
                                Text(stringResource(R.string.home_ring_strobe_desc))
                            },
                            trailingContent = {
                                Switch(
                                    checked = homeRingStrobeEnabled,
                                    onCheckedChange = onHomeRingStrobeEnabledChange,
                                )
                            },
                            onClick = {
                                onHomeRingStrobeEnabledChange(!homeRingStrobeEnabled)
                            },
                        ),
                    )
                    if (homeRingStrobeEnabled) {
                        add(
                            Material3SettingsItem(
                                icon = painterResource(R.drawable.sliders),
                                title = { Text(stringResource(R.string.home_ring_strobe_intensity)) },
                                description = {
                                    Text("${(homeRingStrobeIntensity * 100).roundToInt()}%")
                                },
                                onClick = { showHomeRingStrobeDialog = true },
                            ),
                        )
                    }
                },
        )

        Spacer(modifier = Modifier.height(27.dp))

        var showSensitivityDialog by rememberSaveable { mutableStateOf(false) }

        Material3SettingsGroup(
            title = stringResource(R.string.player),
            items =
                listOf(
                    // SPEC_SPOTIFY_CANVAS spec 8.3: first row of the Player group, by user
                    // decision. This is the group the user named when placing the switch, so it
                    // lives here and not in the separate "Player and audio" screen.
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.graphic_eq),
                        title = { Text(stringResource(R.string.canvas_enable)) },
                        description = {
                            // No login subtitle any more: Canvas works signed out via the
                            // anonymous + public-index fallback (2026-12-26 decision), so
                            // nothing is missing when logged out.
                            Text(stringResource(R.string.canvas_enable_description))
                        },
                        trailingContent = {
                            Switch(
                                checked = canvasEnabled,
                                onCheckedChange = onCanvasEnabledChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (canvasEnabled) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onCanvasEnabledChange(!canvasEnabled) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.palette),
                        title = { Text(stringResource(R.string.new_player_design)) },
                        trailingContent = {
                            Switch(
                                checked = useNewPlayerDesign,
                                onCheckedChange = onUseNewPlayerDesignChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (useNewPlayerDesign) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onUseNewPlayerDesignChange(!useNewPlayerDesign) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.music_note),
                        title = { Text(stringResource(R.string.player_cover_pulse)) },
                        description = { Text(stringResource(R.string.player_cover_pulse_desc)) },
                        trailingContent = {
                            Switch(
                                checked = coverPulse,
                                onCheckedChange = onCoverPulseToggle,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (coverPulse) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onCoverPulseToggle(!coverPulse) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.sliders),
                        title = { Text(stringResource(R.string.player_cover_pulse_intensity)) },
                        description = {
                            Text(
                                when (pulseIntensity) {
                                    CoverPulseIntensity.LOW -> stringResource(R.string.player_cover_pulse_low)
                                    CoverPulseIntensity.MEDIUM -> stringResource(R.string.player_cover_pulse_medium)
                                    CoverPulseIntensity.HIGH -> stringResource(R.string.player_cover_pulse_high)
                                },
                            )
                        },
                        onClick = { showPulseIntensityDialog = true },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.music_note),
                        title = { Text(stringResource(R.string.beat_stream_title)) },
                        description = { Text(stringResource(R.string.beat_stream_desc)) },
                        trailingContent = {
                            Switch(
                                checked = beatStreamEnabled,
                                onCheckedChange = onBeatStreamToggle,
                            )
                        },
                        onClick = { onBeatStreamToggle(!beatStreamEnabled) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.music_note),
                        title = { Text(stringResource(R.string.beat_stream_host)) },
                        description = {
                            Text(
                                if (beatStreamEnabled) {
                                    beatStreamHost.ifEmpty { "—" } + ":" + beatStreamPort.toString()
                                } else {
                                    stringResource(R.string.beat_stream_desc)
                                },
                            )
                        },
                        onClick = { showBeatStreamHostDialog = true },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.music_note),
                        title = { Text(stringResource(R.string.beat_transfer_title)) },
                        description = { Text(stringResource(R.string.beat_transfer_desc)) },
                        trailingContent = {
                            Switch(
                                checked = beatTransferEnabled,
                                onCheckedChange = { on ->
                                    onBeatTransferEnabledChange(on)
                                    if (!on) beatManager?.closePairingWindow()
                                },
                            )
                        },
                        onClick = {
                            val next = !beatTransferEnabled
                            onBeatTransferEnabledChange(next)
                            if (!next) beatManager?.closePairingWindow()
                        },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.music_note),
                        title = { Text(stringResource(R.string.beat_transfer_pair_device)) },
                        description = {
                            Text(
                                when (beatPairStep) {
                                    1 -> stringResource(R.string.beat_transfer_searching)
                                    2 -> stringResource(R.string.beat_transfer_enter_code)
                                    3 -> stringResource(R.string.beat_transfer_code_shown)
                                    else -> stringResource(R.string.beat_transfer_pair_device)
                                }
                            )
                        },
                        onClick = {
                            if (!beatTransferEnabled) onBeatTransferEnabledChange(true)
                            beatManager?.openPairingWindow()
                            beatPairStep = 1
                            beatStatus = null
                            beatScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val found = beatManager?.discover() ?: emptyList()
                                beatFound = found
                                withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    if (found.isEmpty()) {
                                        beatStatus = context.getString(R.string.beat_transfer_no_devices)
                                        beatPairStep = 0
                                    }
                                }
                            }
                        },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.music_note),
                        title = { Text(stringResource(R.string.beat_transfer_show_code)) },
                        description = {
                            Text(
                                beatShownCode?.first ?: stringResource(R.string.beat_transfer_show_code)
                            )
                        },
                        onClick = {
                            if (!beatTransferEnabled) onBeatTransferEnabledChange(true)
                            beatManager?.openPairingWindow()
                            beatManager?.mintShownCode()
                            beatPairStep = 3
                        },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.music_note),
                        title = { Text(stringResource(R.string.beat_transfer_paired_devices)) },
                        description = {
                            Text(
                                if (beatPaired.isEmpty()) stringResource(R.string.beat_transfer_not_paired)
                                else beatPaired.joinToString { it.displayName }
                            )
                        },
                        onClick = { },
                    ),
                    *beatPaired.map { rec ->
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.music_note),
                            title = { Text(rec.displayName) },
                            description = { Text(rec.appType) },
                            trailingContent = {
                                androidx.compose.foundation.layout.Row {
                                    TextButton(onClick = {
                                        beatScope.launch {
                                            val sent = withContext(Dispatchers.IO) { beatManager?.sendCurrentSong(rec.deviceId) }
                                            sent?.let { Toast.makeText(beatContext, it.text, Toast.LENGTH_LONG).show() }
                                        }
                                    }) { Text("Send song") }
                                    TextButton(onClick = { beatRemoveTarget = rec.deviceId }) {
                                        Text(stringResource(R.string.beat_transfer_remove))
                                    }
                                }
                            },
                            onClick = { },
                        )
                    }.toTypedArray(),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.gradient),
                        title = { Text(stringResource(R.string.player_background_style)) },
                        description = {
                            Text(
                                when (playerBackground) {
                                    PlayerBackgroundStyle.DEFAULT -> stringResource(R.string.follow_theme)
                                    PlayerBackgroundStyle.GRADIENT -> stringResource(R.string.gradient)
                                    PlayerBackgroundStyle.BLUR -> stringResource(R.string.player_background_blur)
                                },
                            )
                        },
                        onClick = { showPlayerBackgroundDialog = true },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.hide_image),
                        title = { Text(stringResource(R.string.hide_player_thumbnail)) },
                        description = { Text(stringResource(R.string.hide_player_thumbnail_desc)) },
                        trailingContent = {
                            Switch(
                                checked = hidePlayerThumbnail,
                                onCheckedChange = onHidePlayerThumbnailChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (hidePlayerThumbnail) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onHidePlayerThumbnailChange(!hidePlayerThumbnail) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.crop),
                        title = { Text(stringResource(R.string.crop_album_art)) },
                        description = { Text(stringResource(R.string.crop_album_art_desc)) },
                        trailingContent = {
                            Switch(
                                checked = cropAlbumArt,
                                onCheckedChange = onCropAlbumArtChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (cropAlbumArt) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onCropAlbumArtChange(!cropAlbumArt) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.palette),
                        title = { Text(stringResource(R.string.player_buttons_style)) },
                        description = {
                            Text(
                                when (playerButtonsStyle) {
                                    PlayerButtonsStyle.DEFAULT -> stringResource(R.string.default_style)
                                    PlayerButtonsStyle.PRIMARY -> stringResource(R.string.primary_color_style)
                                    PlayerButtonsStyle.TERTIARY -> stringResource(R.string.tertiary_color_style)
                                },
                            )
                        },
                        onClick = { showPlayerButtonsStyleDialog = true },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.sliders),
                        title = { Text(stringResource(R.string.player_slider_style)) },
                        description = {
                            Text(
                                when (sliderStyle) {
                                    SliderStyle.DEFAULT -> {
                                        stringResource(R.string.default_)
                                    }

                                    SliderStyle.WAVY -> {
                                        if (squigglySlider) {
                                            stringResource(R.string.squiggly)
                                        } else {
                                            stringResource(
                                                R.string.wavy,
                                            )
                                        }
                                    }

                                    SliderStyle.SLIM -> {
                                        stringResource(R.string.slim)
                                    }
                                },
                            )
                        },
                        onClick = { showSliderOptionDialog = true },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.swipe),
                        title = { Text(stringResource(R.string.enable_swipe_thumbnail)) },
                        trailingContent = {
                            Switch(
                                checked = swipeThumbnail,
                                onCheckedChange = onSwipeThumbnailChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (swipeThumbnail) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onSwipeThumbnailChange(!swipeThumbnail) },
                    ),
                ) +
                    if (swipeThumbnail) {
                        listOf(
                            Material3SettingsItem(
                                icon = painterResource(R.drawable.tune),
                                title = { Text(stringResource(R.string.swipe_sensitivity)) },
                                description = {
                                    Text(
                                        stringResource(
                                            R.string.sensitivity_percentage,
                                            (swipeSensitivity * 100).roundToInt(),
                                        ),
                                    )
                                },
                                onClick = { showSensitivityDialog = true },
                            ),
                        )
                    } else {
                        emptyList()
                    },
        )

        if (showSensitivityDialog) {
            var tempSensitivity by remember { mutableFloatStateOf(swipeSensitivity) }

            DefaultDialog(
                onDismiss = {
                    tempSensitivity = swipeSensitivity
                    showSensitivityDialog = false
                },
                buttons = {
                    TextButton(
                        onClick = {
                            tempSensitivity = 0.73f
                        },
                    ) {
                        Text(stringResource(R.string.reset))
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    TextButton(
                        onClick = {
                            tempSensitivity = swipeSensitivity
                            showSensitivityDialog = false
                        },
                    ) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    TextButton(
                        onClick = {
                            onSwipeSensitivityChange(tempSensitivity)
                            showSensitivityDialog = false
                        },
                    ) {
                        Text(stringResource(android.R.string.ok))
                    }
                },
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.swipe_sensitivity),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )

                    Text(
                        text =
                            stringResource(
                                R.string.sensitivity_percentage,
                                (tempSensitivity * 100).roundToInt(),
                            ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )

                    Slider(
                        value = tempSensitivity,
                        onValueChange = { tempSensitivity = it },
                        valueRange = 0f..1f,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(27.dp))

        Material3SettingsGroup(
            title = stringResource(R.string.lyrics),
            items =
                buildList {
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.experimental_lyrics)) },
                            description = { Text(stringResource(R.string.experimental_lyrics_desc)) },
                            showBadge = true,
                            trailingContent = {
                                Switch(
                                    checked = experimentalLyrics,
                                    onCheckedChange = {
                                        if (!experimentalLyrics) {
                                            showExperimentalLyricsBetaDialog = true
                                        } else {
                                            onExperimentalLyricsChange(false)
                                        }
                                    },
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (experimentalLyrics) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = {
                                if (!experimentalLyrics) {
                                    showExperimentalLyricsBetaDialog = true
                                } else {
                                    onExperimentalLyricsChange(false)
                                }
                            },
                        ),
                    )

                    if (!experimentalLyrics) {
                        add(
                            Material3SettingsItem(
                                icon = painterResource(R.drawable.lyrics),
                                title = { Text(stringResource(R.string.lyrics_glow_effect)) },
                                description = { Text(stringResource(R.string.lyrics_glow_effect_desc)) },
                                trailingContent = {
                                    Switch(
                                        checked = lyricsGlowEffect,
                                        onCheckedChange = onLyricsGlowEffectChange,
                                        thumbContent = {
                                            Icon(
                                                painter =
                                                    painterResource(
                                                        id = if (lyricsGlowEffect) R.drawable.check else R.drawable.close,
                                                    ),
                                                contentDescription = null,
                                                modifier = Modifier.size(SwitchDefaults.IconSize),
                                            )
                                        },
                                    )
                                },
                                onClick = { onLyricsGlowEffectChange(!lyricsGlowEffect) },
                            ),
                        )
                    }
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.lyrics_animation_style_title)) },
                                description = {
                                    Text(
                                        when (lyricsAnimationStyle) {
                                            LyricsAnimationStyle.NONE -> stringResource(R.string.lyrics_animation_none)
                                            LyricsAnimationStyle.SIMPLE -> stringResource(R.string.lyrics_animation_simple)
                                            LyricsAnimationStyle.EXPRESSIVE -> stringResource(R.string.lyrics_animation_expressive)
                                            LyricsAnimationStyle.BRACCATO -> stringResource(R.string.lyrics_animation_braccato)
                                            LyricsAnimationStyle.APPLE -> stringResource(R.string.lyrics_animation_apple)
                                        },
                                    )
                                },
                                onClick = { showLyricsAnimationStyleDialog = true },
                            ),
                        )
                        add(
                            Material3SettingsItem(
                                icon = painterResource(R.drawable.lyrics),
                                title = { Text(stringResource(R.string.global_lyrics_offset)) },
                                description = { Text("${globalLyricsOffsetMs}ms") },
                                onClick = { showGlobalLyricsOffsetDialog = true },
                            ),
                        )
                        add(
                            Material3SettingsItem(
                                icon = painterResource(R.drawable.lyrics),
                                title = { Text(stringResource(R.string.lyrics_text_size)) },
                                description = { Text("${lyricsTextSize.roundToInt()} sp") },
                                onClick = { showLyricsTextSizeDialog = true },
                            ),
                        )
                        add(
                            Material3SettingsItem(
                                icon = painterResource(R.drawable.lyrics),
                                title = { Text(stringResource(R.string.lyrics_line_spacing)) },
                                description = { Text(String.format(Locale.US, "%.1f", lyricsLineSpacing)) },
                                onClick = { showLyricsLineSpacingDialog = true },
                            ),
                        )

                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.lyrics_text_position)) },
                            description = {
                                Text(
                                    when (lyricsPosition) {
                                        LyricsPosition.LEFT -> stringResource(R.string.left)
                                        LyricsPosition.CENTER -> stringResource(R.string.center)
                                        LyricsPosition.RIGHT -> stringResource(R.string.right)
                                    },
                                )
                            },
                            onClick = { showLyricsPositionDialog = true },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.respect_agent_positioning)) },
                            description = { Text(stringResource(R.string.respect_agent_positioning_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = respectAgentPositioning,
                                    onCheckedChange = onRespectAgentPositioningChange,
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (respectAgentPositioning) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onRespectAgentPositioningChange(!respectAgentPositioning) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.lyrics_click_change)) },
                            trailingContent = {
                                Switch(
                                    checked = lyricsClick,
                                    onCheckedChange = onLyricsClickChange,
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (lyricsClick) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onLyricsClickChange(!lyricsClick) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.lyrics_auto_scroll)) },
                            trailingContent = {
                                Switch(
                                    checked = lyricsScroll,
                                    onCheckedChange = onLyricsScrollChange,
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (lyricsScroll) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onLyricsScrollChange(!lyricsScroll) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.hide_status_bar_fullscreen)) },
                            description = { Text(stringResource(R.string.hide_status_bar_fullscreen_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = hideStatusBarOnFullscreen,
                                    onCheckedChange = onHideStatusBarOnFullscreenChange,
                                    thumbContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    id = if (hideStatusBarOnFullscreen) R.drawable.check else R.drawable.close,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onHideStatusBarOnFullscreenChange(!hideStatusBarOnFullscreen) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.lyrics_always_show_background_lines)) },
                            description = { Text(stringResource(R.string.lyrics_always_show_background_lines_description)) },
                            trailingContent = {
                                Switch(
                                    checked = lyricsAlwaysShowBackground,
                                    onCheckedChange = onLyricsAlwaysShowBackgroundChange,
                                    thumbContent = {
                                        Icon(
                                            painter = painterResource(id = if (lyricsAlwaysShowBackground) R.drawable.check else R.drawable.close),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onLyricsAlwaysShowBackgroundChange(!lyricsAlwaysShowBackground) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.lyrics_active_by_real_timing)) },
                            description = { Text(stringResource(R.string.lyrics_active_by_real_timing_description)) },
                            trailingContent = {
                                Switch(
                                    checked = lyricsActiveByRealTiming,
                                    onCheckedChange = onLyricsActiveByRealTimingChange,
                                    thumbContent = {
                                        Icon(
                                            painter = painterResource(id = if (lyricsActiveByRealTiming) R.drawable.check else R.drawable.close),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onLyricsActiveByRealTimingChange(!lyricsActiveByRealTiming) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.lyrics_neutral_color)) },
                            description = { Text(stringResource(R.string.lyrics_neutral_color_description)) },
                            trailingContent = {
                                Switch(
                                    checked = lyricsNeutralColor,
                                    onCheckedChange = onLyricsNeutralColorChange,
                                    thumbContent = {
                                        Icon(
                                            painter = painterResource(id = if (lyricsNeutralColor) R.drawable.check else R.drawable.close),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onLyricsNeutralColorChange(!lyricsNeutralColor) },
                        ),
                    )
                    add(
                        Material3SettingsItem(
                            icon = painterResource(R.drawable.lyrics),
                            title = { Text(stringResource(R.string.lyrics_show_translations)) },
                            trailingContent = {
                                Switch(
                                    checked = lyricsShowTranslations,
                                    onCheckedChange = onLyricsShowTranslationsChange,
                                    thumbContent = {
                                        Icon(
                                            painter = painterResource(id = if (lyricsShowTranslations) R.drawable.check else R.drawable.close),
                                            contentDescription = null,
                                            modifier = Modifier.size(SwitchDefaults.IconSize),
                                        )
                                    },
                                )
                            },
                            onClick = { onLyricsShowTranslationsChange(!lyricsShowTranslations) },
                        ),
                    )
                },
        )

        Spacer(modifier = Modifier.height(27.dp))

        Material3SettingsGroup(
            title = stringResource(R.string.misc),
            items =
                listOf(
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.nav_bar),
                        title = { Text(stringResource(R.string.default_open_tab)) },
                        description = {
                            Text(
                                when (defaultOpenTab) {
                                    NavigationTab.HOME -> stringResource(R.string.home)
                                    NavigationTab.SEARCH -> stringResource(R.string.search)
                                    NavigationTab.LIBRARY -> stringResource(R.string.filter_library)
                                },
                            )
                        },
                        onClick = { showDefaultOpenTabDialog = true },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.tab),
                        title = { Text(stringResource(R.string.default_lib_chips)) },
                        description = {
                            Text(
                                when (defaultChip) {
                                    LibraryFilter.SONGS -> stringResource(R.string.songs)
                                    LibraryFilter.ARTISTS -> stringResource(R.string.artists)
                                    LibraryFilter.ALBUMS -> stringResource(R.string.albums)
                                    LibraryFilter.PLAYLISTS -> stringResource(R.string.playlists)
                                    LibraryFilter.PODCASTS -> stringResource(R.string.filter_podcasts)
                                    LibraryFilter.LIBRARY -> stringResource(R.string.filter_library)
                                },
                            )
                        },
                        onClick = { showDefaultChipDialog = true },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.swipe),
                        title = { Text(stringResource(R.string.swipe_song_to_add)) },
                        trailingContent = {
                            Switch(
                                checked = swipeToSong,
                                onCheckedChange = onSwipeToSongChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (swipeToSong) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onSwipeToSongChange(!swipeToSong) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.swipe),
                        title = { Text(stringResource(R.string.swipe_song_to_remove)) },
                        trailingContent = {
                            Switch(
                                checked = swipeToRemoveSong,
                                onCheckedChange = onSwipeToRemoveSongChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (swipeToRemoveSong) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onSwipeToRemoveSongChange(!swipeToRemoveSong) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.nav_bar),
                        title = { Text(stringResource(R.string.slim_navbar)) },
                        trailingContent = {
                            Switch(
                                checked = slimNav,
                                onCheckedChange = onSlimNavChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (slimNav) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onSlimNavChange(!slimNav) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.group_outlined),
                        title = { Text(stringResource(R.string.listen_together_in_top_bar)) },
                        description = { Text(stringResource(R.string.listen_together_in_top_bar_desc)) },
                        trailingContent = {
                            Switch(
                                checked = listenTogetherInTopBar,
                                onCheckedChange = onListenTogetherInTopBarChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (listenTogetherInTopBar) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onListenTogetherInTopBarChange(!listenTogetherInTopBar) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.grid_view),
                        title = { Text(stringResource(R.string.grid_cell_size)) },
                        description = {
                            Text(
                                when (gridItemSize) {
                                    GridItemSize.BIG -> stringResource(R.string.big)
                                    GridItemSize.SMALL -> stringResource(R.string.small)
                                },
                            )
                        },
                        onClick = { showGridSizeDialog = true },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.grid_view),
                        title = { Text(stringResource(R.string.display_density)) },
                        description = {
                            Text(DensityScale.fromValue(densityScale).label)
                        },
                        onClick = { showDensityScaleDialog = true },
                    ),
                ),
        )

        Spacer(modifier = Modifier.height(27.dp))

        Material3SettingsGroup(
            title = stringResource(R.string.auto_playlists),
            items =
                listOf(
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.favorite),
                        title = { Text(stringResource(R.string.show_liked_playlist)) },
                        trailingContent = {
                            Switch(
                                checked = showLikedPlaylist,
                                onCheckedChange = onShowLikedPlaylistChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (showLikedPlaylist) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onShowLikedPlaylistChange(!showLikedPlaylist) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.offline),
                        title = { Text(stringResource(R.string.show_downloaded_playlist)) },
                        trailingContent = {
                            Switch(
                                checked = showDownloadedPlaylist,
                                onCheckedChange = onShowDownloadedPlaylistChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (showDownloadedPlaylist) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onShowDownloadedPlaylistChange(!showDownloadedPlaylist) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.trending_up),
                        title = { Text(stringResource(R.string.show_top_playlist)) },
                        trailingContent = {
                            Switch(
                                checked = showTopPlaylist,
                                onCheckedChange = onShowTopPlaylistChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (showTopPlaylist) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onShowTopPlaylistChange(!showTopPlaylist) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.cached),
                        title = { Text(stringResource(R.string.show_cached_playlist)) },
                        trailingContent = {
                            Switch(
                                checked = showCachedPlaylist,
                                onCheckedChange = onShowCachedPlaylistChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (showCachedPlaylist) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onShowCachedPlaylistChange(!showCachedPlaylist) },
                    ),
                    Material3SettingsItem(
                        icon = painterResource(R.drawable.backup),
                        title = { Text(stringResource(R.string.show_uploaded_playlist)) },
                        trailingContent = {
                            Switch(
                                checked = showUploadedPlaylist,
                                onCheckedChange = onShowUploadedPlaylistChange,
                                thumbContent = {
                                    Icon(
                                        painter =
                                            painterResource(
                                                id = if (showUploadedPlaylist) R.drawable.check else R.drawable.close,
                                            ),
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                    )
                                },
                            )
                        },
                        onClick = { onShowUploadedPlaylistChange(!showUploadedPlaylist) },
                    ),
                ),
        )
        Spacer(modifier = Modifier.height(16.dp))

        if (showExperimentalLyricsBetaDialog) {
            DefaultDialog(
                onDismiss = { showExperimentalLyricsBetaDialog = false },
                title = { Text(stringResource(R.string.experimental_lyrics_beta_title)) },
                buttons = {
                    TextButton(onClick = { showExperimentalLyricsBetaDialog = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                    TextButton(onClick = {
                        showExperimentalLyricsBetaDialog = false
                        onExperimentalLyricsChange(true)
                    }) {
                        Text(stringResource(R.string.enable))
                    }
                },
            ) {
                Text(stringResource(R.string.experimental_lyrics_beta_message))
            }
        }
    }

    TopAppBar(
        title = { Text(stringResource(R.string.appearance)) },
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

enum class DarkMode {
    ON,
    OFF,
    AUTO,
}

enum class NavigationTab {
    HOME,
    SEARCH,
    LIBRARY,
}

enum class LyricsPosition {
    LEFT,
    CENTER,
    RIGHT,
}

enum class PlayerTextAlignment {
    SIDED,
    CENTER,
}

/**
 * Launches the system live-wallpaper prompt directly at Metrolist's wallpaper component.
 *
 * `EXTRA_LIVE_WALLPAPER_COMPONENT` **must be a `ComponentName` Parcelable.** Passing a
 * `"package/class"` string makes `LiveWallpaperChange.init()` throw
 * `ClassCastException` and finish instantly, which looks identical to the app ignoring
 * the tap — see `SPEC_HOME_WALLPAPER_RINGS.md` §8.2b.
 *
 * Android has no public API to set a live wallpaper silently (`setWallpaperComponent` is
 * `@SystemApi` behind a system-only permission), so this one confirmation is unavoidable.
 * The preference only flips to true once the user confirms, so cancelling leaves it off.
 */
private fun applyHomeWallpaper(
    context: Context,
    onApplied: (Boolean) -> Unit,
) {
    try {
        context.startActivity(
            Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(context, MetrolistWallpaperService::class.java),
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        // Optimistic: the system prompt is the gate, and the wallpaper itself stops drawing
        // whenever the rings are not wanted regardless of this flag.
        onApplied(true)
    } catch (_: Exception) {
        Toast.makeText(context, R.string.wallpaper_probe_no_handler, Toast.LENGTH_LONG).show()
    }
}

/**
 * Ring ids from `HomeRings`, paired with the labels shown in the "crisp edge" checklist.
 * Order matches the home screen top-to-bottom so the list reads like the layout.
 */
private val HOME_RING_STROKE_OPTIONS = listOf(
    "partner" to R.string.home_ring_stroke_partner,
    "nothing" to R.string.home_ring_stroke_nothing,
    "claude" to R.string.home_ring_stroke_claude,
    "brave" to R.string.home_ring_stroke_brave,
)