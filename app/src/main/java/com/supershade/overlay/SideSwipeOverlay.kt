package com.supershade.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.PathShape
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/** What opens the panel: a swipe from an edge or a corner, only the "Quick panel" app icon, or nothing. */
enum class OpenFrom(val label: String) {
    TOP("Top"),
    LEFT("Left side"),
    RIGHT("Right side"),
    BOTTOM("Bottom"),
    TOP_LEFT("Upper left corner"),
    TOP_RIGHT("Upper right corner"),
    BOTTOM_LEFT("Bottom left corner"),
    BOTTOM_RIGHT("Bottom right corner"),
    APP("App icon"),
    OFF("Off");

    /** True when a side strip is needed. The top has its own overlay. */
    val usesStrip: Boolean get() = this == LEFT || this == RIGHT || this == BOTTOM || isCorner

    val isCorner: Boolean get() = isTopCorner || isBottomCorner
    val isTopCorner: Boolean get() = this == TOP_LEFT || this == TOP_RIGHT
    val isBottomCorner: Boolean get() = this == BOTTOM_LEFT || this == BOTTOM_RIGHT
    val isLeftCorner: Boolean get() = this == TOP_LEFT || this == BOTTOM_LEFT

    /** True when the panel comes from below, so that swiping down closes it. */
    val closesDown: Boolean get() = this == BOTTOM || this == APP || isBottomCorner
}

/** Remembers [OpenFrom] and tells the running services when it changes. */
object OpenFromPrefs {
    private const val FILE = "simple_panel"
    private const val KEY = "open_from"
    private var state: MutableStateFlow<OpenFrom>? = null

    @Synchronized
    private fun mutable(context: Context): MutableStateFlow<OpenFrom> =
        state ?: run {
            val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
            MutableStateFlow(OpenFrom.entries.firstOrNull { it.name == saved } ?: OpenFrom.TOP).also { state = it }
        }

    fun flow(context: Context): StateFlow<OpenFrom> = mutable(context).asStateFlow()

    fun current(context: Context): OpenFrom = mutable(context).value

    fun save(context: Context, value: OpenFrom) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, value.name).apply()
        mutable(context).value = value
    }
}

/**
 * Size of a strip in dp. [length] runs along the screen edge, [swipe] is the movement that opens
 * the panel. A corner strip is an L: [length] is its width, [thickness] its height and [line] how
 * thick the L itself is.
 */
data class StripSize(val length: Int, val thickness: Int, val swipe: Int, val line: Int = 0)

data class StripSizes(val bottom: StripSize, val side: StripSize, val corner: StripSize) {
    fun of(openFrom: OpenFrom): StripSize = when {
        openFrom == OpenFrom.BOTTOM -> bottom
        openFrom.isCorner -> corner
        else -> side
    }
}

/** Remembers the strip sizes: one for the bottom, one for left and right, one for the corners. */
object StripPrefs {
    val DEFAULT = StripSizes(
        bottom = StripSize(200, 36, 14),
        side = StripSize(200, 24, 24),
        corner = StripSize(72, 72, 16, line = 20),
    )
    private const val FILE = "simple_panel"
    private var state: MutableStateFlow<StripSizes>? = null

    @Synchronized
    private fun mutable(context: Context): MutableStateFlow<StripSizes> =
        state ?: MutableStateFlow(
            StripSizes(
                bottom = load(context, "bottom", DEFAULT.bottom),
                side = load(context, "side", DEFAULT.side),
                corner = load(context, "corner", DEFAULT.corner),
            )
        ).also { state = it }

    private fun load(context: Context, name: String, default: StripSize): StripSize {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return StripSize(
            length = prefs.getInt("strip_${name}_length", default.length),
            thickness = prefs.getInt("strip_${name}_thickness", default.thickness),
            swipe = prefs.getInt("strip_${name}_swipe", default.swipe),
            line = prefs.getInt("strip_${name}_line", default.line),
        )
    }

    fun flow(context: Context): StateFlow<StripSizes> = mutable(context).asStateFlow()

    fun save(context: Context, openFrom: OpenFrom, size: StripSize) {
        val name = when {
            openFrom == OpenFrom.BOTTOM -> "bottom"
            openFrom.isCorner -> "corner"
            else -> "side"
        }
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt("strip_${name}_length", size.length)
            .putInt("strip_${name}_thickness", size.thickness)
            .putInt("strip_${name}_swipe", size.swipe)
            .putInt("strip_${name}_line", size.line)
            .apply()
        val flow = mutable(context)
        flow.value = when {
            openFrom == OpenFrom.BOTTOM -> flow.value.copy(bottom = size)
            openFrom.isCorner -> flow.value.copy(corner = size)
            else -> flow.value.copy(side = size)
        }
    }
}

