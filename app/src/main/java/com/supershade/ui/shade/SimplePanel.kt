package com.supershade.ui.shade

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.supershade.domain.audio.AudioRepository
import com.supershade.domain.tile.TileCapability
import com.supershade.domain.tile.TileDefinition
import com.supershade.domain.tile.TileRepository
import com.supershade.domain.tile.humanizeTileLabel
import com.supershade.haptics.LocalSuperHaptics
import com.supershade.haptics.SuperHaptics
import com.supershade.settings.TileShape
import com.supershade.ui.theme.M3ExpressiveShapes
import com.supershade.ui.theme.toComposeShape
import kotlinx.coroutines.delay
import org.koin.core.context.GlobalContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ── Easy things to change ────────────────────────────────────────────────────
private const val COLUMNS = 3
private const val MAIN_TILES = 11 // plus the "More" tile

/** Every tile look of the simple panel. ICON_ONLY draws no background or outline at all. */
enum class SimpleShape(val label: String) {
    CIRCLE("Circle"),
    SQUARE("Square"),
    ROUNDED("Rounded"),
    SQUIRCLE("Squircle"),
    TRIANGLE("Triangle"),
    PENTAGON("Pentagon"),
    HEXAGON("Hexagon"),
    LEAF("Leaf"),
    CLOVER("Clover"),
    BURST("Burst"),
    ZERO("Zero"),
    ICON_ONLY("Icon only"),
}

private val TriangleTileShape: Shape = GenericShape { s, _ ->
    moveTo(s.width * 0.5f, 0f)
    lineTo(s.width, s.height * 0.92f)
    lineTo(0f, s.height * 0.92f)
    close()
}

