/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.screens.wrapped

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.graphics.shapes.RoundedPolygon
import coil3.Image
import coil3.compose.AsyncImage as CoilAsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.metrolist.innertube.YouTube
import com.metrolist.music.R
import com.metrolist.music.constants.AppLanguageKey
import com.metrolist.music.constants.SYSTEM_DEFAULT
import com.metrolist.music.utils.rememberPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * Fork equivalents for the upstream shared-module types the transplanted Wrapped UI uses
 * (statistics state/date-range/formatter, image helpers, haptics, decorative animation).
 * Behaviour mirrors upstream; implementations are Android-only.
 */

internal enum class StatisticsPeriod {
    WEEK,
    MONTH,
    THREE_MONTHS,
    SIX_MONTHS,
    YEAR,
    ALL,
}

internal enum class StatisticsPeriodMode {
    CONTINUOUS,
    CALENDAR,
}

internal data class StatisticsDateRange(
    val start: LocalDate,
    val end: LocalDate,
) {
    init {
        require(start <= end)
    }

    // History queries include both bounds; the next local midnight handles DST correctly.
    fun epochRange(zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> =
        start.atStartOfDay(zone).toInstant().toEpochMilli() to
            (end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1)
}

@Composable
internal fun statisticsDateRangeLabel(range: StatisticsDateRange): String {
    val formatter = rememberStatisticsFormatter()
    return stringResource(R.string.statistics_date_range, formatter.date(range.start), formatter.date(range.end))
}

internal class StatisticsFormatter(
    languageTag: String? = null,
) {
    private val locale = languageTag?.let(Locale::forLanguageTag) ?: Locale.getDefault()
    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale).withDecimalStyle(DecimalStyle.of(locale))
    private val hours = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withDecimalStyle(DecimalStyle.of(locale))

    fun number(value: Long): String = numbers.format(value)

    fun date(value: LocalDate): String = dates.format(value)

    fun weekday(value: LocalDate): String = value.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)

    fun month(value: LocalDate): String = value.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale)

    fun hour(value: Int): String = hours.format(LocalTime.of(value, 0))
}

@Composable
internal fun rememberStatisticsFormatter(): StatisticsFormatter {
    val (appLanguage) = rememberPreference(AppLanguageKey, SYSTEM_DEFAULT)
    val languageTag =
        if (appLanguage.isBlank() || appLanguage.equals(SYSTEM_DEFAULT, ignoreCase = true)) {
            null
        } else {
            appLanguage
        }
    return remember(languageTag) { StatisticsFormatter(languageTag) }
}

internal data class StatisticsItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val circularArtwork: Boolean = false,
)

internal data class StatisticsUiState(
    val period: StatisticsPeriod = StatisticsPeriod.YEAR,
    val mode: StatisticsPeriodMode = StatisticsPeriodMode.CALENDAR,
    val dateRange: StatisticsDateRange? = null,
    val totalPlays: Int = 0,
    val totalTimeMs: Long = 0,
    val artistCount: Int = 0,
    val albumCount: Int = 0,
    val tracks: List<StatisticsItem> = emptyList(),
    val artists: List<StatisticsItem> = emptyList(),
    val albums: List<StatisticsItem> = emptyList(),
    val hasLoaded: Boolean = true,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

/** Statistics know a play duration only when this app measured it (upstream hasMeasuredPlayTime). */
internal fun hasMeasuredPlayTime(playTimeMs: Long): Boolean = playTimeMs > 0

@Composable
internal fun statisticsDuration(milliseconds: Long): String {
    val hours = milliseconds / 3_600_000
    val minutes = (milliseconds % 3_600_000) / 60_000
    return if (hours > 0) {
        stringResource(R.string.statistics_duration_hours_minutes, hours, minutes)
    } else {
        stringResource(R.string.statistics_duration_minutes, minutes)
    }
}

@Composable
internal fun statisticsPlayCountDuration(
    playCount: Int,
    playTimeMs: Long,
): String {
    val plays = pluralStringResource(R.plurals.n_time, playCount, playCount)
    return if (hasMeasuredPlayTime(playTimeMs)) {
        stringResource(R.string.statistics_play_count_duration, plays, formatDuration(playTimeMs))
    } else {
        plays
    }
}

/** Upstream TimeUtils.formatDuration. */
internal fun formatDuration(
    durationMs: Long,
    hideLeadingZeroUnits: Boolean = false,
): String {
    if (durationMs <= 0) return if (hideLeadingZeroUnits) "00" else "0:00"
    val totalSeconds = durationMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 0 -> "${hours.toString().padStart(
            if (hideLeadingZeroUnits) 2 else 1,
            '0',
        )}:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"

        minutes > 0 -> "${minutes.toString().padStart(if (hideLeadingZeroUnits) 2 else 1, '0')}:${seconds.toString().padStart(2, '0')}"
        hideLeadingZeroUnits -> seconds.toString().padStart(2, '0')
        else -> "0:${seconds.toString().padStart(2, '0')}"
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun statisticsArtworkShape(
    item: StatisticsItem,
    index: Int,
): Shape =
    if (item.circularArtwork) {
        when (index % 3) {
            0 -> MaterialShapes.Cookie9Sided
            1 -> MaterialShapes.Circle
            else -> MaterialShapes.Cookie12Sided
        }.toPolygonShape()
    } else {
        RoundedCornerShape(16.dp)
    }

