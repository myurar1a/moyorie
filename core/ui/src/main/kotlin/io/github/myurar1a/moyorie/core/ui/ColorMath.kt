package io.github.myurar1a.moyorie.core.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import io.github.myurar1a.moyorie.core.model.BannerColorPolicy
import kotlin.math.roundToInt

/** HSV color: hue 0..360, saturation/value 0..1. */
data class HsvColor(val hue: Float, val saturation: Float, val value: Float)

/**
 * Pure color conversions for the HSV picker and hex settings values.
 * ARGB colors are 0xAARRGGBB in a [Long], matching core:model.
 */
object ColorMath {

    /** Parses "#RRGGBB" or "RRGGBB" (case-insensitive) to ARGB, or null. */
    fun parseHexColor(raw: String): Long? {
        val hex = raw.trim().removePrefix("#")
        if (hex.length != 6) return null
        val rgb = hex.toLongOrNull(16) ?: return null
        return 0xFF000000L or rgb
    }

    /** Formats ARGB as "#RRGGBB" (alpha dropped). */
    fun formatHexColor(argb: Long): String =
        "#%06X".format(argb and 0xFFFFFFL)

    /**
     * White or black text ARGB for [backgroundArgb], whichever contrasts
     * more (WCAG). Delegates to core:model so the overlay banner and the
     * settings preview always agree.
     */
    fun readableTextColorArgb(backgroundArgb: Long): Long =
        BannerColorPolicy.textColorArgbForBackground(backgroundArgb)

    fun argbToHsv(argb: Long): HsvColor {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val hue = when {
            delta == 0f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }
        val normalizedHue = if (hue < 0f) hue + 360f else hue
        val saturation = if (maxC == 0f) 0f else delta / maxC
        return HsvColor(normalizedHue, saturation, maxC)
    }

    fun hsvToArgb(hsv: HsvColor): Long {
        val h = ((hsv.hue % 360f) + 360f) % 360f
        val s = hsv.saturation.coerceIn(0f, 1f)
        val v = hsv.value.coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return 0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    }
}
