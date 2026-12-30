package io.github.myurar1a.moyorie.core.network

import io.github.myurar1a.moyorie.core.model.EkimemoAttr
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EkimemoAttrParserTest {

    @Test
    fun whitelistValuesMapToEnum() {
        assertEquals(EkimemoAttr.ECO, EkimemoAttrParser.parse("eco"))
        assertEquals(EkimemoAttr.HEAT, EkimemoAttrParser.parse("heat"))
        assertEquals(EkimemoAttr.COOL, EkimemoAttrParser.parse("cool"))
        assertEquals(EkimemoAttr.UNKNOWN, EkimemoAttrParser.parse("unknown"))
    }

    @Test
    fun missingOrUnknownValuesBecomeNull() {
        assertNull(EkimemoAttrParser.parse(null))
        assertNull(EkimemoAttrParser.parse(""))
        assertNull(EkimemoAttrParser.parse("ECO"))
        assertNull(EkimemoAttrParser.parse(" eco"))
        assertNull(EkimemoAttrParser.parse("future-attr"))
    }

    @Test
    fun dtoDecodesAttrAndDefaultsToNullWhenOmitted() {
        val json = Json { ignoreUnknownKeys = true }
        val withAttr = json.decodeFromString(
            RawStationDto.serializer(),
            """{"code":100201,"id":1,"name":"東京","original_name":"東京","name_kana":"とうきょう","closed":false,"lat":35.6812,"lng":139.7671,"prefecture":13,"lines":[1002],"attr":"cool"}""",
        )
        assertEquals("cool", withAttr.attr)
        assertEquals(EkimemoAttr.COOL, EkimemoAttrParser.parse(withAttr.attr))

        // Extra-only stations omit attr entirely.
        val withoutAttr = json.decodeFromString(
            RawStationDto.serializer(),
            """{"code":9923406,"id":20747,"name":"小名浜","original_name":"小名浜","name_kana":"おなはま","closed":false,"lat":36.9471,"lng":140.9045,"prefecture":7,"lines":[99234],"extra":true}""",
        )
        assertNull(withoutAttr.attr)
        assertNull(EkimemoAttrParser.parse(withoutAttr.attr))
    }
}
