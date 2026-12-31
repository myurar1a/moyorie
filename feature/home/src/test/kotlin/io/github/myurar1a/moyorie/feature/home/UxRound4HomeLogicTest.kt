package io.github.myurar1a.moyorie.feature.home

import androidx.compose.ui.graphics.Color
import io.github.myurar1a.moyorie.core.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UxRound4HomeLogicTest {

    @Test
    fun topBarShadowAndScrimOnlyBelowHalfOpacity() {
        assertEquals(0f, TopBarAppearanceLogic.shadowAlphaForOpacity(96), 0f)
        assertEquals(0f, TopBarAppearanceLogic.shadowAlphaForOpacity(50), 0f)
        assertTrue(TopBarAppearanceLogic.shadowAlphaForOpacity(30) > 0f)
        assertTrue(
            TopBarAppearanceLogic.shadowAlphaForOpacity(0) >
                TopBarAppearanceLogic.shadowAlphaForOpacity(30),
        )
        assertEquals(0f, TopBarAppearanceLogic.scrimAlphaForOpacity(85), 0f)
        assertTrue(TopBarAppearanceLogic.scrimAlphaForOpacity(30) > 0f)
    }

    @Test
    fun topBarCustomColourAutoPicksTextColour() {
        val dark = TopBarAppearanceLogic.resolve(
            settings = AppSettings(
                topBarBackgroundColorHex = "#102030",
                topBarOpacityPercent = 30,
            ),
            themeBackground = Color.White,
            themeContent = Color.Black,
        )
        assertEquals(0.30f, dark.background.alpha, 0.001f)
        assertEquals(Color.White, dark.content)
        assertTrue(dark.textShadowAlpha > 0f)

        val light = TopBarAppearanceLogic.resolve(
            settings = AppSettings(topBarBackgroundColorHex = "#F5F5F5"),
            themeBackground = Color.Black,
            themeContent = Color.White,
        )
        assertEquals(Color.Black, light.content)
        assertEquals(0.96f, light.background.alpha, 0.001f)

        // Theme default keeps theme colours; malformed hex falls back.
        val theme = TopBarAppearanceLogic.resolve(
            settings = AppSettings(topBarBackgroundColorHex = "not-a-color"),
            themeBackground = Color.White,
            themeContent = Color.Black,
        )
        assertEquals(Color.Black, theme.content)
        assertEquals(0.96f, theme.background.alpha, 0.001f)
    }

    @Test
    fun fullscreenActualSizeKeepsButtonsUntilRealOverlap() {
        // Container 400dp tall, thin bar top padding 58dp, end cluster
        // 1 button: available at 42 = 400-58-42-8-20 = 272, plenty for
        // the 192dp four-button cluster. The old conservative math also
        // subtracted the menu button and hid buttons much earlier.
        val decision = FullscreenButtonLayoutLogic.decide(
            availableHeightAt42Dp = 272f,
            availableHeightAt36Dp = 278f,
            zoomButtonsVisible = true,
            hasFullscreenButton = true,
            fullscreenButtonIsExit = true,
        )
        assertEquals(42f, decision.buttonSizeDp, 0f)
        assertTrue(decision.showFullscreenButton)
        assertTrue(decision.showZoomButtons)
        assertTrue(decision.showMyLocationButton)
    }
}