/** Upstream ShapeUtils segmented shape (no atomicfu cache needed on Android). */
@Composable
internal fun segmentedGroupShape(
    isFirst: Boolean,
    isLast: Boolean,
    pressed: Boolean,
    outer: androidx.compose.ui.unit.Dp = 20.dp,
    inner: androidx.compose.ui.unit.Dp = 5.dp,
): Shape {
    val top = if (isFirst || pressed) outer else inner
    val bottom = if (isLast || pressed) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** Rotation can expand polygon bounds past 0..1; fit the rotated bounds (upstream FittedPolygonShape). */
internal class FittedPolygonShape(
    private val sourcePath: Path,
) : Shape {
    private val sourceBounds = sourcePath.getBounds()

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val path = Path().apply { addPath(sourcePath) }
        if (sourceBounds.width > 0f && sourceBounds.height > 0f && size.width > 0f && size.height > 0f) {
            val scale = minOf(size.width / sourceBounds.width, size.height / sourceBounds.height)
            path.translate(-sourceBounds.center)
            path.transform(Matrix().apply { scale(scale, scale) })
            path.translate(Offset(size.width / 2f, size.height / 2f))
        }
        return Outline.Generic(path.apply { getBounds() })
    }
}

private val polygonToShapeCache = mutableMapOf<Pair<RoundedPolygon, Int>, Shape>()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RoundedPolygon.toPolygonShape(startAngle: Int = 0): Shape {
    val key = this to startAngle
    synchronized(polygonToShapeCache) { polygonToShapeCache[key] }?.let { return it }
    val sourcePath = toPath(startAngle = startAngle)
    val shape = FittedPolygonShape(Path().apply { addPath(sourcePath) }.apply { getBounds() })
    synchronized(polygonToShapeCache) {
        if (polygonToShapeCache.size < 64) polygonToShapeCache[key] = shape
    }
    return shape
}

/** Upstream Android actuals from CoilImageBitmap.android.kt. */
internal fun ImageRequest.Builder.configurePreparedArtwork(): ImageRequest.Builder = allowHardware(false)

internal fun Image.toImageBitmap(): ImageBitmap {
    val bitmap = toBitmap()
    // Software canvases used by image export cannot draw hardware-backed bitmaps.
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
        checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false)).asImageBitmap()
    } else {
        bitmap.asImageBitmap()
    }
}

