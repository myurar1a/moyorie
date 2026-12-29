package io.github.myurar1a.moyorie.core.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineMarkerTest {
    @Test
    fun wrapStationIdUsesCoreModel() {
        assertEquals("20000", EngineMarker.wrapStationId("20000").value)
    }
}
