package io.github.myurar1a.moyorie.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.myurar1a.moyorie.core.model.EkimemoAttr
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
import io.github.myurar1a.moyorie.core.model.StationPinStyle
import io.github.myurar1a.moyorie.core.model.StationPinStyleResolver

/** Small pin dot rendered from a resolved [StationPinStyle] (legend use). */
@Composable
fun StationPinDot(style: StationPinStyle, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(20.dp)) {
        drawPin(style, center, size.minDimension * 0.32f)
    }
}

private fun DrawScope.drawPin(style: StationPinStyle, center: Offset, baseRadius: Float) {
    val radius = baseRadius * style.radiusScale
    style.ringArgb?.let { ring ->
        drawCircle(
            color = argbLongToColor(ring),
            radius = radius + 4f,
            center = center,
            style = Stroke(width = 3f),
        )
    }
    drawCircle(
        color = argbLongToColor(style.fillArgb).copy(alpha = style.alpha),
        radius = radius,
        center = center,
    )
    drawCircle(
        color = argbLongToColor(style.strokeArgb),
        radius = radius,
        center = center,
        style = Stroke(width = style.strokeWidthPx),
    )
    style.centerDotArgb?.let { dot ->
        // Accessed marker in attribute mode: white dot at the center,
        // attribute fill stays fully opaque around it.
        drawCircle(
            color = argbLongToColor(dot),
            radius = radius * style.centerDotRadiusScale,
            center = center,
        )
    }
}

/**
 * Canvas mock-map preview (no tiles, no network) drawn with the same
 * [StationPinStyleResolver] as the real map, so the preview is WYSIWYG.
 */
@Composable
fun StationPinModePreview(
    mode: StationPinColorMode,
    outlineEnabled: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(84.dp)
            .clip(RoundedCornerShape(8.dp)),
    ) {
        drawRect(color = if (dark) Color(0xFF263238) else Color(0xFFE8F0E4))
        // Mock roads / river / voronoi boundaries.
        val road = if (dark) Color(0xFF546E7A) else Color(0xFFFFFFFF)
        val boundary = if (dark) Color(0xFF90A4AE) else Color(0xFFB0BEC5)
        drawLine(road, Offset(0f, size.height * 0.7f), Offset(size.width, size.height * 0.25f), strokeWidth = 10f)
        drawLine(road, Offset(size.width * 0.3f, 0f), Offset(size.width * 0.55f, size.height), strokeWidth = 8f)
        drawLine(boundary, Offset(0f, size.height * 0.45f), Offset(size.width, size.height * 0.5f), strokeWidth = 2f)
        drawLine(boundary, Offset(size.width * 0.65f, 0f), Offset(size.width * 0.6f, size.height), strokeWidth = 2f)

        val baseRadius = size.minDimension * 0.09f
        fun pin(
            xRatio: Float,
            yRatio: Float,
            attr: EkimemoAttr?,
            accessed: Boolean,
            designated: Boolean = false,
            nearest: Boolean = false,
            selected: Boolean = false,
            deleted: Boolean = false,
        ) {
            val style = StationPinStyleResolver.resolve(
                mode = mode,
                attr = attr,
                accessed = accessed,
                designated = designated,
                nearest = nearest,
                selected = selected,
                deleted = deleted,
                outlineEnabled = outlineEnabled,
            )
            drawPin(style, Offset(size.width * xRatio, size.height * yRatio), baseRadius)
        }

        when (mode) {
            StationPinColorMode.ACCESS_STATE -> {
                // Aligned 3 columns x 2 rows grid.
                pin(0.20f, 0.30f, null, accessed = false)
                pin(0.50f, 0.30f, null, accessed = true)
                pin(0.80f, 0.30f, null, accessed = false, designated = true)
                pin(0.20f, 0.72f, null, accessed = false, nearest = true)
                pin(0.50f, 0.72f, null, accessed = true, selected = true)
                pin(0.80f, 0.72f, null, accessed = true, deleted = true)
            }

            StationPinColorMode.EKIMEMO_ATTR -> {
                pin(0.14f, 0.28f, EkimemoAttr.ECO, accessed = true)
                pin(0.14f, 0.72f, EkimemoAttr.ECO, accessed = false)
                pin(0.38f, 0.28f, EkimemoAttr.HEAT, accessed = true)
                pin(0.38f, 0.72f, EkimemoAttr.HEAT, accessed = false)
                pin(0.62f, 0.28f, EkimemoAttr.COOL, accessed = true)
                pin(0.62f, 0.72f, EkimemoAttr.COOL, accessed = false)
                pin(0.84f, 0.28f, EkimemoAttr.ECO, accessed = true, designated = true)
                pin(0.84f, 0.72f, null, accessed = false, nearest = true)
            }
        }
    }
}