/** Regular polygon with one corner pointing up. Numbers are fractions of the tile size. */
private fun polygonTileShape(corners: Int, centerY: Float, radius: Float): Shape = GenericShape { s, _ ->
    for (i in 0 until corners) {
        val angle = 2.0 * PI * i / corners
        val x = s.width * (0.5f + radius * sin(angle).toFloat())
        val y = s.height * (centerY - radius * cos(angle).toFloat())
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

/** A tall oval, like the number 0. */
private val ZeroTileShape: Shape = GenericShape { s, _ ->
    addOval(androidx.compose.ui.geometry.Rect(s.width * 0.15f, 0f, s.width * 0.85f, s.height))
}

fun SimpleShape.toShape(): Shape = when (this) {
    SimpleShape.CIRCLE, SimpleShape.ICON_ONLY -> CircleShape
    SimpleShape.SQUARE -> RoundedCornerShape(10)
    SimpleShape.ROUNDED -> RoundedCornerShape(21)
    SimpleShape.SQUIRCLE -> RoundedCornerShape(33)
    SimpleShape.TRIANGLE -> TriangleTileShape
    SimpleShape.PENTAGON -> polygonTileShape(corners = 5, centerY = 0.55f, radius = 0.525f)
    SimpleShape.HEXAGON -> polygonTileShape(corners = 6, centerY = 0.5f, radius = 0.5f)
    SimpleShape.LEAF -> RoundedCornerShape(topStartPercent = 41, topEndPercent = 10, bottomEndPercent = 41, bottomStartPercent = 10)
    SimpleShape.CLOVER -> M3ExpressiveShapes.Clover4.toComposeShape()
    SimpleShape.BURST -> M3ExpressiveShapes.SoftBurst8.toComposeShape()
    SimpleShape.ZERO -> ZeroTileShape
}

/** The look that belongs to the shape chosen in SuperShade's own settings. */
fun TileShape.toSimpleShape(): SimpleShape = when (this) {
    TileShape.CIRCLE, TileShape.PILL -> SimpleShape.CIRCLE
    TileShape.SOFT -> SimpleShape.TRIANGLE
    TileShape.SHARP -> SimpleShape.SQUARE
    TileShape.ROUNDED -> SimpleShape.ROUNDED
    TileShape.SQUIRCLE -> SimpleShape.SQUIRCLE
    TileShape.LEAF -> SimpleShape.LEAF
    TileShape.CLOVER -> SimpleShape.CLOVER
    TileShape.BURST -> SimpleShape.BURST
}

private const val MORE_ID = "simple_more"
private const val BACK_ID = "simple_back"

private fun pageTile(id: String, label: String) = TileDefinition(
    id = id,
    label = label,
    isActive = false,
    capability = TileCapability.SETTINGS_INTENT,
    componentName = null,
    settingsAction = null,
    subtitle = null,
)

/** Thin line icons for the common tiles; everything else keeps its normal icon. */
private fun simpleTileIcon(tile: TileDefinition): ImageVector {
    val key = tile.id.lowercase()
    return when {
        key == MORE_ID -> Icons.Outlined.Apps
        key == BACK_ID -> Icons.AutoMirrored.Outlined.ArrowBack
        key == "cell" -> Icons.Outlined.Language
        key == "flashlight" -> Icons.Outlined.FlashlightOn
        key == "battery" -> Icons.Outlined.BatterySaver
        key == "location" -> Icons.Outlined.LocationOn
        key == "night" -> Icons.Outlined.Visibility
        key == "mute" -> if (tile.isActive) Icons.AutoMirrored.Outlined.VolumeOff else Icons.Outlined.Notifications
        else -> tileIcon(tile.id, tile.isActive, tile.subtitle)
    }
}

@Composable
fun SimpleTile(
    tile: TileDefinition,
    tileShape: TileShape,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    usePanelColors: Boolean = false,
) {
    val fg = if (usePanelColors) PanelStyle.fg else Color.White
    val onColor = if (usePanelColors) PanelStyle.tileOn else Color.White
    val onIconColor = if (usePanelColors) PanelStyle.tileOnIcon else Color.Black
    val context = LocalContext.current
    val haptics = LocalSuperHaptics.current ?: remember(context) { SuperHaptics(context) }
    val chosen = if (usePanelColors) PanelStyle.shape else null
    val look = chosen ?: tileShape.toSimpleShape()
    val shape = remember(look) { look.toShape() }
    val iconOnly = look == SimpleShape.ICON_ONLY
    val iconColor = when {
        // Without a background, the icon itself shows on and off.
        iconOnly -> if (tile.isActive) onColor else fg.copy(alpha = 0.45f)
        tile.isActive -> onIconColor
        else -> fg
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onLongClick = onLongClick,
                onClick = {
                    if (tile.isActive) haptics.tileToggleOff() else haptics.tileToggleOn()
                    onClick()
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = if (iconOnly) {
                Modifier.size(46.dp)
            } else {
                Modifier
                    .size(58.dp)
                    .clip(shape)
                    .background(if (tile.isActive) onColor else Color.Transparent)
                    .border(1.dp, fg.copy(alpha = 0.28f), shape)
            },
            contentAlignment = Alignment.Center,
        ) {
            val icon = simpleTileIcon(tile)
            val customIcon = tile.customIcon
            val place = Modifier
                .padding(
                    top = when (look) {
                        SimpleShape.TRIANGLE -> 14.dp
                        SimpleShape.PENTAGON -> 5.dp
                        else -> 0.dp
                    }
                )
                .size(
                    when (look) {
                        SimpleShape.TRIANGLE -> 22.dp
                        SimpleShape.ICON_ONLY -> 34.dp
                        else -> 26.dp
                    }
                )
            if (icon == Icons.Filled.Widgets && customIcon != null) {
                Image(
                    bitmap = customIcon,
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(iconColor),
                    modifier = place,
                )
            } else {
                Icon(icon, contentDescription = null, tint = iconColor, modifier = place)
            }
        }
        Text(
            text = tile.label.ifBlank { humanizeTileLabel(tile.id) },
            color = fg.copy(alpha = if (tile.isActive) 1f else 0.6f),
            fontSize = 12.sp,
            lineHeight = 15.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The whole quick settings page: tiles, brightness line and volume line. */
@Composable
fun SimplePanel(
    tiles: List<TileDefinition>,
    tileShape: TileShape,
    brightness: Int,
    onBrightnessChange: (Int) -> Unit,
    onTileClick: (TileDefinition) -> Unit,
    onTileLongClick: (TileDefinition) -> Unit,
) {
    val tileRepository = remember { GlobalContext.get().get<TileRepository>() }
    var showMore by remember { mutableStateOf(false) }
    var moreTiles by remember { mutableStateOf<List<TileDefinition>>(emptyList()) }
    val mainTiles = tiles.take(MAIN_TILES)
    val mainIds = mainTiles.map { it.id }
    val currentTiles by rememberUpdatedState(tiles)

    LaunchedEffect(showMore, mainIds) {
        if (!showMore) return@LaunchedEffect
        moreTiles = tileRepository.moreTiles(mainIds, currentTiles.drop(MAIN_TILES))
        // Keeps the on/off look right while the page is open.
        while (true) {
            delay(800L)
            moreTiles = tileRepository.withCurrentState(moreTiles)
        }
    }
    BackHandler(enabled = showMore) { showMore = false }

    val visibleTiles = if (showMore) {
        listOf(pageTile(BACK_ID, "Back")) + moreTiles
    } else {
        mainTiles + pageTile(MORE_ID, "More")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 28.dp, end = 28.dp, top = 28.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        visibleTiles.chunked(COLUMNS).forEach { rowTiles ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                rowTiles.forEach { tile ->
                    Box(modifier = Modifier.weight(1f)) {
                        SimpleTile(
                            tile = tile,
                            tileShape = tileShape,
                            onClick = {
                                when (tile.id) {
                                    MORE_ID -> showMore = true
                                    BACK_ID -> showMore = false
                                    else -> onTileClick(tile)
                                }
                            },
                            onLongClick = {
                                if (tile.id != MORE_ID && tile.id != BACK_ID) onTileLongClick(tile)
                            },
                            usePanelColors = true,
                        )
                    }
                }
                repeat(COLUMNS - rowTiles.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        if (!showMore) Column(
            modifier = Modifier.padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BrightnessLine(brightness = brightness, onBrightnessChange = onBrightnessChange)
            VolumeLine()
        }
    }
}

@Composable
private fun BrightnessLine(
    brightness: Int,
    onBrightnessChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalSuperHaptics.current ?: remember(context) { SuperHaptics(context) }
    var isDragging by remember { mutableStateOf(false) }
    var value by remember { mutableFloatStateOf(brightness.toFloat().coerceIn(1f, 255f)) }
    var isAuto by remember { mutableStateOf(readAutoBrightness(context)) }

    LaunchedEffect(brightness) {
        if (!isDragging) value = brightness.toFloat().coerceIn(1f, 255f)
    }

    SliderRow(
        startIcon = Icons.Outlined.LightMode,
        startDescription = null,
        onStartClick = null,
        endIcon = if (isAuto) Icons.Outlined.BrightnessAuto else Icons.Outlined.LightMode,
        endDescription = if (isAuto) "Turn auto brightness off" else "Turn auto brightness on",
        onEndClick = {
            haptics.lightTap()
            isAuto = toggleAutoBrightness(context, isAuto)
        },
        sliderDescription = "Screen brightness",
        fraction = (value - 1f) / 254f,
        onDragging = { isDragging = it },
        onChange = { fraction ->
            val newValue = (1f + fraction * 254f).roundToInt().coerceIn(1, 255)
            if (newValue / 16 != value.roundToInt() / 16) haptics.sliderTick()
            value = newValue.toFloat()
            onBrightnessChange(newValue)
        },
    )
}

@Composable
private fun VolumeLine() {
    val context = LocalContext.current
    val haptics = LocalSuperHaptics.current ?: remember(context) { SuperHaptics(context) }
    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    val audioRepo = remember(context) { AudioRepository(context) }
    val maxVolume = remember(audioManager) {
        audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    }
    var isDragging by remember { mutableStateOf(false) }
    var volume by remember {
        mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat())
    }

    // Follows the phone's volume buttons.
    LaunchedEffect(audioRepo) {
        audioRepo.musicVolume.collect { if (!isDragging) volume = it.current.toFloat() }
    }

    fun setVolume(newVolume: Int) {
        if (newVolume.toFloat() == volume) return
        haptics.sliderTick()
        volume = newVolume.toFloat()
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, 0)
        } catch (_: Exception) {}
    }

    SliderRow(
        startIcon = Icons.AutoMirrored.Outlined.VolumeOff,
        startDescription = "Mute",
        onStartClick = { setVolume(0) },
        endIcon = Icons.AutoMirrored.Outlined.VolumeUp,
        endDescription = null,
        onEndClick = null,
        sliderDescription = "Media volume",
        fraction = volume / maxVolume,
        onDragging = { isDragging = it },
        onChange = { fraction -> setVolume((fraction * maxVolume).roundToInt().coerceIn(0, maxVolume)) },
    )
}

@Composable
private fun SliderRow(
    startIcon: ImageVector,
    startDescription: String?,
    onStartClick: (() -> Unit)?,
    endIcon: ImageVector,
    endDescription: String?,
    onEndClick: (() -> Unit)?,
    sliderDescription: String,
    fraction: Float,
    onDragging: (Boolean) -> Unit,
    onChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SliderIcon(startIcon, startDescription, 18, onStartClick)
        LineSlider(
            fraction = fraction.coerceIn(0f, 1f),
            description = sliderDescription,
            onDragging = onDragging,
            onChange = onChange,
            modifier = Modifier.weight(1f),
        )
        SliderIcon(endIcon, endDescription, 24, onEndClick)
    }
}

@Composable
private fun SliderIcon(
    icon: ImageVector,
    description: String?,
    sizeDp: Int,
    onClick: (() -> Unit)?,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = PanelStyle.fg, modifier = Modifier.size(sizeDp.dp))
    }
}

/** A thin straight line with a round white knob. */
@Composable
private fun LineSlider(
    fraction: Float,
    description: String,
    onDragging: (Boolean) -> Unit,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnChange by rememberUpdatedState(onChange)
    val currentOnDragging by rememberUpdatedState(onDragging)

    Canvas(
        modifier = modifier
            .height(40.dp)
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(current = fraction, range = 0f..1f)
                setProgress { target ->
                    currentOnChange(target.coerceIn(0f, 1f))
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    currentOnChange((offset.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { currentOnDragging(true) },
                    onDragEnd = { currentOnDragging(false) },
                    onDragCancel = { currentOnDragging(false) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        currentOnChange((change.position.x / size.width).coerceIn(0f, 1f))
                    },
                )
            },
    ) {
        val knobRadius = 9.dp.toPx()
        val lineWidth = 2.5.dp.toPx()
        val y = size.height / 2f
        val startX = knobRadius
        val endX = size.width - knobRadius
        val knobX = startX + (endX - startX) * fraction
        drawLine(
            color = PanelStyle.fg.copy(alpha = 0.35f),
            start = Offset(startX, y),
            end = Offset(endX, y),
            strokeWidth = lineWidth,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = PanelStyle.fg,
            start = Offset(startX, y),
            end = Offset(knobX, y),
            strokeWidth = lineWidth,
            cap = StrokeCap.Round,
        )
        drawCircle(color = PanelStyle.fg, radius = knobRadius, center = Offset(knobX, y))
    }
}

/** Bottom of the panel: gear on the tiles page, "Clear all" on the notifications page, and page dots. */
@Composable
fun SimplePanelFooter(
    currentPage: Int,
    canClear: Boolean,
    onClearAll: () -> Unit,
    onOpenMenu: () -> Unit,
    onEditTiles: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalSuperHaptics.current ?: remember(context) { SuperHaptics(context) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(modifier = Modifier.height(60.dp), contentAlignment = Alignment.Center) {
            if (currentPage == 1) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            role = Role.Button,
                            onLongClick = {
                                haptics.sheetDetent()
                                onEditTiles()
                            },
                            onClick = {
                                haptics.lightTap()
                                onOpenMenu()
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "Options. Hold to edit tiles",
                        tint = PanelStyle.fg,
                        modifier = Modifier.size(26.dp),
                    )
                }
            } else if (canClear) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) {
                            haptics.sheetDetent()
                            onClearAll()
                        }
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = null,
                        tint = PanelStyle.fg,
                        modifier = Modifier.size(26.dp),
                    )
                    Text(text = "Clear all", color = PanelStyle.fg, fontSize = 13.sp, lineHeight = 16.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(2) { page ->
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(PanelStyle.fg.copy(alpha = if (page == currentPage) 1f else 0.35f)),
                )
            }
        }
    }
}

private fun readAutoBrightness(context: Context): Boolean = try {
    Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) ==
        Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
} catch (_: Exception) {
    false
}

/** Switches auto brightness and returns the new state. */
private fun toggleAutoBrightness(context: Context, isAuto: Boolean): Boolean = try {
    if (Settings.System.canWrite(context)) {
        Settings.System.putInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            if (isAuto) Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            else Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
        )
        !isAuto
    } else {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                android.net.Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        isAuto
    }
} catch (_: Exception) {
    isAuto
}
