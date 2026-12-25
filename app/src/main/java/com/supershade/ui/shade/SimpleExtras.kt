package com.supershade.ui.shade

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.supershade.domain.tile.TileDefinition
import com.supershade.haptics.LocalSuperHaptics
import com.supershade.haptics.SuperHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What is open on top of the simple panel. */
enum class SimpleOverlay { NONE, MENU, COLORS, SEARCH }

/** Colours of the simple panel. Changes show immediately and are remembered. */
object PanelStyle {
    private const val FILE = "simple_panel"
    private const val KEY_ACCENT = "tile_color"
    private const val KEY_INVERTED = "inverted"
    private const val KEY_SHAPE = "tile_look"
    private var loaded = false

    /** True: white background with black tiles. */
    var inverted by mutableStateOf(false)
        private set

    /** Colour of tiles that are on, or null for plain white (black when inverted). */
    var accent by mutableStateOf<Color?>(null)
        private set

    /** Tile shape chosen in the panel, or null to follow SuperShade's own shape setting. */
    var shape by mutableStateOf<SimpleShape?>(null)
        private set

    val fg: Color get() = if (inverted) Color.Black else Color.White
    val bg: Color get() = if (inverted) Color.White else Color.Black
    val card: Color get() = if (inverted) Color(0xFFEDEDED) else Color(0xFF1C1C1C)
    val tileOn: Color get() = accent ?: fg
    val tileOnIcon: Color get() = if (tileOn.luminance() > 0.4f) Color.Black else Color.White

    fun load(context: Context): Boolean {
        if (!loaded) {
            val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            inverted = prefs.getBoolean(KEY_INVERTED, false)
            accent = if (prefs.contains(KEY_ACCENT)) Color(prefs.getInt(KEY_ACCENT, 0)) else null
            val savedShape = prefs.getString(KEY_SHAPE, null)
            shape = SimpleShape.entries.firstOrNull { it.name == savedShape }
            loaded = true
        }
        return true
    }

    fun saveInverted(context: Context, value: Boolean) {
        inverted = value
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_INVERTED, value).apply()
    }

    fun saveShape(context: Context, value: SimpleShape) {
        shape = value
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_SHAPE, value.name).apply()
    }

    fun saveAccent(context: Context, value: Color?) {
        accent = value
        val editor = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
        if (value == null) editor.remove(KEY_ACCENT) else editor.putInt(KEY_ACCENT, value.toArgb())
        editor.apply()
    }
}

// null = the plain white / black look
private val Swatches: List<Color?> = listOf(
    null,
    Color(0xFFF44336),
    Color(0xFFFF9800),
    Color(0xFFFFEB3B),
    Color(0xFF4CAF50),
    Color(0xFF1DE9B6),
    Color(0xFF00E5FF),
    Color(0xFF2196F3),
    Color(0xFF536DFE),
    Color(0xFF9C27B0),
    Color(0xFFFF4081),
    Color(0xFF9E9E9E),
)

/** Shape and colour picker. It sits at the bottom so the tiles above show the result live. */
@Composable
fun SimpleColorPage(onClose: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalSuperHaptics.current ?: remember(context) { SuperHaptics(context) }
    var hsv by remember { mutableStateOf(hsvOf(PanelStyle.tileOn)) }

    fun pick(hue: Float, saturation: Float, value: Float) {
        hsv = floatArrayOf(hue, saturation, value)
        PanelStyle.saveAccent(context, Color.hsv(hue, saturation, value))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose,
            )
            .navigationBarsPadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(PanelStyle.card)
                // Taps on the card itself must not close it.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Shape: ${PanelStyle.shape?.label ?: "from settings"}",
                    color = PanelStyle.fg,
                    fontSize = 17.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Done",
                    color = PanelStyle.fg,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onClose)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SimpleShape.entries.forEach { option ->
                    ShapeOption(option = option, selected = PanelStyle.shape == option) {
                        haptics.lightTap()
                        PanelStyle.saveShape(context, option)
                    }
                }
            }
            Text(text = "Color", color = PanelStyle.fg, fontSize = 17.sp)
            Swatches.chunked(6).forEach { rowColors ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    rowColors.forEach { color ->
                        val selected = PanelStyle.accent == color
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .border(if (selected) 2.dp else 0.dp, if (selected) PanelStyle.fg else Color.Transparent, CircleShape)
                                .clickable(role = Role.Button) {
                                    haptics.lightTap()
                                    PanelStyle.saveAccent(context, color)
                                    hsv = hsvOf(PanelStyle.tileOn)
                                }
                                .padding(5.dp)
                                .clip(CircleShape)
                                .background(color ?: PanelStyle.fg),
                        )
                    }
                }
            }
            ColorSlider(
                label = "Shade",
                colors = (0..6).map { Color.hsv((it * 60f).coerceAtMost(359f), 1f, 1f) },
                fraction = hsv[0] / 360f,
            ) { f ->
                // White and grey have no hue, so make the colour strong enough to see it change.
                val weak = hsv[1] < 0.15f
                pick(f * 359f, if (weak) 1f else hsv[1], if (weak) 1f else hsv[2].coerceAtLeast(0.2f))
            }
            ColorSlider(
                label = "Strength",
                colors = listOf(Color.hsv(hsv[0], 0f, hsv[2]), Color.hsv(hsv[0], 1f, hsv[2])),
                fraction = hsv[1],
            ) { f -> pick(hsv[0], f, hsv[2]) }
            ColorSlider(
                label = "Brightness",
                colors = listOf(Color.Black, Color.hsv(hsv[0], hsv[1], 1f)),
                fraction = hsv[2],
            ) { f -> pick(hsv[0], hsv[1], f) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Switch) {
                        val next = !PanelStyle.inverted
                        if (next) haptics.tileToggleOn() else haptics.tileToggleOff()
                        PanelStyle.saveInverted(context, next)
                        hsv = hsvOf(PanelStyle.tileOn)
                    }
                    .padding(vertical = 12.dp),
            ) {
                Text(
                    text = "Swap black and white",
                    color = PanelStyle.fg,
                    fontSize = 16.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (PanelStyle.inverted) "On" else "Off",
                    color = PanelStyle.fg.copy(alpha = 0.62f),
                    fontSize = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun ShapeOption(option: SimpleShape, selected: Boolean, onClick: () -> Unit) {
    val shape = remember(option) { option.toShape() }
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) PanelStyle.fg.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = option.label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (option == SimpleShape.ICON_ONLY) {
            Icon(
                imageVector = Icons.Filled.Wifi,
                contentDescription = option.label,
                tint = PanelStyle.tileOn,
                modifier = Modifier.size(28.dp),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(shape)
                    .background(PanelStyle.tileOn)
                    .border(1.dp, PanelStyle.fg.copy(alpha = 0.28f), shape),
            )
        }
    }
}