private data class LegendEntry(val label: String, val style: StationPinStyle)

private fun legendEntries(mode: StationPinColorMode, outlineEnabled: Boolean): List<LegendEntry> {
    fun style(
        attr: EkimemoAttr? = null,
        accessed: Boolean = false,
        designated: Boolean = false,
        nearest: Boolean = false,
        selected: Boolean = false,
        deleted: Boolean = false,
    ) = StationPinStyleResolver.resolve(
        mode, attr, accessed, designated, nearest, selected, deleted, outlineEnabled,
    )

    return when (mode) {
        StationPinColorMode.ACCESS_STATE -> listOf(
            LegendEntry("未アクセス", style(accessed = false)),
            LegendEntry("アクセス済み", style(accessed = true)),
            LegendEntry("指定駅", style(designated = true)),
            LegendEntry("最寄り", style(nearest = true)),
            LegendEntry("選択中", style(selected = true)),
            LegendEntry("削除済み", style(accessed = true, deleted = true)),
        )

        StationPinColorMode.EKIMEMO_ATTR -> listOf(
            LegendEntry("eco", style(EkimemoAttr.ECO, accessed = true)),
            LegendEntry("heat", style(EkimemoAttr.HEAT, accessed = true)),
            LegendEntry("cool", style(EkimemoAttr.COOL, accessed = true)),
            LegendEntry("属性なし", style(null, accessed = true)),
            LegendEntry(
                "アクセス済み（中心に白丸）",
                style(EkimemoAttr.ECO, accessed = true),
            ),
            LegendEntry(
                "未アクセス（白丸なし）",
                style(EkimemoAttr.ECO, accessed = false),
            ),
            LegendEntry(
                "指定駅（赤リング）",
                style(EkimemoAttr.ECO, accessed = true, designated = true),
            ),
            LegendEntry("最寄り", style(null, nearest = true)),
            LegendEntry("選択中", style(null, selected = true)),
        )
    }
}

/**
 * Station pin color-mode selector with previews, shared by the settings
 * screen and the home layer sheet (design doc §7.4). Selection applies
 * immediately through [onModeSelected].
 *
 * @param attrDataAvailable false when the installed station DB has no
 *   attribute data yet; a re-fetch notice (and button, when
 *   [onRefetchAttrData] is provided) is shown. Null = unknown.
 */
