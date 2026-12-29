package io.github.myurar1a.moyorie.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class CoreModelTest {
    @Test
    fun stationIdPreservesRawTextValue() {
        val id = StationId("1")
        assertEquals("1", id.value)
    }
}
