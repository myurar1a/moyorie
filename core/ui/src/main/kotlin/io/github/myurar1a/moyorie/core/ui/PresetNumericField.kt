package io.github.myurar1a.moyorie.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Preset chips + custom slider/numeric-input field (design doc §6.2).
 *
 * Selection state is derived from [value]: if it matches a preset that
 * chip is selected, otherwise "カスタム" is selected and the custom
 * editor is expanded. Tapping "カスタム" only expands the editor and
 * never changes the value. The slider persists on release; numeric
 * input persists on apply/IME-done after range validation, and invalid
 * input is reported without saving.
 *
 * @param customRange accepted range for custom input, in [toFloat] units.
 * @param sliderRange range covered by the slider (defaults to
 *   [customRange]); values outside it remain reachable via numeric input.
 * @param logScale slider uses a logarithmic scale (location interval).
 * @param snapStep slider values snap to this step in [toFloat] units.
 * @param allowOutOfRange special values (e.g. -1 = unlimited) that are
 *   valid custom input despite lying outside [customRange].
 */
@Composable
fun <T> PresetNumericField(
    title: String,
    description: String? = null,
    value: T,
    presets: List<T>,
    format: (T) -> String,
    customRange: ClosedFloatingPointRange<Float>,
    toFloat: (T) -> Float,
    fromFloat: (Float) -> T,
    parseInput: (String) -> T?,
    inputText: (T) -> String,
    inputLabel: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    sliderRange: ClosedFloatingPointRange<Float> = customRange,
    logScale: Boolean = false,
    snapStep: Float? = null,
    allowOutOfRange: (T) -> Boolean = { false },
    onValueChange: (T) -> Unit,
) {
    val valueFloat = toFloat(value)
    val isPreset = presets.any { abs(toFloat(it) - valueFloat) <= 0.001f }

    var customExpanded by rememberSaveable(title) { mutableStateOf(!isPreset) }
    // A restored non-preset value must show the custom editor, not hide
    // behind a chip that does not represent it.
    LaunchedEffect(isPreset) {
        if (!isPreset) customExpanded = true
    }

    var dragValue by remember(title) { mutableStateOf<Float?>(null) }
    var inputDraft by remember(value) { mutableStateOf(inputText(value)) }
    var inputError by remember(title) { mutableStateOf<String?>(null) }

    fun applyInput() {
        val parsed = parseInput(inputDraft)
        when {
            parsed == null -> inputError = "数値を入力してください"
            !allowOutOfRange(parsed) && toFloat(parsed) !in customRange -> {
                inputError = "${format(fromFloat(customRange.start))} 〜 " +
                    "${format(fromFloat(customRange.endInclusive))} の範囲で入力してください"
            }

            else -> {
                inputError = null
                onValueChange(parsed)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                text = format(dragValue?.let { fromFloat(it) } ?: value),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (description != null) {
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { preset ->
                FilterChip(
                    selected = isPreset && abs(toFloat(preset) - valueFloat) <= 0.001f,
                    onClick = {
                        customExpanded = false
                        inputError = null
                        onValueChange(preset)
                    },
                    enabled = enabled,
                    label = { Text(format(preset)) },
                )
            }
            FilterChip(
                selected = customExpanded || !isPreset,
                onClick = { customExpanded = true },
                enabled = enabled,
                label = { Text("カスタム") },
            )
        }
        if (customExpanded) {
            val sliderMin = sliderRange.start
            val sliderMax = sliderRange.endInclusive
            val currentSliderValue = (dragValue ?: valueFloat).coerceIn(sliderMin, sliderMax)
            if (logScale) {
                val logMin = ln(sliderMin)
                val logSpan = ln(sliderMax) - logMin
                Slider(
                    value = ((ln(currentSliderValue) - logMin) / logSpan).toFloat().coerceIn(0f, 1f),
                    onValueChange = { position ->
                        dragValue = exp(logMin + position * logSpan).toFloat()
                    },
                    onValueChangeFinished = {
                        dragValue?.let { raw ->
                            val snapped = if (snapStep != null) {
                                PresetLogic.snapToStep(raw, snapStep, sliderMin, sliderMax)
                            } else {
                                raw.coerceIn(sliderMin, sliderMax)
                            }
                            onValueChange(fromFloat(snapped))
                        }
                        dragValue = null
                    },
                    valueRange = 0f..1f,
                    enabled = enabled,
                )
            } else {
                Slider(
                    value = currentSliderValue,
                    onValueChange = { dragValue = it },
                    onValueChangeFinished = {
                        dragValue?.let { raw ->
                            val snapped = if (snapStep != null) {
                                PresetLogic.snapToStep(raw, snapStep, sliderMin, sliderMax)
                            } else {
                                raw.coerceIn(sliderMin, sliderMax)
                            }
                            onValueChange(fromFloat(snapped))
                        }
                        dragValue = null
                    },
                    valueRange = sliderRange,
                    enabled = enabled,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = inputDraft,
                    onValueChange = {
                        inputDraft = it
                        inputError = null
                    },
                    label = { Text(inputLabel) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    enabled = enabled,
                    isError = inputError != null,
                    supportingText = inputError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { applyInput() }),
                )
                OutlinedButton(onClick = { applyInput() }, enabled = enabled) {
                    Text("適用")
                }
            }
        }
    }
}