@Composable
fun StationPinColorModeSelector(
    currentMode: StationPinColorMode,
    outlineEnabled: Boolean,
    attrDataAvailable: Boolean?,
    onModeSelected: (StationPinColorMode) -> Unit,
    onOutlineEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onRefetchAttrData: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ModeCard(
                title = "アクセス状態",
                description = "青=未アクセス、緑=アクセス済み",
                mode = StationPinColorMode.ACCESS_STATE,
                selected = currentMode == StationPinColorMode.ACCESS_STATE,
                outlineEnabled = outlineEnabled,
                onClick = { onModeSelected(StationPinColorMode.ACCESS_STATE) },
                modifier = Modifier.weight(1f),
            )
            ModeCard(
                title = "駅メモ属性",
                description = "eco/heat/cool の色＋アクセス済みは中心に白丸",
                mode = StationPinColorMode.EKIMEMO_ATTR,
                selected = currentMode == StationPinColorMode.EKIMEMO_ATTR,
                outlineEnabled = outlineEnabled,
                onClick = { onModeSelected(StationPinColorMode.EKIMEMO_ATTR) },
                modifier = Modifier.weight(1f),
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            legendEntries(currentMode, outlineEnabled).forEach { entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StationPinDot(entry.style)
                    Text(entry.label, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        if (attrDataAvailable == false) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "駅メモ属性データがまだ取り込まれていません。属性モードでも、再取得するまでは属性なし（灰色）として表示されます。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (onRefetchAttrData != null) {
                        Button(onClick = onRefetchAttrData) {
                            Text("駅データを再取得して有効化（約5.6MB）")
                        }
                    }
                }
            }
        }

        SettingSwitchRow(
            title = "アクセス済みの中心に白丸を表示",
            description = "属性モードで、アクセス済み駅の中心に白い丸を表示します。属性色は常時そのまま表示されます。OFFでは属性色のみで表示します。",
            checked = outlineEnabled,
            enabled = currentMode == StationPinColorMode.EKIMEMO_ATTR,
            onCheckedChange = onOutlineEnabledChange,
        )
    }
}

@Composable
private fun ModeCard(
    title: String,
    description: String,
    mode: StationPinColorMode,
    selected: Boolean,
    outlineEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxHeight()
            .semantics {
                role = Role.RadioButton
                this.selected = selected
                contentDescription = title
            }
            .clickable { onClick() }
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = RoundedCornerShape(20.dp),
            ),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selected, onClick = onClick)
                Text(title, style = MaterialTheme.typography.titleSmall)
            }
            // Reserve two lines so both cards keep the same height
            // regardless of description length.
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                minLines = 2,
                modifier = Modifier.heightIn(min = 36.dp),
            )
            StationPinModePreview(mode, outlineEnabled, dark = false)
            StationPinModePreview(mode, outlineEnabled, dark = true)
            Text(
                "上: ライト / 下: ダーク",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Bottom-sheet wrapper around [StationPinColorModeSelector]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StationPinColorModeSheet(
    currentMode: StationPinColorMode,
    outlineEnabled: Boolean,
    attrDataAvailable: Boolean?,
    onModeSelected: (StationPinColorMode) -> Unit,
    onOutlineEnabledChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onRefetchAttrData: (() -> Unit)? = null,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("駅アイコンの色", style = MaterialTheme.typography.titleMedium)
            StationPinColorModeSelector(
                currentMode = currentMode,
                outlineEnabled = outlineEnabled,
                attrDataAvailable = attrDataAvailable,
                onModeSelected = onModeSelected,
                onOutlineEnabledChange = onOutlineEnabledChange,
                onRefetchAttrData = onRefetchAttrData,
            )
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("閉じる")
            }
        }
    }
}

/**
 * Accessed-area (voronoi) fill color selector: preset swatches, HSV
 * picker and opacity, with a mock-map preview. Shared by settings and
 * the home layer sheet.
 */