/** Upstream AsyncImage component (Coil image clipped to [shape]). */
@Composable
internal fun AsyncImage(
    model: Any?,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    shape: Shape = androidx.compose.ui.graphics.RectangleShape,
) {
    CoilAsyncImage(
        model = model,
        contentDescription = contentDescription,
        modifier = modifier.clip(shape),
        contentScale = ContentScale.Crop,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ContainedLoadingIndicator(modifier: Modifier = Modifier) {
    androidx.compose.material3.ContainedLoadingIndicator(modifier)
}

/**
 * Decorative animation phase (upstream VisualWork): a 0..1 infinite-transition phase.
 * The fork has no visual-work visibility system, so [running] is the only gate.
 */
@Composable
internal fun rememberDecorativeAnimationPhase(
    cycleMillis: Int,
    running: Boolean = true,
    reverse: Boolean = false,
): State<Float> {
    val transition = rememberInfiniteTransition(label = "DecorativePhase")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec =
            infiniteRepeatable(
                tween(if (running && cycleMillis > 0) cycleMillis else Int.MAX_VALUE, easing = LinearEasing),
                repeatMode = if (reverse) RepeatMode.Reverse else RepeatMode.Restart,
            ),
        label = "DecorativePhase",
    )
}

internal enum class HapticEvent {
    PRESS,
    TOGGLE_ON,
    TOGGLE_OFF,
    CONFIRM,
    REJECT,
    DRAG_START,
    DRAG_SNAP,
    LONG_PRESS,
    SEGMENT_TICK,
    DICE_ROLL,
}

internal class MetrolistHaptics(
    private val platformFeedback: (HapticEvent) -> Unit,
) {
    fun perform(event: HapticEvent) {
        platformFeedback(event)
    }

    fun toggle(checked: Boolean) = perform(if (checked) HapticEvent.TOGGLE_ON else HapticEvent.TOGGLE_OFF)
}

@Composable
internal fun rememberMetrolistHaptics(): MetrolistHaptics {
    val view = androidx.compose.ui.platform.LocalView.current
    return remember(view) {
        MetrolistHaptics { event ->
            val feedback =
                when (event) {
                    HapticEvent.PRESS -> HapticFeedbackConstantsCompat.VIRTUAL_KEY
                    HapticEvent.TOGGLE_ON -> HapticFeedbackConstantsCompat.TOGGLE_ON
                    HapticEvent.TOGGLE_OFF -> HapticFeedbackConstantsCompat.TOGGLE_OFF
                    HapticEvent.CONFIRM -> HapticFeedbackConstantsCompat.CONFIRM
                    HapticEvent.REJECT -> HapticFeedbackConstantsCompat.REJECT
                    HapticEvent.DRAG_START -> HapticFeedbackConstantsCompat.DRAG_START
                    HapticEvent.DRAG_SNAP -> HapticFeedbackConstantsCompat.GESTURE_THRESHOLD_ACTIVATE
                    HapticEvent.LONG_PRESS -> HapticFeedbackConstantsCompat.LONG_PRESS
                    HapticEvent.SEGMENT_TICK -> HapticFeedbackConstantsCompat.SEGMENT_TICK
                    HapticEvent.DICE_ROLL -> HapticFeedbackConstantsCompat.CONTEXT_CLICK
                }
            ViewCompat.performHapticFeedback(view, feedback)
        }
    }
}

/** Mirrors upstream rememberReducedMotion's Android actual inputs (system animator scale). */
@Composable
internal fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
}

internal fun String.isAlbumBrowseId(): Boolean =
    startsWith("MPREb") || startsWith("FEmusic_release_detail")

/** Upstream WrappedStatusBarAppearance Android actual: light bars on light backgrounds. */
@Composable
internal fun WrappedStatusBarAppearance(lightBackground: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) {
        androidx.compose.runtime.SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            val controller = androidx.core.view.WindowInsetsControllerCompat(window, view)
            controller.isAppearanceLightStatusBars = lightBackground
            controller.isAppearanceLightNavigationBars = lightBackground
        }
    }
}

/** Upstream artwork-shape rotation: spins only while music plays and motion is enabled. */
@Composable
internal fun rememberArtworkShapeRotation(
    spinning: Boolean,
    motionEnabled: Boolean,
): State<Float> {
    val transition = rememberInfiniteTransition(label = "ArtworkRotation")
    return if (spinning && motionEnabled) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(12_000, easing = LinearEasing)),
            label = "ArtworkRotation",
        )
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    }
}

internal fun Modifier.turn(rotation: () -> Float): Modifier =
    graphicsLayer { rotationZ = rotation() }

/** Upstream GlobalYouTubeRepository.getAlbumYear equivalent on the fork innertube. */
internal suspend fun fetchAlbumYear(albumId: String): Int? =
    YouTube.album(albumId).getOrNull()?.album?.year

/** Upstream ImageSharing.shareImage: PNG to cacheDir/images, FileProvider, share chooser. */
internal suspend fun shareImage(
    context: Context,
    image: ImageBitmap,
    shareLabel: String,
): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            val imagesDir = File(context.cacheDir, "images").apply { mkdirs() }
            val file = File(imagesDir, "wrapped-${System.currentTimeMillis()}.png")
            file.outputStream().use { out ->
                val androidBitmap = image.asAndroidBitmapCompat()
                androidBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file)
            val intent =
                Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(Intent.createChooser(intent, shareLabel).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

private fun ImageBitmap.asAndroidBitmapCompat(): Bitmap = asAndroidBitmap()

/** Upstream Path.settled(): sync Skia path bounds before sharing the path. */
internal fun Path.settled(): Path = apply { getBounds() }
