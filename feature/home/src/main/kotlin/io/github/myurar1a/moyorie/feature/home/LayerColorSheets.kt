package io.github.myurar1a.moyorie.feature.home

import androidx.compose.runtime.Composable
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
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
    initialOpacity: Float,
    onColorChange: (String) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    CoreUiAccessedFillColorSheet(
        colorHex = initialColorHex,
        opacity = initialOpacity,
        onColorChange = onColorChange,
        onOpacityChange = onOpacityChange,
        onDismiss = onDismiss,
    )
}