/**
 * Invisible strip in the middle of the left, right or bottom screen edge, or in a corner, that
 * opens the panel.
 *
 * It only needs "Display over other apps". A side strip is at most 200dp tall because Android lets
 * an app take over the Back gesture on at most that much of an edge; Back still works above and below it.
 * The phone's Home gesture can never be taken over, so the bottom strip sits just above it.
 * A corner strip follows the rounded corner of the screen itself. The normal kind of window is always
 * below the status bar, so corners use the accessibility kind whenever that service is running.
 */
class SideSwipeOverlay(
    private val context: Context,
    private val isShadeOpen: () -> Boolean,
    private val accessibilityContext: () -> Context?,
    private val onOpen: () -> Unit,
) {
    // The window manager that holds the current strip.
    private var windowManager = context.getSystemService(WindowManager::class.java)
    private var windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private var cornerSize = StripPrefs.DEFAULT.corner
    private val density = context.resources.displayMetrics.density
    private var strip: View? = null
    private var stripSide: OpenFrom? = null
    private var openAfterPx = 0f
    private val hideColor = Runnable { strip?.background = null }

    @SuppressLint("ClickableViewAccessibility")
    fun attach(side: OpenFrom, size: StripSize) {
        openAfterPx = size.swipe * density
        if (side.isCorner) cornerSize = size
        val current = strip
        if (current != null && stripSide == side) {
            try {
                windowManager.updateViewLayout(current, paramsFor(side, size))
                if (side.isCorner) current.post { shapeTouchArea(current, side) }
            } catch (e: Exception) {
                android.util.Log.e("SideSwipeOverlay", "Could not resize the side strip", e)
            }
            return
        }
        detach()
        if (!side.usesStrip) return

        val host = if (side.isCorner) accessibilityContext() else null
        windowManager = (host ?: context).getSystemService(WindowManager::class.java)
        windowType = if (host != null) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        var startX = 0f
        var startY = 0f
        var opened = false
        val view = View(host ?: context).apply {
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.rawX
                        startY = event.rawY
                        opened = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - startX
                        val dy = event.rawY - startY
                        // From a corner, any swipe away from it counts: along either edge or diagonal.
                        val awayX = if (side.isLeftCorner) dx else -dx
                        val awayY = if (side.isTopCorner) dy else -dy
                        val inward = when {
                            side == OpenFrom.LEFT -> dx
                            side == OpenFrom.RIGHT -> -dx
                            side.isCorner -> maxOf(awayX, awayY)
                            else -> -dy
                        }
                        val sideways = when {
                            side == OpenFrom.BOTTOM -> abs(dx)
                            side.isCorner -> maxOf(-awayX, -awayY)
                            else -> abs(dy)
                        }
                        if (!opened && !isShadeOpen() && inward > openAfterPx && inward > sideways) {
                            opened = true
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onOpen()
                        }
                    }
                }
                true
            }
            if (side != OpenFrom.BOTTOM && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Without this the phone would treat the swipe as Back.
                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
                }
            }
            if (side.isCorner && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Touches outside the L shape go to the app below. Setting the region asks
                // for another layout, so it is only done when the size really changed.
                var lastWidth = 0
                var lastHeight = 0
                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    if (v.width != lastWidth || v.height != lastHeight) {
                        lastWidth = v.width
                        lastHeight = v.height
                        v.post { shapeTouchArea(v, side) }
                    }
                }
            }
        }
        try {
            windowManager.addView(view, paramsFor(side, size))
            strip = view
            stripSide = side
        } catch (e: Exception) {
            android.util.Log.e("SideSwipeOverlay", "Could not add the side strip", e)
        }
    }

    /** Colors the strip for a moment, so its size can be seen while it is being changed. */
    fun flash() {
        val view = strip ?: return
        val color = 0x991D9E75.toInt()
        val side = stripSide
        view.background = if (side != null && side.isCorner) {
            val width = view.layoutParams.width.toFloat()
            val height = view.layoutParams.height.toFloat()
            ShapeDrawable(PathShape(cornerPath(side, width, height, roundOutside = true), width, height)).apply {
                paint.color = color
            }
        } else {
            ColorDrawable(color)
        }
        view.removeCallbacks(hideColor)
        view.postDelayed(hideColor, 2000L)
    }

    /** An L along both edges, whose bend follows the rounded corner of the screen. */
    private fun cornerPath(side: OpenFrom, width: Float, height: Float, roundOutside: Boolean): Path {
        val line = (cornerSize.line * density).coerceAtMost(minOf(width, height))
        val radius = screenCornerPx(side).coerceAtMost(minOf(width, height))
        val innerRadius = (radius - line).coerceAtLeast(6f * density)
        // Drawn for the upper left corner first. Radii are pairs, starting at the upper left.
        val path = Path()
        val outer = if (roundOutside) radius else 0f
        path.addRoundRect(
            RectF(0f, 0f, width, height),
            floatArrayOf(outer, outer, 0f, 0f, 0f, 0f, 0f, 0f),
            Path.Direction.CW,
        )
        val hole = Path()
        hole.addRoundRect(
            RectF(line, line, width * 2f, height * 2f),
            floatArrayOf(innerRadius, innerRadius, 0f, 0f, 0f, 0f, 0f, 0f),
            Path.Direction.CW,
        )
        path.op(hole, Path.Op.DIFFERENCE)
        val mirror = Matrix()
        mirror.setScale(
            if (side.isLeftCorner) 1f else -1f,
            if (side.isTopCorner) 1f else -1f,
            width / 2f,
            height / 2f,
        )
        path.transform(mirror)
        return path
    }

    /** Radius of the phone's own rounded screen corner. */
    private fun screenCornerPx(side: OpenFrom): Float {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val position = when (side) {
                    OpenFrom.TOP_LEFT -> RoundedCorner.POSITION_TOP_LEFT
                    OpenFrom.TOP_RIGHT -> RoundedCorner.POSITION_TOP_RIGHT
                    OpenFrom.BOTTOM_LEFT -> RoundedCorner.POSITION_BOTTOM_LEFT
                    else -> RoundedCorner.POSITION_BOTTOM_RIGHT
                }
                val radius = windowManager.currentWindowMetrics.windowInsets.getRoundedCorner(position)?.radius ?: 0
                if (radius > 0) return radius.toFloat()
            } catch (_: Exception) {}
        }
        return 36f * density
    }

    private fun shapeTouchArea(view: View, side: OpenFrom) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val width = view.width
        val height = view.height
        if (width == 0 || height == 0) return
        val region = Region()
        region.setPath(
            cornerPath(side, width.toFloat(), height.toFloat(), roundOutside = false),
            Region(0, 0, width, height),
        )
        try {
            view.rootSurfaceControl?.setTouchableRegion(region)
        } catch (_: Exception) {}
    }

    private fun paramsFor(side: OpenFrom, size: StripSize): WindowManager.LayoutParams {
        val length = (size.length * density).toInt()
        val thickness = (size.thickness * density).toInt()
        val isWide = side == OpenFrom.BOTTOM || side.isCorner
        return WindowManager.LayoutParams(
            if (isWide) length.coerceAtMost(context.resources.displayMetrics.widthPixels) else thickness,
            if (isWide) thickness else length,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = when (side) {
                OpenFrom.LEFT -> Gravity.CENTER_VERTICAL or Gravity.LEFT
                OpenFrom.RIGHT -> Gravity.CENTER_VERTICAL or Gravity.RIGHT
                OpenFrom.TOP_LEFT -> Gravity.TOP or Gravity.LEFT
                OpenFrom.TOP_RIGHT -> Gravity.TOP or Gravity.RIGHT
                OpenFrom.BOTTOM_LEFT -> Gravity.BOTTOM or Gravity.LEFT
                OpenFrom.BOTTOM_RIGHT -> Gravity.BOTTOM or Gravity.RIGHT
                else -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
            if (side == OpenFrom.BOTTOM) y = homeGestureExtraPx()
            if (side.isCorner && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Reach the real corner of the screen, over the status bar and the home bar.
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            title = "SuperShadeSideSwipe"
        }
    }

    /** Height of the Home gesture zone that is not already covered by the navigation bar. */
    private fun homeGestureExtraPx(): Int = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = windowManager.currentWindowMetrics.windowInsets
            val gesture = insets.getInsetsIgnoringVisibility(WindowInsets.Type.mandatorySystemGestures()).bottom
            val bar = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
            (gesture - bar).coerceAtLeast(0)
        } else 0
    } catch (_: Exception) {
        0
    }

    fun detach() {
        strip?.let {
            try {
                windowManager.removeViewImmediate(it)
            } catch (_: Exception) {}
        }
        strip = null
        stripSide = null
    }
}
