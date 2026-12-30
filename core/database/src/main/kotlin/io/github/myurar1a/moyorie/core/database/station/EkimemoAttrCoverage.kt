package io.github.myurar1a.moyorie.core.database.station

/**
 * How much of the installed station dataset carries the display-only
 * station-memory attribute (`stations.ekimemo_attr`).
 *
 * A database built before schema v3 (or a v2 seed asset migrated on first
 * launch) has the column but every value is NULL, and the normal update
 * flow skips re-downloading when the installed version already matches the
 * latest. [needsSameVersionRefetch] is the signal for the UI to offer an
 * explicit, user-initiated re-fetch of the same version to populate the
 * attribute; it must never trigger a download automatically.
 *
 * Obtain via [StationDatabaseHolder.getEkimemoAttrCoverage].
 */
data class EkimemoAttrCoverage(
    /** Main-dataset stations (`is_ekimemo_active = 1`). */
    val activeStationCount: Int,
    /** Of those, stations with a non-NULL `ekimemo_attr`. */
    val attributedStationCount: Int,
) {
    /** True once any attribute has been imported. */
    val hasAnyAttr: Boolean
        get() = attributedStationCount > 0

    /**
     * True when stations exist but none carries an attribute: the dataset
     * predates attribute import and only a same-version re-fetch (or a
     * newer dataset version) can populate it.
     */
    val needsSameVersionRefetch: Boolean
        get() = activeStationCount > 0 && attributedStationCount == 0

    /** Attributed fraction of active stations, 0.0 when there are none. */
    val coverageRatio: Double
        get() = if (activeStationCount <= 0) {
            0.0
        } else {
            attributedStationCount.toDouble() / activeStationCount.toDouble()
        }
}
