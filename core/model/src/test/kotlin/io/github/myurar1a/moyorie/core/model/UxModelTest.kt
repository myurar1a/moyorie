package io.github.myurar1a.moyorie.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UxModelTest {
    private val json = Json { ignoreUnknownKeys = true }

    // ---- AppSettings defaults & migration ----

    @Test
    fun uxSettingsDefaultsMatchEkimemoSupportPremise() {
        val s = AppSettings()
        assertEquals(ReNotifyMode.FIXED, s.reNotifyMode)
        assertEquals(5, s.reNotifyFixedMinutes)
        assertEquals(3, s.reNotifyRandomMinMinutes)
        assertEquals(8, s.reNotifyRandomMaxMinutes)
        assertEquals(false, s.reNotifyWithBannerAndTts)
        assertEquals(VibrationPattern.DOUBLE, s.vibrationPattern)
        assertEquals(StationPinColorMode.EKIMEMO_ATTR, s.stationPinColorMode)
        assertEquals(true, s.stationPinAttrAccessOutlineEnabled)
        assertEquals(false, s.voronoiAccessedFillEnabled)
        assertEquals("#43A047", s.voronoiAccessedFillColorHex)
        assertEquals(30, s.voronoiAccessedFillOpacityPercent)
        assertEquals(true, s.fullscreenAutoInMultiWindow)
        assertEquals(true, s.zoomButtonsVisible)
        assertEquals(false, s.trackLogSyncIntervalWithLocation)
    }

    @Test
    fun oldSettingsJsonDecodesWithNewDefaults() {
        // Pre-UX-redesign stored JSON: none of the new keys present.
        val oldJson = """
            {"minIntervalMs":1000,"autoFillEnabled":false,
             "reNotifyCooldownMinutes":10,"themeMode":"DARK",
             "targetAppPackages":["com.example.game"]}
        """.trimIndent()
        val decoded = json.decodeFromString(AppSettings.serializer(), oldJson)
        assertEquals(1000L, decoded.minIntervalMs)
        assertEquals(false, decoded.autoFillEnabled)
        assertEquals(10, decoded.reNotifyCooldownMinutes)
        assertEquals(ThemeMode.DARK, decoded.themeMode)
        // New fields fall back to defaults.
        assertEquals(ReNotifyMode.FIXED, decoded.reNotifyMode)
        assertEquals(VibrationPattern.DOUBLE, decoded.vibrationPattern)
        assertEquals(StationPinColorMode.EKIMEMO_ATTR, decoded.stationPinColorMode)
        assertEquals("#43A047", decoded.voronoiAccessedFillColorHex)
    }

    @Test
    fun emptySettingsJsonDecodesToDefaults() {
        val decoded = json.decodeFromString(AppSettings.serializer(), "{}")
        assertEquals(AppSettings(), decoded)
    }

    @Test
    fun newSettingsFieldsRoundTrip() {
        val settings = AppSettings(
            reNotifyMode = ReNotifyMode.RANDOM,
            reNotifyRandomMinMinutes = 2,
            reNotifyRandomMaxMinutes = 9,
            reNotifyWithBannerAndTts = true,
            vibrationPattern = VibrationPattern.TRIPLE,
            stationPinColorMode = StationPinColorMode.ACCESS_STATE,
            stationPinAttrAccessOutlineEnabled = false,
            voronoiAccessedFillEnabled = true,
            voronoiAccessedFillColorHex = "#8E24AA",
            voronoiAccessedFillOpacityPercent = 45,
            fullscreenAutoInMultiWindow = false,
            zoomButtonsVisible = false,
            trackLogSyncIntervalWithLocation = true,
        )
        val decoded = json.decodeFromString(
            AppSettings.serializer(),
            json.encodeToString(AppSettings.serializer(), settings),
        )
        assertEquals(settings, decoded)
    }

    @Test
    fun stationWithoutAttrDecodesAsNull() {
        val oldJson = """
            {"stationId":"1","sourceCode":"1","name":"函館","nameKana":"はこだて",
             "searchText":"函館","lat":41.77,"lng":140.72,"prefectureCode":1,
             "isEkimemoActive":true,"isRealClosed":false,
             "primaryLineId":"10","primaryLineName":"JR函館本線","lineCount":1}
        """.trimIndent()
        val station = json.decodeFromString(Station.serializer(), oldJson)
        assertNull(station.ekimemoAttr)
        val withAttr = station.copy(ekimemoAttr = EkimemoAttr.ECO)
        val decoded = json.decodeFromString(
            Station.serializer(),
            json.encodeToString(Station.serializer(), withAttr),
        )
        assertEquals(EkimemoAttr.ECO, decoded.ekimemoAttr)
    }

    // ---- StationPinStyleResolver ----

    private fun resolve(
        mode: StationPinColorMode = StationPinColorMode.EKIMEMO_ATTR,
        attr: EkimemoAttr? = EkimemoAttr.ECO,
        accessed: Boolean = false,
        designated: Boolean = false,
        nearest: Boolean = false,
        selected: Boolean = false,
        deleted: Boolean = false,
        outlineEnabled: Boolean = true,
    ) = StationPinStyleResolver.resolve(
        mode, attr, accessed, designated, nearest, selected, deleted, outlineEnabled,
    )

    @Test
    fun accessStateModeKeepsLegacyColors() {
        val unaccessed = resolve(StationPinColorMode.ACCESS_STATE, accessed = false)
        assertEquals(0xFF1976D2L, unaccessed.fillArgb)
        assertEquals(1.0f, unaccessed.alpha)
        assertNull(unaccessed.ringArgb)

        val accessed = resolve(StationPinColorMode.ACCESS_STATE, accessed = true)
        assertEquals(0xFF2E7D32L, accessed.fillArgb)
        // No centre dot in access-state mode: green already means accessed.
        assertNull(accessed.centerDotArgb)
        assertNull(unaccessed.centerDotArgb)

        // Designated is a red fill in legacy mode, not a ring.
        val designated = resolve(StationPinColorMode.ACCESS_STATE, designated = true)
        assertEquals(0xFFD32F2FL, designated.fillArgb)
        assertNull(designated.ringArgb)
    }

    @Test
    fun attrModeFillColors() {
        assertEquals(0xFF43A047L, resolve(attr = EkimemoAttr.ECO, accessed = true).fillArgb)
        assertEquals(0xFFE53935L, resolve(attr = EkimemoAttr.HEAT, accessed = true).fillArgb)
        assertEquals(0xFF1E88E5L, resolve(attr = EkimemoAttr.COOL, accessed = true).fillArgb)
        assertEquals(0xFF757575L, resolve(attr = EkimemoAttr.UNKNOWN, accessed = true).fillArgb)
        assertEquals(0xFF757575L, resolve(attr = null, accessed = true).fillArgb)
    }

    @Test
    fun attrModeAccessStateEncoding() {
        // Attribute fill is always opaque with uniform outline/radius;
        // accessed is marked by the white centre dot only.
        val accessed = resolve(attr = EkimemoAttr.HEAT, accessed = true)
        assertEquals(1.0f, accessed.alpha)
        assertEquals(StationPinStyleResolver.COLOR_CENTER_DOT, accessed.centerDotArgb)
        assertEquals(
            StationPinStyleResolver.CENTER_DOT_RADIUS_SCALE,
            accessed.centerDotRadiusScale,
        )
        // The dot stays well inside the pin (clear of the outer ring).
        assertTrue(accessed.centerDotRadiusScale < 0.5f)

        val unaccessed = resolve(attr = EkimemoAttr.HEAT, accessed = false)
        assertEquals(1.0f, unaccessed.alpha)
        assertNull(unaccessed.centerDotArgb)
        assertEquals(0f, unaccessed.centerDotRadiusScale)
        assertEquals(accessed.fillArgb, unaccessed.fillArgb)
        assertEquals(accessed.strokeWidthPx, unaccessed.strokeWidthPx)
        assertEquals(accessed.radiusScale, unaccessed.radiusScale)

        // Every attribute (incl. unknown/unimported) is opaque either way.
        for (attr in listOf(EkimemoAttr.ECO, EkimemoAttr.HEAT, EkimemoAttr.COOL, EkimemoAttr.UNKNOWN, null)) {
            assertEquals(1.0f, resolve(attr = attr, accessed = true).alpha)
            assertEquals(1.0f, resolve(attr = attr, accessed = false).alpha)
        }
    }

    @Test
    fun attrModeOutlineOffRemovesAccessEncoding() {
        val accessed = resolve(accessed = true, outlineEnabled = false)
        val unaccessed = resolve(accessed = false, outlineEnabled = false)
        assertEquals(1.0f, accessed.alpha)
        assertEquals(1.0f, unaccessed.alpha)
        assertNull(accessed.centerDotArgb)
        assertNull(unaccessed.centerDotArgb)
        assertEquals(accessed.strokeWidthPx, unaccessed.strokeWidthPx)
        assertEquals(accessed.radiusScale, unaccessed.radiusScale)
    }

    @Test
    fun attrModeDesignatedIsRedRingKeepingAttrFill() {
        // Ring (designated) and centre dot (accessed) coexist without
        // interfering: ring outside the pin, dot inside it.
        val style = resolve(attr = EkimemoAttr.COOL, accessed = true, designated = true)
        assertEquals(0xFF1E88E5L, style.fillArgb)
        assertEquals(0xFFD32F2FL, style.ringArgb)
        assertEquals(StationPinStyleResolver.COLOR_CENTER_DOT, style.centerDotArgb)

        val unaccessedDesignated = resolve(attr = EkimemoAttr.COOL, designated = true)
        assertEquals(0xFFD32F2FL, unaccessedDesignated.ringArgb)
        assertNull(unaccessedDesignated.centerDotArgb)
        assertEquals(1.0f, unaccessedDesignated.alpha)
    }

    @Test
    fun nearestAndSelectedOverrideBothModes() {
        for (mode in StationPinColorMode.entries) {
            val nearest = resolve(mode, accessed = true, designated = true, nearest = true)
            assertEquals(0xFFFF6F00L, nearest.fillArgb)
            assertEquals(1.0f, nearest.alpha)
            assertNull(nearest.ringArgb)
            // In attribute mode the accessed centre dot survives the
            // nearest/selected fill override; in access-state mode there
            // is no dot to begin with.
            if (mode == StationPinColorMode.EKIMEMO_ATTR) {
                assertEquals(StationPinStyleResolver.COLOR_CENTER_DOT, nearest.centerDotArgb)
            } else {
                assertNull(nearest.centerDotArgb)
            }

            val selected = resolve(
                mode, accessed = false, designated = true, nearest = true, selected = true,
            )
            assertEquals(0xFF00ACC1L, selected.fillArgb)
            assertTrue(selected.radiusScale > nearest.radiusScale)
            assertNull(selected.centerDotArgb)

            val selectedAccessed = resolve(mode, accessed = true, selected = true)
            if (mode == StationPinColorMode.EKIMEMO_ATTR) {
                assertEquals(
                    StationPinStyleResolver.COLOR_CENTER_DOT,
                    selectedAccessed.centerDotArgb,
                )
            } else {
                assertNull(selectedAccessed.centerDotArgb)
            }
        }
    }

    @Test
    fun deletedIsGrayAndSmall() {
        val deleted = resolve(accessed = true, designated = true, deleted = true)
        assertEquals(0xFF757575L, deleted.fillArgb)
        assertTrue(deleted.radiusScale < 1.0f)
        // Archived/extra pins never get the accessed centre dot.
        assertNull(deleted.centerDotArgb)
        // Selected still wins over deleted so a tapped archived station
        // is visibly highlighted.
        val selectedDeleted = resolve(deleted = true, selected = true)
        assertEquals(0xFF00ACC1L, selectedDeleted.fillArgb)
    }

    // ---- classifyLineKind ----

    @Test
    fun shinkansenByLineName() {
        assertEquals(LineKind.SHINKANSEN, classifyLineKind("東北新幹線", "JR東日本"))
        assertEquals(LineKind.SHINKANSEN, classifyLineKind("東海道新幹線", null))
        assertEquals(LineKind.SHINKANSEN, classifyLineKind("九州新幹線", "JR九州"))
        // Shinkansen wins even with a JR company.
        assertEquals(LineKind.SHINKANSEN, classifyLineKind("山形新幹線", "東日本旅客鉄道"))
    }

    @Test
    fun jrByCompanyName() {
        assertEquals(LineKind.JR, classifyLineKind("山手線", "JR東日本"))
        assertEquals(LineKind.JR, classifyLineKind("大阪環状線", "JR西日本"))
        assertEquals(LineKind.JR, classifyLineKind("函館本線", "JR北海道"))
        assertEquals(LineKind.JR, classifyLineKind("中央本線", "東海旅客鉄道"))
        assertEquals(LineKind.JR, classifyLineKind("予讃線", "四国旅客鉄道"))
        assertEquals(LineKind.JR, classifyLineKind("鹿児島本線", "九州旅客鉄道"))
        assertEquals(LineKind.JR, classifyLineKind("武蔵野線", "日本貨物鉄道"))
        assertEquals(LineKind.JR, classifyLineKind("総武本線", "ＪＲ東日本"))
        assertEquals(LineKind.JR, classifyLineKind("京浜東北線", "JR"))
    }

    @Test
    fun jrByLineNamePrefix() {
        assertEquals(LineKind.JR, classifyLineKind("JR山手線", null))
        assertEquals(LineKind.JR, classifyLineKind("JR函館本線", null))
        assertEquals(LineKind.JR, classifyLineKind("ＪＲ京都線", null))
    }

    @Test
    fun conservativeFallbackToOther() {
        // Bare conventional-line names without company info are not guessed.
        assertEquals(LineKind.OTHER, classifyLineKind("東海道本線", null))
        assertEquals(LineKind.OTHER, classifyLineKind("山手線", null))
        assertEquals(LineKind.OTHER, classifyLineKind("中央線", ""))
        // Private railways.
        assertEquals(LineKind.OTHER, classifyLineKind("京成線", "京成電鉄"))
        assertEquals(LineKind.OTHER, classifyLineKind("東急東横線", "東急電鉄"))
        assertEquals(LineKind.OTHER, classifyLineKind("南海本線", "南海電気鉄道"))
        assertEquals(LineKind.OTHER, classifyLineKind("銀座線", "東京メトロ"))
        // Company name containing JR later in the string is not a JR prefix.
        assertEquals(LineKind.OTHER, classifyLineKind("何か線", "何かJR鉄道"))
    }
}
