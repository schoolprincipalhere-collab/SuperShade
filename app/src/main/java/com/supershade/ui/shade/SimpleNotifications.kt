package com.supershade.ui.shade

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import com.supershade.domain.notification.model.ShadeNotification
import com.supershade.haptics.LocalSuperHaptics
import com.supershade.haptics.SuperHaptics
import com.supershade.util.ClockFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LineColor: Color get() = PanelStyle.fg.copy(alpha = 0.16f)
private val SecondaryText: Color get() = PanelStyle.fg.copy(alpha = 0.62f)

/** Remembers whether pop-up notification banners are allowed. */
object BannerPrefs {
    private const val FILE = "simple_panel"
    private const val KEY = "banners_enabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply()
    }
}

/** All notifications of one app, newest first. */
private class AppNotifications(
    val packageName: String,
    val all: List<ShadeNotification>,
) {
    // The "summary" entry only repeats what the real ones say.
    val shown: List<ShadeNotification> = all.filter { !it.isGroupSummary }.ifEmpty { all.take(1) }
    val canClear: Boolean = all.any { it.isClearable }
}

private fun List<ShadeNotification>.byApp(): List<AppNotifications> =
    groupBy { it.packageName }.map { (pkg, list) ->
        AppNotifications(pkg, list.sortedByDescending { it.postTime })
    }

private fun ShadeNotification.oneLine(): String =
    listOf(title, text).filter { it.isNotBlank() }.distinct().joinToString(": ")

private fun timeLabel(postTime: Long): String {
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    val date = Date(postTime)
    return if (day.format(date) == day.format(Date())) ClockFormat.time(date)
    else SimpleDateFormat("d MMM", Locale.getDefault()).format(date)
}

/** Big clock, date and gear above the notification list. */
@Composable
fun SimpleNotificationHeader(onOpenMenu: () -> Unit) {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(60_000L - System.currentTimeMillis() % 60_000L + 20L)
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 28.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ClockFormat.hourMinute(now),
                    color = PanelStyle.fg,
                    fontSize = 54.sp,
                    lineHeight = 58.sp,
                    fontWeight = FontWeight.Thin,
                )
                Text(
                    text = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(now),
                    color = PanelStyle.fg,
                    fontSize = 16.sp,
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onOpenMenu),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Options",
                    tint = PanelStyle.fg,
                    modifier = Modifier.size(27.dp),
                )
            }
        }
        Line()
    }
}

/** Plain list: app icon, app name, message and time, with thin lines between. */
@Composable
fun SimpleNotificationList(
    notifications: List<ShadeNotification>,
    onOpen: (ShadeNotification) -> Unit,
    onDismiss: (String) -> Unit,
    onCloseShade: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val hasAccess = remember(notifications) {
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }
    val apps = remember(notifications) { notifications.byApp() }

    if (!hasAccess) {
        NotificationAccessCard(modifier = modifier)
        return
    }
    if (apps.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text = "No notifications", color = SecondaryText, fontSize = 16.sp)
        }
        return
    }
    LazyColumn(modifier = modifier.fillMaxSize()) {
        items(items = apps, key = { it.packageName }) { app ->
            AppRow(app = app, onOpen = onOpen, onDismiss = onDismiss, onCloseShade = onCloseShade)
        }
    }
}

