package io.github.myurar1a.moyorie.core.model

/**
 * Renderer-agnostic station pin style. Colors are 0xAARRGGBB in a [Long]
 * (alpha byte is always 0xFF; apply [alpha] separately so MapLibre data
 * expressions and Google Maps ARGB ints share one source of truth).
 *
 * [radiusScale] multiplies the renderer's base pin radius.
 * [ringArgb] is an outer ring drawn around the pin (designated station in
 * attribute mode), or null when no ring is needed.
 * [centerDotArgb] is a small dot drawn at the pin centre (accessed station
 * in attribute mode), or null when no dot is needed; its radius is
 * [centerDotRadiusScale] times the pin radius. The dot sits well inside
 * the pin, so it never collides with the designated ring outside it.
 */
data class StationPinStyle(
    val fillArgb: Long,
    val alpha: Float,
    val strokeArgb: Long,
    val strokeWidthPx: Float,
    val radiusScale: Float,
    val ringArgb: Long?,
    val centerDotArgb: Long? = null,
    val centerDotRadiusScale: Float = 0f,
)

/**
 * Single source of truth for station pin colors, shared by the MapLibre
 * and Google renderers, the mini radar, and the settings preview
 * (design doc §2.6 / §7.3).
 *
 * Priority (highest first): selected > nearest > deleted > designated /
 * mode encoding. Nearest (orange) and selected (cyan) always override the
 * mode fill so the "where am I / what did I tap" signal never gets lost
 * in attribute colors.
 *
 * Attribute mode encoding: the fill is always fully opaque (no
 * accessed/unaccessed alpha difference, which washed the attribute
 * colours out); an accessed station is marked by a white centre dot
 * instead, and a designated station by the outer red ring. Both marks
 * can coexist. [resolve]'s `outlineEnabled` gates the access-state mark
 * (the centre dot): with it off, accessed and unaccessed pins are
 * identical. The centre dot also survives the nearest/selected fill
 * override in attribute mode, so "already accessed" stays visible on
 * the highlighted pin; deleted (archived/extra) pins never get one.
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

    /** White centre dot marking an accessed station in attribute mode. */
    const val COLOR_CENTER_DOT: Long = 0xFFFFFFFF

    /** Yellow centre dot: yellow-new candidate (not accessed this month). */
    const val COLOR_CENTER_DOT_YELLOW: Long = 0xFFF9A825

    /** Brown centre dot: today-new candidate (accessed this month, not today). */
    const val COLOR_CENTER_DOT_TODAY: Long = 0xFF6D4C41

    /** Thin white edge around the centre dot for contrast on attr fills. */
    const val COLOR_CENTER_DOT_EDGE: Long = 0xFFFFFFFF

    /** Centre-dot radius as a fraction of the pin radius. */
    const val CENTER_DOT_RADIUS_SCALE: Float = 0.42f

    fun resolve(
        mode: StationPinColorMode,
        attr: EkimemoAttr?,
        accessed: Boolean,
        designated: Boolean,
        nearest: Boolean,
        selected: Boolean,
        deleted: Boolean,
        outlineEnabled: Boolean,
        newStationState: NewStationState? = null,
    ): StationPinStyle {
        // New-station centre dot for attribute mode; kept even when the
        // nearest/selected fill overrides the attribute colour. Red
        // candidates (never accessed) get no dot; yellow/today candidates
        // get yellow/brown dots; accessed today (or unknown date) white.
        // Without classification data, fall back to the accessed white dot.
        val centerDot = if (
            mode == StationPinColorMode.EKIMEMO_ATTR && outlineEnabled && !deleted
        ) {
            when (newStationState) {
                NewStationState.RED_CANDIDATE -> null
                NewStationState.YELLOW_CANDIDATE -> COLOR_CENTER_DOT_YELLOW
                NewStationState.TODAY_CANDIDATE -> COLOR_CENTER_DOT_TODAY
                NewStationState.ACCESSED_TODAY,
                NewStationState.ACCESSED_UNKNOWN_DATE -> COLOR_CENTER_DOT
                null -> if (accessed) COLOR_CENTER_DOT else null
            }
        } else {
            null
        }
        val centerDotScale = if (centerDot != null) CENTER_DOT_RADIUS_SCALE else 0f
        if (selected) {
            return StationPinStyle(
                COLOR_SELECTED, 1.0f, COLOR_STROKE, 2.5f, 1.5f, null, centerDot, centerDotScale,
            )
        }
        if (nearest) {
            return StationPinStyle(
                COLOR_NEAREST, 1.0f, COLOR_STROKE, 2.5f, 1.3f, null, centerDot, centerDotScale,
            )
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
                // otherwise be indistinguishable). The fill is always
                // opaque with a uniform outline/radius; accessed is the
                // white centre dot (gated by outlineEnabled), which sits
                // inside the pin and cannot collide with the ring.
                val ring = if (designated) COLOR_DESIGNATED else null
                StationPinStyle(
                    fill, 1.0f, COLOR_STROKE, 1.5f, 1.0f, ring, centerDot, centerDotScale,
                )
            }
        }
    }
}
