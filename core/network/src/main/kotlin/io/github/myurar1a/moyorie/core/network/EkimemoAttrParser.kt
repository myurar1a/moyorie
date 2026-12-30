package io.github.myurar1a.moyorie.core.network

import io.github.myurar1a.moyorie.core.model.EkimemoAttr

/**
 * Whitelist validation for the upstream `attr` field.
 *
 * Only the four known values map to [EkimemoAttr]; anything else (missing
 * key on extra-only stations, a future upstream value, malformed data)
 * becomes null, i.e. "not imported", so an unrecognized attribute degrades
 * to the no-attribute display instead of failing the whole dataset import.
 * Matching is exact and case-sensitive, mirroring the upstream schema.
 *
 * The attribute is imported for display purposes only (station pin
 * coloring); it must not feed game logic such as attribute-affinity or
 * score calculation.
 */
object EkimemoAttrParser {
    fun parse(rawAttr: String?): EkimemoAttr? = when (rawAttr) {
        "eco" -> EkimemoAttr.ECO
        "heat" -> EkimemoAttr.HEAT
        "cool" -> EkimemoAttr.COOL
        "unknown" -> EkimemoAttr.UNKNOWN
        else -> null
    }
}
