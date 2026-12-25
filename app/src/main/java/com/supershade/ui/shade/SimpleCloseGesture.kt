package com.supershade.ui.shade

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Velocity
import com.supershade.domain.tile.PanelEvents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Swipe up anywhere to close the simple panel.
 *
 * Empty areas report through [drag] and [release]. Scrolling areas report through [connection]:
 * they scroll first, and once they cannot scroll further the same swipe moves the panel.
 */
class SimpleCloseGesture(
    private val scope: CoroutineScope,
    private val offset: Animatable<Float, AnimationVector1D>,
    private val heightPx: Float,
    private val density: Float,
) {
    var enabled = true
    var onClose: () -> Unit = {}

    private var position = 0f

    fun reset() {
        position = 0f
    }

    fun drag(dy: Float) {
        if (!enabled) return
        val next = (position + dy).coerceIn(-heightPx, 0f)
        if (next == position) return
        position = next
        scope.launch { offset.snapTo(next) }
    }

    fun release(velocityY: Float) {
        if (!enabled || position == 0f) return
        val farEnough = position < -56f * density && velocityY < 300f * density
        val flicked = velocityY < -350f * density
        if (farEnough || flicked) {
            scope.launch { offset.animateTo(-heightPx, tween(180)) }
            onClose()
        } else {
            position = 0f
            scope.launch { offset.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 600f)) }
        }
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            // Once the panel is moving, it follows the finger both ways before the list scrolls.
            if (!enabled || position == 0f || available.y == 0f) return Offset.Zero
            val before = position
            drag(available.y)
            return if (available.y < 0f) Offset(0f, available.y) else Offset(0f, position - before)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (!enabled || available.y >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
            drag(available.y)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (!enabled || position == 0f) return Velocity.Zero
            release(available.y)
            return Velocity(0f, available.y)
        }
    }
}

/** Closes the panel for the phone's own Home or Recents gesture, or when a tile opens another screen. */
@Composable
fun CloseOnHomeGesture(onClose: () -> Unit) {
    val context = LocalContext.current
    val currentOnClose by rememberUpdatedState(onClose)
    // Some tiles open a phone screen, which the panel would cover.
    LaunchedEffect(Unit) {
        PanelEvents.closeRequests.collect { currentOnClose() }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val reason = intent?.getStringExtra("reason") ?: return
                if (reason == "homekey" || reason == "recentapps") currentOnClose()
            }
        }
        @Suppress("DEPRECATION")
        val filter = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        val registered = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            true
        } catch (_: Exception) {
            false
        }
        onDispose {
            if (registered) {
                try {
                    context.unregisterReceiver(receiver)
                } catch (_: Exception) {}
            }
        }
    }
}
