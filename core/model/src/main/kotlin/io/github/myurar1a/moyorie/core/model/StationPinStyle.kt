package io.github.myurar1a.moyorie.core.model

/**
 * Renderer-agnostic station pin style. Colors are 0xAARRGGBB in a [Long]
 * (alpha byte is always 0xFF; apply [alpha] separately so MapLibre data
 * expressions and Google Maps ARGB ints share one source of truth).
 *
 * [radiusScale] multiplies the renderer's base pin radius.
 * [ringArgb] is an outer ring drawn around the pin (designated station in
 * attribute mode), or null when no ring is needed.
 */
data class StationPinStyle(
    val fillArgb: Long,
    val alpha: Float,
    val strokeArgb: Long,
    val strokeWidthPx: Float,
    val radiusScale: Float,
    val ringArgb: Long?,
)

/**
 * Single source of truth for station pin colors, shared by the MapLibre
 * and Google renderers, the mini radar, and the settings preview
 * (design doc §2.6 / §7.3).
 *
 * Priority (highest first): selected > nearest > deleted > designated /
 * mode encoding. Nearest (orange) and selected (cyan) always override the
 * mode encoding so the "where am I / what did I tap" signal never gets
 * lost in attribute colors.
 */
object StationPinStyleResolver {

    // Legacy access-state encoding (§2.6).
    const val COLOR_UNACCESSED: Long = 0xFF1976D2
    const val COLOR_ACCESSED: Long = 0xFF2E7D32
    const val COLOR_DESIGNATED: Long = 0xFFD32F2F
    const val COLOR_NEAREST: Long = 0xFFFF6F00
    const val COLOR_SELECTED: Long = 0xFF00ACC1
    const val COLOR_DELETED: Long = 0xFF757575

    // Ekimemo attribute encoding (§7.3).
    const val COLOR_ATTR_ECO: Long = 0xFF43A047
    const val COLOR_ATTR_HEAT: Long = 0xFFE53935
    const val COLOR_ATTR_COOL: Long = 0xFF1E88E5
    const val COLOR_ATTR_UNKNOWN: Long = 0xFF757575

    const val COLOR_STROKE: Long = 0xFFFFFFFF

    fun resolve(
        mode: StationPinColorMode,
        attr: EkimemoAttr?,
        accessed: Boolean,
        designated: Boolean,
        nearest: Boolean,
        selected: Boolean,
        deleted: Boolean,
        outlineEnabled: Boolean,
    ): StationPinStyle {
        if (selected) {
            return StationPinStyle(COLOR_SELECTED, 1.0f, COLOR_STROKE, 2.5f, 1.5f, null)
        }
        if (nearest) {
            return StationPinStyle(COLOR_NEAREST, 1.0f, COLOR_STROKE, 2.5f, 1.3f, null)
        }
        if (deleted) {
            // Archived / extra closed station: gray and small.
            return StationPinStyle(COLOR_DELETED, 0.6f, COLOR_STROKE, 1.0f, 0.7f, null)
        }
        return when (mode) {
            StationPinColorMode.ACCESS_STATE -> {
                val fill = when {
                    designated -> COLOR_DESIGNATED
                    accessed -> COLOR_ACCESSED
                    else -> COLOR_UNACCESSED
                }
                StationPinStyle(fill, 1.0f, COLOR_STROKE, 1.5f, 1.0f, null)
            }

            StationPinColorMode.EKIMEMO_ATTR -> {
                val fill = when (attr) {
                    EkimemoAttr.ECO -> COLOR_ATTR_ECO
                    EkimemoAttr.HEAT -> COLOR_ATTR_HEAT
                    EkimemoAttr.COOL -> COLOR_ATTR_COOL
                    EkimemoAttr.UNKNOWN, null -> COLOR_ATTR_UNKNOWN
                }
                // Designated is an outer red ring here so the attribute
                // fill stays visible (heat red vs designated red would
                // otherwise be indistinguishable).
                val ring = if (designated) COLOR_DESIGNATED else null
                if (!outlineEnabled) {
                    // No access-state encoding at all: uniform alpha,
                    // normal outline and radius.
                    StationPinStyle(fill, 1.0f, COLOR_STROKE, 1.5f, 1.0f, ring)
                } else if (accessed) {
                    StationPinStyle(fill, 1.0f, COLOR_STROKE, 2.5f, 1.15f, ring)
                } else {
                    StationPinStyle(fill, 0.4f, COLOR_STROKE, 1.2f, 1.0f, ring)
                }
            }
        }
    }
}