@Composable
private fun AppRow(
    app: AppNotifications,
    onOpen: (ShadeNotification) -> Unit,
    onDismiss: (String) -> Unit,
    onCloseShade: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalSuperHaptics.current ?: remember(context) { SuperHaptics(context) }
    var expanded by remember(app.packageName) { mutableStateOf(false) }
    val newest = app.shown.first()
    val several = app.shown.size > 1

    val appName = remember(app.packageName) {
        try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(app.packageName, 0)).toString()
        } catch (_: Exception) {
            app.packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
    val icon by produceState<ImageBitmap?>(null, app.packageName) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(app.packageName).toBitmap(132, 132).asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SwipeRightToDismiss(
            enabled = app.canClear,
            onDismissed = { app.all.filter { it.isClearable }.forEach { onDismiss(it.key) } },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onLongClick = {
                            // Per-app notification settings of the phone.
                            haptics.sheetDetent()
                            try {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                                onCloseShade()
                            } catch (_: Exception) {}
                        },
                        onClick = {
                            haptics.lightTap()
                            if (several) expanded = !expanded else onOpen(newest)
                        },
                    )
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(modifier = Modifier.size(42.dp).clip(RoundedCornerShape(10.dp))) {
                    icon?.let {
                        Image(bitmap = it, contentDescription = null, modifier = Modifier.fillMaxSize())
                    }
                }
                Spacer(modifier = Modifier.width(24.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (several) "$appName (${app.shown.size})" else appName,
                        color = PanelStyle.fg,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val line = newest.oneLine()
                    if (line.isNotBlank()) {
                        Text(
                            text = line,
                            color = SecondaryText,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(text = timeLabel(newest.postTime), color = SecondaryText, fontSize = 13.sp)
            }
        }

        if (expanded && several) {
            app.shown.forEach { item ->
                androidx.compose.runtime.key(item.key) {
                    SwipeRightToDismiss(enabled = item.isClearable, onDismissed = { onDismiss(item.key) }) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    haptics.lightTap()
                                    onOpen(item)
                                }
                                .padding(start = 90.dp, end = 24.dp, top = 8.dp, bottom = 10.dp),
                        ) {
                            Text(
                                text = item.oneLine().ifBlank { appName },
                                color = PanelStyle.fg.copy(alpha = 0.85f),
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(text = timeLabel(item.postTime), color = SecondaryText, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        Line(modifier = Modifier.padding(horizontal = 24.dp))
    }
}

/** Swipe right removes the row. Swipes to the left are left alone, so they turn to the tiles page. */
@Composable
private fun SwipeRightToDismiss(
    enabled: Boolean,
    onDismissed: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val currentOnDismissed by rememberUpdatedState(onDismissed)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var dragged = 0f
                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        if (over > 0f) {
                            change.consume()
                            dragged = over
                        }
                    }
                    if (start != null) {
                        val finished = horizontalDrag(start.id) { change ->
                            dragged = (dragged + change.positionChange().x).coerceAtLeast(0f)
                            change.consume()
                            val target = dragged
                            scope.launch { offset.snapTo(target) }
                        }
                        val width = size.width.toFloat()
                        val remove = finished && dragged > width * 0.3f
                        scope.launch {
                            if (remove) {
                                offset.animateTo(width)
                                currentOnDismissed()
                                delay(400L)
                            }
                            // Also brings the row back if the app refused to remove it.
                            offset.animateTo(0f)
                        }
                    }
                }
            }
            .graphicsLayer {
                translationX = offset.value
                alpha = (1f - offset.value / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
            },
    ) {
        content()
    }
}

/** Small options menu opened by the gear. */
@Composable
fun SimpleMenu(
    onEditTiles: () -> Unit,
    onOpenColors: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenPhoneSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalSuperHaptics.current ?: remember(context) { SuperHaptics(context) }
    var banners by remember { mutableStateOf(BannerPrefs.isEnabled(context)) }
    val openFrom = remember { com.supershade.overlay.OpenFromPrefs.current(context) }
    var choosingOpenFrom by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 40.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PanelStyle.card),
        ) {
            if (choosingOpenFrom) {
                com.supershade.overlay.OpenFrom.entries.forEachIndexed { index, choice ->
                    if (index > 0) Line()
                    MenuRow(choice.label, if (choice == openFrom) "\u2713" else null) {
                        haptics.lightTap()
                        com.supershade.overlay.OpenFromPrefs.save(context, choice)
                        val hint = when (choice) {
                            com.supershade.overlay.OpenFrom.OFF ->
                                "Quick panel is off. To bring it back, open the SuperShade app."
                            com.supershade.overlay.OpenFrom.APP ->
                                "Open the panel with the app named Quick panel."
                            else -> null
                        }
                        if (hint != null) {
                            android.widget.Toast.makeText(
                                context.applicationContext, hint, android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                        onClose()
                        if (choice == com.supershade.overlay.OpenFrom.OFF) {
                            com.supershade.domain.tile.PanelEvents.closeRequests.tryEmit(Unit)
                        }
                    }
                }
            } else {
                MenuRow("Edit tiles") {
                    haptics.lightTap()
                    onEditTiles()
                }
                Line()
                MenuRow("Shape and colors") {
                    haptics.lightTap()
                    onOpenColors()
                }
                Line()
                MenuRow("Notification banners", if (banners) "On" else "Off") {
                    banners = !banners
                    BannerPrefs.setEnabled(context, banners)
                    if (banners) haptics.tileToggleOn() else haptics.tileToggleOff()
                }
                Line()
                MenuRow("Open panel from", openFrom.label) {
                    haptics.lightTap()
                    choosingOpenFrom = true
                }
                Line()
                MenuRow("Bank mode") {
                    haptics.lightTap()
                    try {
                        context.startActivity(
                            Intent(context, com.supershade.ui.shortcut.BankModeActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (_: Exception) {}
                    onClose()
                    com.supershade.domain.tile.PanelEvents.closeRequests.tryEmit(Unit)
                }
                Line()
                MenuRow("SuperShade settings") {
                    haptics.lightTap()
                    onOpenAppSettings()
                }
                Line()
                MenuRow("Phone settings") {
                    haptics.lightTap()
                    onOpenPhoneSettings()
                }
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, value: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = PanelStyle.fg, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (value != null) {
            Text(text = value, color = SecondaryText, fontSize = 16.sp, textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun Line(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().height(1.dp).background(LineColor))
}
