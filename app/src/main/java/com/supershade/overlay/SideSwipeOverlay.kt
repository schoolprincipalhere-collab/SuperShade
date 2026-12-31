package com.supershade.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/** What opens the panel: a swipe from an edge, only the "Quick panel" app icon, or nothing. */
enum class OpenFrom(val label: String) {
    TOP("Top"),
    LEFT("Left side"),
    RIGHT("Right side"),
    BOTTOM("Bottom"),
    APP("App icon"),
    OFF("Off");

    /** True when a side strip is needed. The top has its own overlay. */
    val usesStrip: Boolean get() = this == LEFT || this == RIGHT || this == BOTTOM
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

/** Size of a strip in dp. [length] runs along the screen edge, [swipe] is the movement that opens the panel. */
data class StripSize(val length: Int, val thickness: Int, val swipe: Int)

data class StripSizes(val bottom: StripSize, val side: StripSize) {
    fun of(openFrom: OpenFrom): StripSize = if (openFrom == OpenFrom.BOTTOM) bottom else side
}

/** Remembers the strip sizes, one for the bottom and one shared by left and right. */
object StripPrefs {
    val DEFAULT = StripSizes(bottom = StripSize(200, 36, 14), side = StripSize(200, 24, 24))
    private const val FILE = "simple_panel"
    private var state: MutableStateFlow<StripSizes>? = null

    @Synchronized
    private fun mutable(context: Context): MutableStateFlow<StripSizes> =
        state ?: MutableStateFlow(
            StripSizes(
                bottom = load(context, "bottom", DEFAULT.bottom),
                side = load(context, "side", DEFAULT.side),
            )
        ).also { state = it }

    private fun load(context: Context, name: String, default: StripSize): StripSize {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return StripSize(
            length = prefs.getInt("strip_${name}_length", default.length),
            thickness = prefs.getInt("strip_${name}_thickness", default.thickness),
            swipe = prefs.getInt("strip_${name}_swipe", default.swipe),
        )
    }

    fun flow(context: Context): StateFlow<StripSizes> = mutable(context).asStateFlow()

    fun save(context: Context, openFrom: OpenFrom, size: StripSize) {
        val isBottom = openFrom == OpenFrom.BOTTOM
        val name = if (isBottom) "bottom" else "side"
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt("strip_${name}_length", size.length)
            .putInt("strip_${name}_thickness", size.thickness)
            .putInt("strip_${name}_swipe", size.swipe)
            .apply()
        val flow = mutable(context)
        flow.value = if (isBottom) flow.value.copy(bottom = size) else flow.value.copy(side = size)
    }
}

/**
 * Invisible strip in the middle of the left, right or bottom screen edge that opens the panel.
 *
 * It only needs "Display over other apps". A side strip is at most 200dp tall because Android lets
 * an app take over the Back gesture on at most that much of an edge; Back still works above and below it.
 * The phone's Home gesture can never be taken over, so the bottom strip sits just above it.
 */
class SideSwipeOverlay(
    private val context: Context,
    private val isShadeOpen: () -> Boolean,
    private val onOpen: () -> Unit,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private var strip: View? = null
    private var stripSide: OpenFrom? = null
    private var openAfterPx = 0f
    private val hideColor = Runnable { strip?.background = null }

    @SuppressLint("ClickableViewAccessibility")
    fun attach(side: OpenFrom, size: StripSize) {
        openAfterPx = size.swipe * density
        val current = strip
        if (current != null && stripSide == side) {
            try {
                windowManager.updateViewLayout(current, paramsFor(side, size))
            } catch (e: Exception) {
                android.util.Log.e("SideSwipeOverlay", "Could not resize the side strip", e)
            }
            return
        }
        detach()
        if (!side.usesStrip) return

        var startX = 0f
        var startY = 0f
        var opened = false
        val view = View(context).apply {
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
                        val inward = when (side) {
                            OpenFrom.LEFT -> dx
                            OpenFrom.RIGHT -> -dx
                            else -> -dy
                        }
                        val sideways = if (side == OpenFrom.BOTTOM) abs(dx) else abs(dy)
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
        view.setBackgroundColor(0x991D9E75.toInt())
        view.removeCallbacks(hideColor)
        view.postDelayed(hideColor, 2000L)
    }

    private fun paramsFor(side: OpenFrom, size: StripSize): WindowManager.LayoutParams {
        val length = (size.length * density).toInt()
        val thickness = (size.thickness * density).toInt()
        val isBottom = side == OpenFrom.BOTTOM
        return WindowManager.LayoutParams(
            if (isBottom) length.coerceAtMost(context.resources.displayMetrics.widthPixels) else thickness,
            if (isBottom) thickness else length,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = when (side) {
                OpenFrom.LEFT -> Gravity.CENTER_VERTICAL or Gravity.LEFT
                OpenFrom.RIGHT -> Gravity.CENTER_VERTICAL or Gravity.RIGHT
                else -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
            if (side == OpenFrom.BOTTOM) y = homeGestureExtraPx()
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
