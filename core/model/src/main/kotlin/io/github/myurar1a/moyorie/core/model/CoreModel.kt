package io.github.myurar1a.moyorie.core.model

/**
 * Minimal identifier placeholder for Phase 1 scaffolding.
 * Domain models and settings will be implemented in Phase 2+.
 */
data class StationId(val value: String)

enum class MapEngine {
    MAPLIBRE,
    GOOGLE_MAPS,
}
