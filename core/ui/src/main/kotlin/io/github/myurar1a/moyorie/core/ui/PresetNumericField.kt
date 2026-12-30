package io.github.myurar1a.moyorie.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Stepped-slider numeric field with a custom mode.
 *
 * Normal mode: the slider value is the *index* into [presets], so the
 * thumb snaps to the step values (dense near the default). The
 * "カスタム" button beside the slider switches to a continuous slider
 * plus numeric input; a saved value that matches no step automatically
 * shows in custom mode and is never rewritten by opening the screen.
 * "刻みに戻す" in custom mode snaps to the nearest step.
 *
 * The slider persists on release; numeric input persists on
 * apply/IME-done after range validation, and invalid input is reported
 * without saving.
 *
 * @param customRange accepted range for custom input, in [toFloat] units.
 * @param sliderRange range covered by the custom slider (defaults to
 *   [customRange]); values outside it remain reachable via numeric input.
 * @param logScale custom slider uses a logarithmic scale (location interval).
 * @param snapStep custom slider values snap to this step in [toFloat] units.
 * @param allowOutOfRange special values (e.g. -1 = unlimited) that are
 *   valid custom input despite lying outside [customRange]. Such values
 *   are also steps, so they stay reachable from the stepped slider.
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
    val presetFloats = presets.map(toFloat)
    val valueFloat = toFloat(value)
    val presetIndex = PresetLogic.presetIndexOrNull(valueFloat, presetFloats)
    val isPreset = presetIndex != null

    var customMode by rememberSaveable(title) { mutableStateOf(!isPreset) }
    // A restored off-step value must show the custom editor, not a step
    // slider that does not represent it.
    LaunchedEffect(isPreset) {
        if (!isPreset) customMode = true
    }

    var dragIndex by remember(title) { mutableStateOf<Float?>(null) }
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

    val displayedValue: T = when {
        customMode -> dragValue?.let { fromFloat(it) } ?: value
        dragIndex != null -> presets[dragIndex!!.roundToInt().coerceIn(presets.indices)]
        else -> value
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
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = format(displayedValue) + if (customMode && !isPreset) "（カスタム）" else "",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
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

        if (!customMode) {
            // Stepped slider; the custom button sits in the free space
            // beside it instead of taking its own row.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val currentIndex = (dragIndex ?: (presetIndex ?: 0).toFloat())
                    .coerceIn(0f, (presets.size - 1).toFloat())
                Slider(
                    value = currentIndex,
                    onValueChange = { dragIndex = it },
                    onValueChangeFinished = {
                        dragIndex?.let { index ->
                            onValueChange(presets[index.roundToInt().coerceIn(presets.indices)])
                        }
                        dragIndex = null
                    },
                    valueRange = 0f..(presets.size - 1).toFloat(),
                    steps = (presets.size - 2).coerceAtLeast(0),
                    enabled = enabled,
                    modifier = Modifier
                        .weight(1f)
                        .semantics {
                            contentDescription = title
                            stateDescription = format(displayedValue)
                        },
                )
                TextButton(
                    onClick = { customMode = true },
                    enabled = enabled,
                ) { Text("カスタム") }
            }
        } else {
            val sliderMin = sliderRange.start
            val sliderMax = sliderRange.endInclusive
            val currentSliderValue = (dragValue ?: valueFloat).coerceIn(sliderMin, sliderMax)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (logScale) {
                    val logMin = ln(sliderMin)
                    val logSpan = ln(sliderMax) - logMin
                    Slider(
                        value = ((ln(currentSliderValue) - logMin) / logSpan).toFloat()
                            .coerceIn(0f, 1f),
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
                        modifier = Modifier
                            .weight(1f)
                            .semantics {
                                contentDescription = title
                                stateDescription = format(displayedValue)
                            },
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
                        modifier = Modifier
                            .weight(1f)
                            .semantics {
                                contentDescription = title
                                stateDescription = format(displayedValue)
                            },
                    )
                }
                TextButton(
                    onClick = {
                        // Returning to steps snaps an off-step value to
                        // the nearest step; an on-step value is untouched.
                        if (!isPreset) {
                            val nearest = PresetLogic.nearestPresetIndex(valueFloat, presetFloats)
                            onValueChange(presets[nearest])
                        }
                        inputError = null
                        customMode = false
                    },
                    enabled = enabled,
                ) { Text("刻みに戻す") }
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

/**
 * Two-bound variant of [PresetNumericField] (random re-notification
 * interval): one [RangeSlider] picks lower/upper. Stepped mode uses step
 * indices; custom mode is a continuous RangeSlider plus two numeric
 * inputs. The lower bound is always kept strictly below the upper bound
 * ([PresetLogic.clampRangeIndices] / [PresetLogic.clampCustomRange]);
 * an off-step saved pair automatically shows in custom mode.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetRangeField(
    title: String,
    description: String? = null,
    minValue: Int,
    maxValue: Int,
    presets: List<Int>,
    format: (Int) -> String,
    customRange: IntRange,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onRangeChange: (min: Int, max: Int) -> Unit,
) {
    val presetFloats = presets.map { it.toFloat() }
    val minIndex = PresetLogic.presetIndexOrNull(minValue.toFloat(), presetFloats)
    val maxIndex = PresetLogic.presetIndexOrNull(maxValue.toFloat(), presetFloats)
    val isPresetPair = minIndex != null && maxIndex != null && minIndex < maxIndex

    var customMode by rememberSaveable(title) { mutableStateOf(!isPresetPair) }
    LaunchedEffect(isPresetPair) {
        if (!isPresetPair) customMode = true
    }

    var dragIndices by remember(title) { mutableStateOf<ClosedFloatingPointRange<Float>?>(null) }
    var dragValues by remember(title) { mutableStateOf<ClosedFloatingPointRange<Float>?>(null) }
    var minDraft by remember(minValue) { mutableStateOf(minValue.toString()) }
    var maxDraft by remember(maxValue) { mutableStateOf(maxValue.toString()) }
    var inputError by remember(title) { mutableStateOf<String?>(null) }

    fun applyInputs() {
        val parsedMin = minDraft.trim().toIntOrNull()
        val parsedMax = maxDraft.trim().toIntOrNull()
        when {
            parsedMin == null || parsedMax == null ->
                inputError = "数値を入力してください"

            parsedMin !in customRange || parsedMax !in customRange ->
                inputError = "${format(customRange.first)} 〜 ${format(customRange.last)} " +
                    "の範囲で入力してください"

            parsedMin >= parsedMax ->
                inputError = "下限は上限より小さい値にしてください"

            else -> {
                inputError = null
                onRangeChange(parsedMin, parsedMax)
            }
        }
    }

    val displayedMin: Int
    val displayedMax: Int
    if (!customMode) {
        val drag = dragIndices
        if (drag != null) {
            val (start, end) = PresetLogic.clampRangeIndices(
                drag.start.roundToInt(), drag.endInclusive.roundToInt(), presets.size,
            )
            displayedMin = presets[start]
            displayedMax = presets[end]
        } else {
            displayedMin = minValue
            displayedMax = maxValue
        }
    } else {
        val drag = dragValues
        if (drag != null) {
            val (start, end) = PresetLogic.clampCustomRange(
                drag.start, drag.endInclusive,
                customRange.first.toFloat(), customRange.last.toFloat(), minGap = 1f,
            )
            displayedMin = start.roundToInt()
            displayedMax = end.roundToInt()
        } else {
            displayedMin = minValue
            displayedMax = maxValue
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
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${format(displayedMin)} 〜 ${format(displayedMax)}" +
                    if (customMode && !isPresetPair) "（カスタム）" else "",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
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

        if (!customMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val current = dragIndices ?: run {
                    val (start, end) = PresetLogic.clampRangeIndices(
                        minIndex ?: 0, maxIndex ?: (presets.size - 1), presets.size,
                    )
                    start.toFloat()..end.toFloat()
                }
                RangeSlider(
                    value = current,
                    onValueChange = { range ->
                        val (start, end) = PresetLogic.clampRangeIndices(
                            range.start.roundToInt(),
                            range.endInclusive.roundToInt(),
                            presets.size,
                        )
                        dragIndices = start.toFloat()..end.toFloat()
                    },
                    onValueChangeFinished = {
                        dragIndices?.let { range ->
                            val (start, end) = PresetLogic.clampRangeIndices(
                                range.start.roundToInt(),
                                range.endInclusive.roundToInt(),
                                presets.size,
                            )
                            onRangeChange(presets[start], presets[end])
                        }
                        dragIndices = null
                    },
                    valueRange = 0f..(presets.size - 1).toFloat(),
                    steps = (presets.size - 2).coerceAtLeast(0),
                    enabled = enabled,
                    modifier = Modifier
                        .weight(1f)
                        .semantics {
                            contentDescription = title
                            stateDescription = "${format(displayedMin)} 〜 ${format(displayedMax)}"
                        },
                )
                TextButton(
                    onClick = { customMode = true },
                    enabled = enabled,
                ) { Text("カスタム") }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val current = dragValues ?: run {
                    val (start, end) = PresetLogic.clampCustomRange(
                        minValue.toFloat(), maxValue.toFloat(),
                        customRange.first.toFloat(), customRange.last.toFloat(), minGap = 1f,
                    )
                    start..end
                }
                RangeSlider(
                    value = current,
                    onValueChange = { range ->
                        val (start, end) = PresetLogic.clampCustomRange(
                            range.start.roundToInt().toFloat(),
                            range.endInclusive.roundToInt().toFloat(),
                            customRange.first.toFloat(), customRange.last.toFloat(), minGap = 1f,
                        )
                        dragValues = start..end
                    },
                    onValueChangeFinished = {
                        dragValues?.let { range ->
                            onRangeChange(
                                range.start.roundToInt(), range.endInclusive.roundToInt(),
                            )
                        }
                        dragValues = null
                    },
                    valueRange = customRange.first.toFloat()..customRange.last.toFloat(),
                    enabled = enabled,
                    modifier = Modifier
                        .weight(1f)
                        .semantics {
                            contentDescription = title
                            stateDescription = "${format(displayedMin)} 〜 ${format(displayedMax)}"
                        },
                )
                TextButton(
                    onClick = {
                        if (!isPresetPair) {
                            val start = PresetLogic.nearestPresetIndex(
                                minValue.toFloat(), presetFloats,
                            )
                            val end = PresetLogic.nearestPresetIndex(
                                maxValue.toFloat(), presetFloats,
                            )
                            val (clampedStart, clampedEnd) =
                                PresetLogic.clampRangeIndices(start, end, presets.size)
                            onRangeChange(presets[clampedStart], presets[clampedEnd])
                        }
                        inputError = null
                        customMode = false
                    },
                    enabled = enabled,
                ) { Text("刻みに戻す") }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = minDraft,
                    onValueChange = {
                        minDraft = it
                        inputError = null
                    },
                    label = { Text("下限") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    enabled = enabled,
                    isError = inputError != null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { applyInputs() }),
                )
                Text("〜")
                OutlinedTextField(
                    value = maxDraft,
                    onValueChange = {
                        maxDraft = it
                        inputError = null
                    },
                    label = { Text("上限") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    enabled = enabled,
                    isError = inputError != null,
                    supportingText = inputError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { applyInputs() }),
                )
                OutlinedButton(onClick = { applyInputs() }, enabled = enabled) {
                    Text("適用")
                }
            }
        }
    }
}