private fun hsvOf(color: Color): FloatArray =
    FloatArray(3).also { android.graphics.Color.colorToHSV(color.toArgb(), it) }

@Composable
private fun ColorSlider(
    label: String,
    colors: List<Color>,
    fraction: Float,
    onChange: (Float) -> Unit,
) {
    val currentOnChange by rememberUpdatedState(onChange)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, color = PanelStyle.fg, fontSize = 13.sp, modifier = Modifier.width(78.dp))
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        currentOnChange((offset.x / size.width).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        currentOnChange((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                },
        ) {
            val knob = 10.dp.toPx()
            val y = size.height / 2f
            val endX = size.width - knob
            val knobX = knob + (endX - knob) * fraction.coerceIn(0f, 1f)
            drawLine(
                brush = Brush.horizontalGradient(colors, startX = knob, endX = endX),
                start = Offset(knob, y),
                end = Offset(endX, y),
                strokeWidth = 8.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = Color.Black.copy(alpha = 0.5f), radius = knob + 1.dp.toPx(), center = Offset(knobX, y))
            drawCircle(color = Color.White, radius = knob, center = Offset(knobX, y))
        }
    }
}

// ── App search ───────────────────────────────────────────────────────────────

/** True for the "App Search" tile, whichever app it came from. */
fun isAppSearchTile(tile: TileDefinition): Boolean {
    val label = tile.label.lowercase().replace(" ", "")
    val id = tile.id.lowercase().replace("_", "")
    return label.contains("appsearch") || label.contains("searchapp") || id.contains("appsearch")
}

private class InstalledApp(val label: String, val component: ComponentName)

private fun loadApps(context: Context): List<InstalledApp> = try {
    val pm = context.packageManager
    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(launcherIntent, 0)
        .map { InstalledApp(it.loadLabel(pm).toString(), ComponentName(it.activityInfo.packageName, it.activityInfo.name)) }
        .distinctBy { it.component }
        .sortedBy { it.label.lowercase() }
} catch (_: Exception) {
    emptyList()
}

/** Search box with the list of installed apps. */
@Composable
fun SimpleAppSearch(onClose: () -> Unit, onCloseShade: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalSuperHaptics.current ?: remember(context) { SuperHaptics(context) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<InstalledApp>?>(null) {
        value = withContext(Dispatchers.IO) { loadApps(context) }
    }
    val results = remember(apps, query) {
        val q = query.trim()
        val all = apps.orEmpty()
        if (q.isEmpty()) all
        else all.filter { it.label.contains(q, ignoreCase = true) }
            .sortedBy { if (it.label.startsWith(q, ignoreCase = true)) 0 else 1 }
    }

    fun open(app: InstalledApp) {
        haptics.lightTap()
        keyboard?.hide()
        try {
            context.startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(app.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            )
        } catch (_: Exception) {}
        onCloseShade()
    }

    LaunchedEffect(Unit) {
        delay(120L)
        try {
            focusRequester.requestFocus()
            keyboard?.show()
        } catch (_: Exception) {}
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PanelStyle.bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .displayCutoutPadding()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f).padding(vertical = 10.dp)) {
                if (query.isEmpty()) {
                    Text(text = "Search apps", color = PanelStyle.fg.copy(alpha = 0.5f), fontSize = 20.sp)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = PanelStyle.fg, fontSize = 20.sp),
                    cursorBrush = SolidColor(PanelStyle.fg),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { results.firstOrNull()?.let { open(it) } }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
            }
            Text(
                text = "Close",
                color = PanelStyle.fg,
                fontSize = 16.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) {
                        keyboard?.hide()
                        onClose()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(PanelStyle.fg.copy(alpha = 0.16f)))
        if (apps != null && results.isEmpty()) {
            Text(
                text = "No app found",
                color = PanelStyle.fg.copy(alpha = 0.62f),
                fontSize = 16.sp,
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(items = results, key = { it.component.flattenToString() }) { app ->
                AppSearchRow(app = app, onClick = { open(app) })
            }
        }
    }
}

@Composable
private fun AppSearchRow(app: InstalledApp, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, app.component) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getActivityIcon(app.component).toBitmap(108, 108).asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(38.dp).clip(RoundedCornerShape(9.dp))) {
            icon?.let { Image(bitmap = it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
        }
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = app.label,
            color = PanelStyle.fg,
            fontSize = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
