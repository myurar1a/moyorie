package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.StationId

/**
 * Pure Kotlin spatial engine placeholder for Phase 1 scaffolding.
 * Must remain free of Android SDK imports.
 */
object EngineMarker {
    fun wrapStationId(rawId: String): StationId = StationId(rawId)
}
