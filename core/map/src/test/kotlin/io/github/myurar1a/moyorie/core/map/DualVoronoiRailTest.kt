package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.engine.PolylineCodec
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.LineKind
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import io.github.myurar1a.moyorie.core.model.VoronoiSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualVoronoiRailTest {

    private fun cell(id: String): VoronoiCell = VoronoiCell(
        seed = VoronoiSeed(1, 0.0, 0.0, 35.0, 139.0, id, setOf(id)),
        polygon = listOf(
            GeoPoint(35.0, 139.0),
            GeoPoint(35.01, 139.0),
            GeoPoint(35.01, 139.01),
            GeoPoint(35.0, 139.01),
        ),
    )

    @Test
    fun railColorsSwitchByKindAndTheme() {
        assertEquals(
            MapGeoJsonBuilder.RailLineColors("#000000", "#DEE2E6", "#A0A0A0"),
            MapGeoJsonBuilder.resolveRailColors(LineKind.JR, isDarkTheme = false),
        )
        assertEquals(
            MapGeoJsonBuilder.RailLineColors("#000000", "#8FA1AB", "#161616"),
            MapGeoJsonBuilder.resolveRailColors(LineKind.JR, isDarkTheme = true),
        )
        assertEquals(
            MapGeoJsonBuilder.RailLineColors("#000000", "#FFFFFF", "#118CA1"),
            MapGeoJsonBuilder.resolveRailColors(LineKind.SHINKANSEN, isDarkTheme = false),
        )
        assertEquals(
            MapGeoJsonBuilder.RailLineColors("#000000", "#0F778A", "#161616"),
            MapGeoJsonBuilder.resolveRailColors(LineKind.SHINKANSEN, isDarkTheme = true),
        )
        assertNull(MapGeoJsonBuilder.resolveRailColors(LineKind.OTHER, isDarkTheme = false))
        // Dash is 6x and gap 3x the band width.
        assertEquals(6f, MapGeoJsonBuilder.RAIL_DASH_WIDTH_MULTIPLE, 0f)
        assertEquals(3f, MapGeoJsonBuilder.RAIL_GAP_WIDTH_MULTIPLE, 0f)
    }

    @Test
    fun linesGeoJsonCarriesBandAndOutlineColors() {
        val encoded = PolylineCodec.encode(
            listOf(GeoPoint(35.0, 139.0), GeoPoint(35.01, 139.01)),
        )
        val jrDark = MapLineSegment("1", encoded, "#FF0000", isExtra = false, lineKind = LineKind.JR)
        val json = MapGeoJsonBuilder.buildLinesGeoJson(listOf(jrDark), isDarkTheme = true, extraOnly = false)
        assertTrue(json.contains("\"color\":\"#161616\""))
        assertTrue(json.contains("\"bandColor\":\"#8FA1AB\""))
        assertTrue(json.contains("\"outlineColor\":\"#000000\""))

        val shinkansenLight = MapLineSegment(
            "2", encoded, "#FF0000", isExtra = false, lineKind = LineKind.SHINKANSEN,
        )
        val json2 = MapGeoJsonBuilder.buildLinesGeoJson(
            listOf(shinkansenLight), isDarkTheme = false, extraOnly = false,
        )
        assertTrue(json2.contains("\"color\":\"#118CA1\""))
        assertTrue(json2.contains("\"bandColor\":\"#FFFFFF\""))
    }

    @Test
    fun voronoiGeoJsonUsesConfiguredBoundaryColor() {
        val json = MapGeoJsonBuilder.buildVoronoiGeoJson(
            cells = listOf(cell("1")),
            nearestStationId = null,
            normalBoundaryColorHex = "#1E88E5",
        )
        assertTrue(json.contains("\"boundaryColor\":\"#1E88E5\""))
        // Invalid colour falls back instead of breaking the layer.
        val fallback = MapGeoJsonBuilder.buildVoronoiGeoJson(
            cells = listOf(cell("1")),
            nearestStationId = null,
            normalBoundaryColorHex = "blue;evil",
        )
        assertTrue(fallback.contains("\"boundaryColor\":\"#607D8B\""))
        // Nearest emphasis still wins over the configured colour.
        val emphasis = MapGeoJsonBuilder.buildVoronoiGeoJson(
            cells = listOf(cell("1")),
            nearestStationId = "1",
            normalBoundaryColorHex = "#1E88E5",
        )
        assertTrue(emphasis.contains("\"boundaryColor\":\"#FF6F00\""))
    }

    @Test
    fun payloadDualFieldsAndLegacyFallback() {
        val legacy = MapOverlayPayload(voronoiCells = listOf(cell("legacy")))
        // Default judgment kind is game-spec: legacy cells land there.
        assertEquals(listOf("legacy"), legacy.effectiveGameVoronoiCells.map {
            it.seed.representativeStationId
        })
        assertTrue(legacy.effectiveRealVoronoiCells.isEmpty())
        assertEquals(legacy.effectiveGameVoronoiCells, legacy.judgmentVoronoiCells)

        val precise = legacy.copy(voronoiJudgmentKind = VoronoiDiagramKind.REAL_DISTANCE)
        assertTrue(precise.effectiveGameVoronoiCells.isEmpty())
        assertEquals(1, precise.effectiveRealVoronoiCells.size)
        assertEquals(precise.effectiveRealVoronoiCells, precise.judgmentVoronoiCells)

        // Explicit dual fields take precedence over the legacy field.
        val dual = MapOverlayPayload(
            voronoiCells = listOf(cell("legacy")),
            voronoiGameCells = listOf(cell("game")),
            voronoiRealCells = listOf(cell("real")),
        )
        assertEquals("game", dual.effectiveGameVoronoiCells[0].seed.representativeStationId)
        assertEquals("real", dual.effectiveRealVoronoiCells[0].seed.representativeStationId)

        // Defaults mirror AppSettings.
        assertTrue(dual.voronoiShowGameSpec)
        assertFalse(dual.voronoiShowRealDistance)
        assertEquals("#1E88E5", dual.voronoiGameColorHex)
        assertEquals("#607D8B", dual.voronoiRealColorHex)
    }

    @Test
    fun payloadDiffTracksDualVoronoiFields() {
        val base = MapOverlayPayload(voronoiGameCells = listOf(cell("1")))
        assertFalse(MapPayloadDiff.diff(base, base.copy()).voronoi)
        assertTrue(
            MapPayloadDiff.diff(base, base.copy(voronoiRealCells = listOf(cell("2")))).voronoi,
        )
        assertTrue(
            MapPayloadDiff.diff(base, base.copy(voronoiShowRealDistance = true)).voronoi,
        )
        assertTrue(
            MapPayloadDiff.diff(base, base.copy(voronoiShowGameSpec = false)).voronoi,
        )
        assertTrue(
            MapPayloadDiff.diff(base, base.copy(voronoiGameColorHex = "#000000")).voronoi,
        )
        assertTrue(
            MapPayloadDiff.diff(base, base.copy(voronoiRealColorHex = "#000000")).voronoi,
        )
        assertTrue(
            MapPayloadDiff.diff(
                base,
                base.copy(voronoiJudgmentKind = VoronoiDiagramKind.REAL_DISTANCE),
            ).voronoi,
        )
    }
}
