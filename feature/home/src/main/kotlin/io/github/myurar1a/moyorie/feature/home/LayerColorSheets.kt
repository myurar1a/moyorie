package io.github.myurar1a.moyorie.feature.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
import io.github.myurar1a.moyorie.core.ui.ColorMath
import io.github.myurar1a.moyorie.core.ui.HsvColorPicker
import io.github.myurar1a.moyorie.core.ui.AccessedFillColorSheet as CoreUiAccessedFillColorSheet
import io.github.myurar1a.moyorie.core.ui.StationPinColorModeSheet as CoreUiStationPinColorModeSheet

/**
 * Thin wrappers adapting the layer sheet to the shared `:core:ui` colour
 * components (station colour-mode sheet with resolver preview, HSV fill
 * colour picker). This file is the only call site from feature:home, so
 * signature changes in `:core:ui` are absorbed here.
 */

@Composable
fun StationPinColorModeSheet(
    currentMode: StationPinColorMode,
    outlineEnabled: Boolean,
    attributeDataAvailable: Boolean,
    onSelectMode: (StationPinColorMode) -> Unit,
    onOutlineEnabledChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    CoreUiStationPinColorModeSheet(
        currentMode = currentMode,
        outlineEnabled = outlineEnabled,
        attrDataAvailable = attributeDataAvailable,
        onModeSelected = onSelectMode,
        onOutlineEnabledChange = onOutlineEnabledChange,
        onDismiss = onDismiss,
    )
}

@Composable
fun AccessedFillColorSheet(
    initialColorHex: String,
    initialOpacityPercent: Int,
    onColorChange: (String) -> Unit,
    onOpacityChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    CoreUiAccessedFillColorSheet(
        colorHex = initialColorHex,
        opacityPercent = initialOpacityPercent,
        onColorChange = onColorChange,
        onOpacityChange = onOpacityChange,
        onDismiss = onDismiss,
    )
}

/**
 * HSV colour sheet for a Voronoi boundary line (game-spec or
 * real-distance), reusing the shared `:core:ui` picker. Persists only
 * when a gesture finishes, like the accessed-fill sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoronoiLineColorSheet(
    title: String,
    initialColorHex: String,
    onColorChange: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var localArgb by remember(initialColorHex) {
        mutableStateOf(ColorMath.parseHexColor(initialColorHex) ?: 0xFF1E88E5L)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            HsvColorPicker(
                colorArgb = localArgb,
                onColorChange = { localArgb = it },
                onColorChangeFinished = {
                    onColorChange(ColorMath.formatHexColor(localArgb))
                },
            )
        }
    }
}
