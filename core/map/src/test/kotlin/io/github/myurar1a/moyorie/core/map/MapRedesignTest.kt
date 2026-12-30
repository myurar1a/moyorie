package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.model.EkimemoAttr
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.LineKind
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import io.github.myurar1a.moyorie.core.model.VoronoiSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapRedesignTest {

    private fun cell(vararg memberIds: String): VoronoiCell = VoronoiCell(
        seed = VoronoiSeed(
            clusterId = 1,
            x = 0.0,
            y = 0.0,
            lat = 35.0,
            lng = 139.0,
            representativeStationId = memberIds.first(),
            memberStationIds = memberIds.toSet(),
        ),
        polygon = listOf(
            GeoPoint(35.0, 139.0),
            GeoPoint(35.01, 139.0),
            GeoPoint(35.01, 139.01),
            GeoPoint(35.0, 139.01),
        ),
    )

    @Test
    fun payloadDiffOnlyFlagsChangedGroups() {
        val base = MapOverlayPayload(
            pins = listOf(
                MapStationPin("1", "駅", "線", 35.0, 139.0, StationPinKind.UNACCESSED),
            ),
            userLocation = UserLocationMarker(GeoPoint(35.0, 139.0), 10f),
        )
        // Camera-only change rebuilds nothing.
        val cameraMoved = base.copy(
            camera = base.camera.copy(lat = 36.0, zoom = 15.0, bearing = 40.0),
        )
        assertEquals(MapOverlayGroupDiff.NONE, MapPayloadDiff.diff(base, cameraMoved))

        // A GPS fix moving only the user dot touches userLocation (+radar).
        val fixMoved = base.copy(
            userLocation = UserLocationMarker(GeoPoint(35.001, 139.0), 8f),
        )
        val fixDiff = MapPayloadDiff.diff(base, fixMoved)
        assertTrue(fixDiff.userLocation)
        assertFalse(fixDiff.pins)
        assertFalse(fixDiff.lines)
        assertFalse(fixDiff.voronoi)

        // Colour-mode change rebuilds pins only.
        val modeChanged = base.copy(pinColorMode = StationPinColorMode.EKIMEMO_ATTR)
        val modeDiff = MapPayloadDiff.diff(base, modeChanged)
        assertTrue(modeDiff.pins)
        assertFalse(modeDiff.lines)
        assertFalse(modeDiff.voronoi)

        // Accessed-fill colour change rebuilds voronoi only.
        val fillChanged = base.copy(
            voronoiAccessedFillEnabled = true,
            voronoiAccessedFillColorHex = "#1E88E5",
        )
        val fillDiff = MapPayloadDiff.diff(base, fillChanged)
        assertTrue(fillDiff.voronoi)
        assertFalse(fillDiff.pins)

        // First apply builds everything.
        assertEquals(MapOverlayGroupDiff.ALL, MapPayloadDiff.diff(null, base))
    }

    @Test
    fun accessedFillWinsFillButBoundaryKeepsNearest() {
        val style = VoronoiCellStyleResolver.resolve(
            cell = cell("1"),
            nearestStationId = "1",
            selectedStationId = null,
            accessedStationIds = setOf("1"),
            accessedFillEnabled = true,
            accessedFillColorHex = "#43A047",
            accessedFillOpacity = 0.18f,
        )
        assertEquals(VoronoiFillRole.ACCESSED, style.fillRole)
        assertEquals(VoronoiBoundaryRole.NEAREST, style.boundaryRole)
        assertEquals("#43A047", style.fillColorHex)
    }

    @Test
    fun unaccessedNearestKeepsLegacyTintAndClusterAccessCounts() {
        val nearest = VoronoiCellStyleResolver.resolve(
            cell = cell("1", "2"),
            nearestStationId = "2",
            selectedStationId = null,
            accessedStationIds = emptySet(),
            accessedFillEnabled = true,
            accessedFillColorHex = "#43A047",
            accessedFillOpacity = 0.18f,
        )
        assertEquals(VoronoiFillRole.NEAREST, nearest.fillRole)

        // Same-position cluster: any accessed member fills the cell.
        val cluster = VoronoiCellStyleResolver.resolve(
            cell = cell("1", "2"),
            nearestStationId = null,
            selectedStationId = null,
            accessedStationIds = setOf("2"),
            accessedFillEnabled = true,
            accessedFillColorHex = "not-a-color",
            accessedFillOpacity = 2f,
        )
        assertEquals(VoronoiFillRole.ACCESSED, cluster.fillRole)
        assertEquals("#43A047", cluster.fillColorHex) // invalid hex falls back
        assertEquals(1f, cluster.fillOpacity) // clamped
    }

    @Test
    fun lineKindColours() {
        val jr = MapLineSegment("1", "", "#FF0000", isExtra = false, lineKind = LineKind.JR)
        val shinkansen = MapLineSegment("2", "", "#FF0000", isExtra = false, lineKind = LineKind.SHINKANSEN)
        val other = MapLineSegment("3", "", "#123456", isExtra = false, lineKind = LineKind.OTHER)
        val extraJr = MapLineSegment("4", "", "#FF0000", isExtra = true, lineKind = LineKind.JR)
        assertEquals(MapGeoJsonBuilder.JR_DASH_LIGHT_HEX, MapGeoJsonBuilder.resolveLineColor(jr, false))
        assertEquals(
            MapGeoJsonBuilder.SHINKANSEN_DASH_LIGHT_HEX,
            MapGeoJsonBuilder.resolveLineColor(shinkansen, false),
        )
        assertEquals(
            MapGeoJsonBuilder.SHINKANSEN_DASH_DARK_HEX,
            MapGeoJsonBuilder.resolveLineColor(shinkansen, true),
        )
        assertEquals("#123456", MapGeoJsonBuilder.resolveLineColor(other, false))
        // Extra (closed) lines stay grey even when JR.
        assertEquals("#90A4AE", MapGeoJsonBuilder.resolveLineColor(extraJr, false))
    }

    @Test
    fun railSymbolWidthsStayCloseToOtherLines() {
        // JR/Shinkansen share one symbol; its total width (outline) is
        // ~1.2-1.35x an ordinary line on MapLibre and ~1.36x on Google,
        // with the white band/dashes narrower inside it.
        val mapLibreRatio = MapGeoJsonBuilder.MAPLIBRE_RAIL_OUTLINE_WIDTH /
            MapGeoJsonBuilder.MAPLIBRE_OTHER_LINE_WIDTH
        assertTrue(mapLibreRatio in 1.2f..1.35f)
        assertTrue(
            MapGeoJsonBuilder.MAPLIBRE_RAIL_BAND_WIDTH <
                MapGeoJsonBuilder.MAPLIBRE_RAIL_OUTLINE_WIDTH,
        )
        val googleRatio = MapGeoJsonBuilder.GOOGLE_RAIL_OUTLINE_WIDTH_PX /
            MapGeoJsonBuilder.GOOGLE_OTHER_LINE_WIDTH_PX
        assertTrue(googleRatio in 1.2f..1.4f)
        assertTrue(
            MapGeoJsonBuilder.GOOGLE_RAIL_BAND_WIDTH_PX <
                MapGeoJsonBuilder.GOOGLE_RAIL_OUTLINE_WIDTH_PX,
        )
    }

    @Test
    fun darkFallbackStyleIsFiord() {
        assertEquals(
            "https://tiles.openfreemap.org/styles/fiord",
            MapOverlayPayload.DEFAULT_OPENFREEMAP_DARK,
        )
    }

    @Test
    fun pinsGeoJsonCarriesAttributeStyleAndRing() {
        val designatedEco = MapStationPin(
            stationId = "1",
            name = "駅",
            primaryLineName = "線",
            lat = 35.0,
            lng = 139.0,
            kind = StationPinKind.TARGET,
            ekimemoAttr = EkimemoAttr.ECO,
            isAccessed = false,
            isDesignated = true,
        )
        val json = MapGeoJsonBuilder.buildPinsGeoJson(
            pins = listOf(designatedEco),
            isDarkTheme = false,
            mode = StationPinColorMode.EKIMEMO_ATTR,
            outlineEnabled = true,
        )
        assertTrue(json.contains("\"color\":\"#43A047\"")) // eco fill
        // Attribute fill is always opaque; unaccessed has no centre dot.
        assertTrue(json.contains("\"alpha\":1.0"))
        assertTrue(json.contains("\"centerDotAlpha\":0.0"))
        assertTrue(json.contains("\"ringAlpha\":1.0")) // designated ring
        assertTrue(json.contains("\"ringColor\":\"#D32F2F\""))

        // Accessed + designated: white centre dot inside the pin, red
        // ring outside it, fill still opaque attribute colour.
        val accessedDesignatedEco = designatedEco.copy(isAccessed = true)
        val accessedJson = MapGeoJsonBuilder.buildPinsGeoJson(
            pins = listOf(accessedDesignatedEco),
            isDarkTheme = false,
            mode = StationPinColorMode.EKIMEMO_ATTR,
            outlineEnabled = true,
        )
        assertTrue(accessedJson.contains("\"color\":\"#43A047\""))
        assertTrue(accessedJson.contains("\"alpha\":1.0"))
        assertTrue(accessedJson.contains("\"centerDotColor\":\"#FFFFFF\""))
        assertTrue(accessedJson.contains("\"centerDotAlpha\":1.0"))
        assertTrue(accessedJson.contains("\"ringAlpha\":1.0"))

        // Access-encoding toggle off: no centre dot even when accessed.
        val outlineOffJson = MapGeoJsonBuilder.buildPinsGeoJson(
            pins = listOf(accessedDesignatedEco),
            isDarkTheme = false,
            mode = StationPinColorMode.EKIMEMO_ATTR,
            outlineEnabled = false,
        )
        assertTrue(outlineOffJson.contains("\"centerDotAlpha\":0.0"))
        assertTrue(outlineOffJson.contains("\"alpha\":1.0"))

        val accessJson = MapGeoJsonBuilder.buildPinsGeoJson(
            pins = listOf(designatedEco),
            isDarkTheme = false,
            mode = StationPinColorMode.ACCESS_STATE,
            outlineEnabled = true,
        )
        assertTrue(accessJson.contains("\"color\":\"#D32F2F\"")) // designated red fill
        assertTrue(accessJson.contains("\"ringAlpha\":0.0"))
        assertTrue(accessJson.contains("\"centerDotAlpha\":0.0"))
    }

    @Test
    fun voronoiGeoJsonCarriesFillAndBoundaryProperties() {
        val json = MapGeoJsonBuilder.buildVoronoiGeoJson(
            cells = listOf(cell("1")),
            nearestStationId = "1",
            accessedStationIds = setOf("1"),
            accessedFillEnabled = true,
            accessedFillColorHex = "#43A047",
            accessedFillOpacity = 0.18f,
            showBoundary = false,
        )
        assertTrue(json.contains("\"role\":\"accessed\""))
        assertTrue(json.contains("\"fillColor\":\"#43A047\""))
        // Boundary emphasis survives even with normal borders off.
        assertTrue(json.contains("\"boundaryColor\":\"#FF6F00\""))
        assertTrue(json.contains("\"boundaryWidth\":3.0"))
    }
}
