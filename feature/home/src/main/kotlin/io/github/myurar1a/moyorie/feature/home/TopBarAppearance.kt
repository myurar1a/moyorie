package io.github.myurar1a.moyorie.feature.home

import androidx.compose.ui.graphics.Color
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.BannerColorPolicy

/**
 * Resolved top status-bar appearance (UX round 4), shared by the three
 * bar surfaces: explore normal bar, explore fullscreen thin bar, and
 * the records/settings fullscreen thin bar. One settings set drives
 * all three.
 *
 * Background is the theme surface by default, or the user-picked
 * colour; opacity applies to the background only (text/icons stay
 * opaque). Content colour is auto-picked black/white for a custom
 * background. Below 50% opacity the bar is mostly see-through, so text
 * gets a shadow and icon buttons a scrim, both scaled by how far below
 * 50% the opacity is.
 */
data class TopBarAppearance(
    val background: Color,
    val content: Color,
    /** 0 = no text shadow; grows as opacity drops below 50%. */
    val textShadowAlpha: Float,
    /** 0 = no icon scrim; grows as opacity drops below 50%. */
    val iconScrimAlpha: Float,
)

object TopBarAppearanceLogic {

    /** Opacity below which shadow/scrim kick in. */
    const val LOW_OPACITY_THRESHOLD_PERCENT = 50

    fun shadowAlphaForOpacity(opacityPercent: Int): Float {
        val opacity = opacityPercent.coerceIn(0, 100)
        if (opacity >= LOW_OPACITY_THRESHOLD_PERCENT) return 0f
        return (LOW_OPACITY_THRESHOLD_PERCENT - opacity) /
            LOW_OPACITY_THRESHOLD_PERCENT.toFloat() * 0.65f
    }

    fun scrimAlphaForOpacity(opacityPercent: Int): Float {
        val opacity = opacityPercent.coerceIn(0, 100)
        if (opacity >= LOW_OPACITY_THRESHOLD_PERCENT) return 0f
        return (LOW_OPACITY_THRESHOLD_PERCENT - opacity) /
            LOW_OPACITY_THRESHOLD_PERCENT.toFloat() * 0.45f
    }

    /** Parses "#RRGGBB" (alpha ignored); null when malformed. */
    fun parseHexColor(hex: String?): Color? {
        if (hex == null) return null
        val digits = hex.trim().removePrefix("#")
        if (digits.length != 6) return null
        val value = digits.toLongOrNull(16) ?: return null
        return Color(0xFF000000L or value)
    }

    fun resolve(
        settings: AppSettings,
        themeBackground: Color,
        themeContent: Color,
    ): TopBarAppearance {
        val opacity = settings.topBarOpacityPercent.coerceIn(0, 100)
        val custom = parseHexColor(settings.topBarBackgroundColorHex)
        val background = (custom ?: themeBackground).copy(alpha = opacity / 100f)
        val content = if (custom != null) {
            val argb = 0xFF000000L or
                ((custom.red * 255).toLong() shl 16) or
                ((custom.green * 255).toLong() shl 8) or
                (custom.blue * 255).toLong()
            Color(BannerColorPolicy.textColorArgbForBackground(argb))
        } else {
            themeContent
        }
        return TopBarAppearance(
            background = background,
            content = content,
            textShadowAlpha = shadowAlphaForOpacity(opacity),
            iconScrimAlpha = scrimAlphaForOpacity(opacity),
        )
    }
}
