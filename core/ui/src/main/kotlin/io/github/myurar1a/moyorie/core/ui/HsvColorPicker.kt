package io.github.myurar1a.moyorie.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Converts core:model-style 0xAARRGGBB [Long] to a Compose [Color]. */
fun argbLongToColor(argb: Long): Color = Color(argb.toInt())

/**
 * HSV color picker: saturation/value plane, hue bar, HEX input and an
 * optional opacity slider, with a live preview swatch.
 *
 * [colorArgb] is 0xAARRGGBB in a [Long] (alpha byte ignored; opacity is
 * reported separately through [onOpacityChange] when provided).
 * [onColorChange] fires continuously during drags for live preview;
 * [onColorChangeFinished] fires once when a gesture/hex edit completes,
 * so callers can persist only then instead of on every drag event.
 */
@Composable
fun HsvColorPicker(
    colorArgb: Long,
    onColorChange: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    opacity: Float? = null,
    onOpacityChange: ((Float) -> Unit)? = null,
    onColorChangeFinished: () -> Unit = {},
    /** False when opacity is edited by a stepped slider outside the picker. */
    showOpacitySlider: Boolean = true,
) {
    // Keep HSV as local state so hue survives saturation/value hitting 0
    // (where ARGB no longer encodes it). Resync only when the external
    // color differs from what the local HSV produces (preset tap etc.).
    var hsv by remember { mutableStateOf(ColorMath.argbToHsv(colorArgb)) }
    LaunchedEffect(colorArgb) {
        if (ColorMath.hsvToArgb(hsv) != (colorArgb or 0xFF000000L)) {
            hsv = ColorMath.argbToHsv(colorArgb)
        }
    }

    // Gesture detectors outlive recomposition; read the latest HSV
    // through updated state so drags never act on a stale hue.
    val currentHsv by rememberUpdatedState(hsv)
    val currentOnColorChange by rememberUpdatedState(onColorChange)
    val currentOnColorChangeFinished by rememberUpdatedState(onColorChangeFinished)
    fun update(next: HsvColor) {
        hsv = next
        currentOnColorChange(ColorMath.hsvToArgb(next))
    }

    var hexDraft by remember(colorArgb) { mutableStateOf(ColorMath.formatHexColor(colorArgb)) }
    var hexError by remember { mutableStateOf<String?>(null) }
    fun applyHex() {
        val parsed = ColorMath.parseHexColor(hexDraft)
        if (parsed == null) {
            hexError = "#RRGGBB 形式で入力してください"
        } else {
            hexError = null
            hsv = ColorMath.argbToHsv(parsed)
            onColorChange(parsed)
            onColorChangeFinished()
        }
    }

    var dragOpacity by remember { mutableStateOf<Float?>(null) }

    val pureHueColor = argbLongToColor(
        ColorMath.hsvToArgb(HsvColor(hsv.hue, 1f, 1f)),
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Preview over split white/black so opacity is visible.
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
            ) {
                Row(modifier = Modifier.matchParentSize()) {
                    Box(modifier = Modifier.weight(1f).height(48.dp).background(Color.White))
                    Box(modifier = Modifier.weight(1f).height(48.dp).background(Color.Black))
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(argbLongToColor(colorArgb).copy(alpha = dragOpacity ?: opacity ?: 1f)),
                )
            }
            Column {
                Text(ColorMath.formatHexColor(colorArgb), style = MaterialTheme.typography.bodyMedium)
                if (opacity != null) {
                    Text(
                        "不透明度 ${SettingsValueFormat.formatPercent(opacity)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Saturation (x) / value (y) plane.
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .clip(RoundedCornerShape(8.dp))
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        update(
                            currentHsv.copy(
                                saturation = (offset.x / size.width).coerceIn(0f, 1f),
                                value = 1f - (offset.y / size.height).coerceIn(0f, 1f),
                            ),
                        )
                        currentOnColorChangeFinished()
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectDragGestures(
                        onDragEnd = { currentOnColorChangeFinished() },
                        onDragCancel = { currentOnColorChangeFinished() },
                    ) { change, _ ->
                        update(
                            currentHsv.copy(
                                saturation = (change.position.x / size.width).coerceIn(0f, 1f),
                                value = 1f - (change.position.y / size.height).coerceIn(0f, 1f),
                            ),
                        )
                    }
                },
        ) {
            drawRect(color = pureHueColor)
            drawRect(
                brush = Brush.horizontalGradient(listOf(Color.White, Color.Transparent)),
            )
            drawRect(
                brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)),
            )
            val marker = Offset(hsv.saturation * size.width, (1f - hsv.value) * size.height)
            drawCircle(color = Color.White, radius = 10f, center = marker)
            drawCircle(color = Color.Black, radius = 7f, center = marker)
            drawCircle(color = argbLongToColor(colorArgb), radius = 5f, center = marker)
        }

        // Hue bar.
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        update(currentHsv.copy(hue = (offset.x / size.width).coerceIn(0f, 1f) * 360f))
                        currentOnColorChangeFinished()
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectDragGestures(
                        onDragEnd = { currentOnColorChangeFinished() },
                        onDragCancel = { currentOnColorChangeFinished() },
                    ) { change, _ ->
                        update(
                            currentHsv.copy(
                                hue = (change.position.x / size.width).coerceIn(0f, 1f) * 360f,
                            ),
                        )
                    }
                },
        ) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = (0..12).map { step ->
                        argbLongToColor(ColorMath.hsvToArgb(HsvColor(step * 30f, 1f, 1f)))
                    },
                ),
            )
            val x = (hsv.hue / 360f) * size.width
            drawCircle(color = Color.White, radius = 11f, center = Offset(x, size.height / 2f))
            drawCircle(color = pureHueColor, radius = 8f, center = Offset(x, size.height / 2f))
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = hexDraft,
                onValueChange = {
                    hexDraft = it
                    hexError = null
                },
                label = { Text("HEX（#RRGGBB）") },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = enabled,
                isError = hexError != null,
                supportingText = hexError?.let { msg -> { Text(msg) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { applyHex() }),
            )
            OutlinedButton(onClick = { applyHex() }, enabled = enabled) {
                Text("適用")
            }
        }

        if (showOpacitySlider && opacity != null && onOpacityChange != null) {
            Text("不透明度: ${(opacity * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = dragOpacity ?: opacity.coerceIn(0.05f, 0.5f),
                onValueChange = { dragOpacity = it },
                onValueChangeFinished = {
                    dragOpacity?.let(onOpacityChange)
                    dragOpacity = null
                },
                valueRange = 0.05f..0.5f,
                enabled = enabled,
            )
        }
    }
}
