package com.example.ui.editor.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.BackgroundColorOption
import java.util.Locale

@Composable
fun ColorPickerDialog(
    initialColor: BackgroundColorOption,
    onDismiss: () -> Unit,
    onColorConfirmed: (BackgroundColorOption) -> Unit
) {
    val initialHsv = remember(initialColor.argb) {
        FloatArray(3).also { AndroidColor.colorToHSV(initialColor.argb, it) }
    }

    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var hexInput by remember { mutableStateOf(initialColor.hexString) }

    val activeArgb = remember(hue, saturation, value) {
        AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.color_picker_title),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(activeArgb))
                            .border(
                                1.5.dp,
                                MaterialTheme.colorScheme.outline,
                                RoundedCornerShape(14.dp)
                            )
                    )
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { raw ->
                            val sanitized = raw.uppercase(Locale.ROOT).take(7)
                            hexInput = sanitized
                            if (sanitized.matches(Regex("^#[0-9A-F]{6}$"))) {
                                val parsed = runCatching { AndroidColor.parseColor(sanitized) }.getOrNull()
                                if (parsed != null) {
                                    val hsv = FloatArray(3)
                                    AndroidColor.colorToHSV(parsed, hsv)
                                    hue = hsv[0]
                                    saturation = hsv[1]
                                    value = hsv[2]
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.color_picker_hex_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("color_picker_hex_input")
                    )
                }

                // Hue bar + slider
                Column {
                    Text(
                        text = "${stringResource(R.string.color_picker_hue)} (${hue.toInt()}°)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color.Red,
                                        Color.Yellow,
                                        Color.Green,
                                        Color.Cyan,
                                        Color.Blue,
                                        Color.Magenta,
                                        Color.Red
                                    )
                                )
                            )
                    )
                    Slider(
                        value = hue,
                        onValueChange = {
                            hue = it
                            val c = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
                            hexInput = String.format("#%06X", 0xFFFFFF and c)
                        },
                        valueRange = 0f..360f,
                        modifier = Modifier.testTag("color_picker_hue_slider")
                    )
                }

                // Saturation slider
                Column {
                    Text(
                        text = "${stringResource(R.string.color_picker_saturation)} (${(saturation * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = saturation,
                        onValueChange = {
                            saturation = it
                            val c = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
                            hexInput = String.format("#%06X", 0xFFFFFF and c)
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(activeArgb),
                            activeTrackColor = Color(activeArgb)
                        ),
                        modifier = Modifier.testTag("color_picker_sat_slider")
                    )
                }

                // Brightness slider
                Column {
                    Text(
                        text = "${stringResource(R.string.color_picker_brightness)} (${(value * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = value,
                        onValueChange = {
                            value = it
                            val c = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
                            hexInput = String.format("#%06X", 0xFFFFFF and c)
                        },
                        valueRange = 0f..1f,
                        modifier = Modifier.testTag("color_picker_val_slider")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val hex = String.format("#%06X", 0xFFFFFF and activeArgb)
                    onColorConfirmed(BackgroundColorOption(argb = activeArgb, label = hex))
                },
                modifier = Modifier.testTag("color_picker_apply_button")
            ) {
                Text(stringResource(R.string.action_apply))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("color_picker_cancel_button")
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
