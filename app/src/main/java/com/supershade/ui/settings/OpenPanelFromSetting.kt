package com.supershade.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.supershade.overlay.OpenFrom
import com.supershade.overlay.OpenFromPrefs
import com.supershade.overlay.StripPrefs
import kotlin.math.roundToInt

/** Same choice as in the panel's gear menu. It is needed here because Off hides the panel itself. */
@Composable
fun OpenPanelFromSetting() {
    val context = LocalContext.current
    val selected by remember { OpenFromPrefs.flow(context) }.collectAsState()

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Open panel from",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        )
        Text(
            text = when (selected) {
                OpenFrom.APP -> "Only the app named Quick panel opens it"
                OpenFrom.OFF -> "Nothing opens the panel"
                else -> "A swipe opens the panel"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OpenFrom.entries.forEach { choice ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.RadioButton) { OpenFromPrefs.save(context, choice) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = choice == selected, onClick = null)
                Text(
                    text = choice.label,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
        if (selected.usesStrip) StripSizeSetting(selected)
    }
}

/** Sliders for the invisible strip. It turns green for a moment after each change. */
@Composable
private fun StripSizeSetting(openFrom: OpenFrom) {
    val context = LocalContext.current
    val sizes by remember { StripPrefs.flow(context) }.collectAsState()
    val size = sizes.of(openFrom)
    val isWide = openFrom == OpenFrom.BOTTOM || openFrom.isCorner

    Text(
        text = "Swipe strip size",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier.padding(top = 12.dp),
    )
    Text(
        text = "The strip turns green while you change it. A bigger strip blocks more taps.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp),
    )
    // Android gives an app at most 200dp of a side edge, the rest stays with the Back gesture.
    val lengthRange = when {
        openFrom == OpenFrom.BOTTOM -> 80..400
        openFrom.isCorner -> 40..200
        else -> 80..200
    }
    val thicknessRange = when {
        openFrom == OpenFrom.BOTTOM -> 16..80
        openFrom.isCorner -> 40..200
        else -> 12..48
    }
    val lengthSlider = @Composable {
        SizeSlider(if (isWide) "Width" else "Height", size.length, lengthRange) {
            StripPrefs.save(context, openFrom, size.copy(length = it))
        }
    }
    val thicknessSlider = @Composable {
        SizeSlider(if (isWide) "Height" else "Width", size.thickness, thicknessRange) {
            StripPrefs.save(context, openFrom, size.copy(thickness = it))
        }
    }
    if (isWide) {
        lengthSlider()
        thicknessSlider()
    } else {
        thicknessSlider()
        lengthSlider()
    }
    if (openFrom.isCorner) {
        SizeSlider("Line thickness", size.line, 10..48) {
            StripPrefs.save(context, openFrom, size.copy(line = it))
        }
    }
    SizeSlider("Swipe needed to open", size.swipe, 8..60) {
        StripPrefs.save(context, openFrom, size.copy(swipe = it))
    }
    TextButton(onClick = { StripPrefs.save(context, openFrom, StripPrefs.DEFAULT.of(openFrom)) }) {
        Text("Reset size")
    }
}

@Composable
private fun SizeSlider(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(text = value.toString(), style = MaterialTheme.typography.bodyMedium)
    }
    Slider(
        value = value.toFloat(),
        onValueChange = { moved ->
            // Steps of 2 make a chosen number easy to hit.
            val next = ((moved / 2f).roundToInt() * 2).coerceIn(range.first, range.last)
            if (next != value) onChange(next)
        },
        valueRange = range.first.toFloat()..range.last.toFloat(),
    )
}