@Composable
fun AccessedFillColorSelector(
    colorHex: String,
    opacityPercent: Int,
    onColorChange: (String) -> Unit,
    onOpacityChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    // Local draft while dragging in the HSV picker; persisted only when
    // the gesture finishes so DataStore is not written per drag event.
    var localHex by remember(colorHex) { mutableStateOf(colorHex) }
    val colorArgb = ColorMath.parseHexColor(localHex) ?: 0xFF43A047L
    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Mock preview: some cells filled as "accessed".
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(RoundedCornerShape(8.dp)),
        ) {
            drawRect(color = Color(0xFFE8F0E4))
            val fill = argbLongToColor(colorArgb).copy(alpha = opacityPercent.coerceIn(0, 100) / 100f)
            val boundary = Color(0xFF90A4AE)
            val cells = listOf(
                listOf(0f to 0f, 0.38f to 0f, 0.30f to 0.55f, 0f to 0.62f),
                listOf(0.38f to 0f, 0.72f to 0f, 0.66f to 0.48f, 0.30f to 0.55f),
                listOf(0.72f to 0f, 1f to 0f, 1f to 0.58f, 0.66f to 0.48f),
                listOf(0f to 0.62f, 0.30f to 0.55f, 0.42f to 1f, 0f to 1f),
                listOf(0.30f to 0.55f, 0.66f to 0.48f, 0.74f to 1f, 0.42f to 1f),
                listOf(0.66f to 0.48f, 1f to 0.58f, 1f to 1f, 0.74f to 1f),
            )
            cells.forEachIndexed { index, cell ->
                val path = Path().apply {
                    cell.forEachIndexed { i, (x, y) ->
                        if (i == 0) moveTo(x * size.width, y * size.height)
                        else lineTo(x * size.width, y * size.height)
                    }
                    close()
                }
                if (index in setOf(0, 2, 4)) drawPath(path, fill)
                drawPath(path, boundary, style = Stroke(width = 2f))
            }
            val baseRadius = size.minDimension * 0.07f
            listOf(0.18f to 0.30f, 0.52f to 0.26f, 0.85f to 0.30f, 0.20f to 0.80f, 0.52f to 0.74f, 0.86f to 0.78f)
                .forEachIndexed { index, (x, y) ->
                    val style = StationPinStyleResolver.resolve(
                        mode = StationPinColorMode.ACCESS_STATE,
                        attr = null,
                        accessed = index in setOf(0, 2, 4),
                        designated = false,
                        nearest = false,
                        selected = false,
                        deleted = false,
                        outlineEnabled = true,
                    )
                    drawPin(style, Offset(x * size.width, y * size.height), baseRadius)
                }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PresetCatalog.voronoiAccessedFillColors.forEach { (hex, label) ->
                val selected = hex.equals(localHex, ignoreCase = true)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .semantics {
                            role = Role.RadioButton
                            this.selected = selected
                            contentDescription = "塗り色 $label"
                        }
                        .clickable(enabled = enabled) { onColorChange(hex) },
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(argbLongToColor(ColorMath.parseHexColor(hex) ?: 0xFF757575L))
                            .border(
                                width = if (selected) 3.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = CircleShape,
                            ),
                    )
                    Text(label, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        PresetNumericField(
            title = "不透明度",
            description = "アクセス済みエリアの塗りの濃さです。",
            value = opacityPercent,
            presets = PresetCatalog.voronoiAccessedFillOpacityPercent,
            format = { "${it}%" },
            customRange = 0f..100f,
            toFloat = { it.toFloat() },
            fromFloat = { kotlin.math.round(it).toInt() },
            parseInput = { it.trim().toIntOrNull() },
            inputText = { it.toString() },
            inputLabel = "カスタム値（%）",
            enabled = enabled,
            snapStep = 1f,
            onValueChange = onOpacityChange,
        )

        HsvColorPicker(
            colorArgb = colorArgb,
            onColorChange = { localHex = ColorMath.formatHexColor(it) },
            enabled = enabled,
            opacity = opacityPercent.coerceIn(0, 100) / 100f,
            onOpacityChange = { onOpacityChange(kotlin.math.round(it * 100).toInt()) },
            onColorChangeFinished = { onColorChange(localHex) },
            // Opacity is edited by the stepped slider above.
            showOpacitySlider = false,
        )

        Text(
            "※橙は最寄り駅ハイライトと紛れる場合があります。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Bottom-sheet wrapper around [AccessedFillColorSelector]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessedFillColorSheet(
    colorHex: String,
    opacityPercent: Int,
    onColorChange: (String) -> Unit,
    onOpacityChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("アクセス済みエリアの塗り色", style = MaterialTheme.typography.titleMedium)
            AccessedFillColorSelector(
                colorHex = colorHex,
                opacityPercent = opacityPercent,
                onColorChange = onColorChange,
                onOpacityChange = onOpacityChange,
            )
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("閉じる")
            }
        }
    }
}
