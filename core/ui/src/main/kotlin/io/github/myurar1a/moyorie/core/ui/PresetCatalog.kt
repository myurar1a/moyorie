package io.github.myurar1a.moyorie.core.ui

/**
 * All step values for the stepped-slider + custom numeric settings, in one place
 * so they can be tuned later without touching UI code.
 *
 * Policy: dense around each setting's default (where users actually
 * fine-tune), while still covering the whole practical range. The
 * default value of every setting is always present as a preset.
 * Special values are presets too: 0 = always/OFF, -1 = unlimited.
 */
object PresetCatalog {

    /** Location interval steps, ms. Default 3_000. Sub-second values are custom-only. */
    val minIntervalMs: List<Long> = listOf(
        1_000L, 2_000L, 3_000L, 4_000L, 5_000L, 10_000L, 15_000L, 30_000L, 60_000L,
    )

    /** Minimum movement distance steps, m. Default 0. */
    val minDistanceMeters: List<Float> = listOf(
        0f, 5f, 10f, 15f, 20f, 30f, 40f, 50f, 75f, 100f,
    )

    /** Auto-record max accuracy steps, m. Default 100. */
    val autoFillMaxAccuracyMeters: List<Float> = listOf(
        50f, 100f, 200f, 500f, 1_000f,
    )

    /** Track-log minimum interval steps, ms. Default 5_000. */
    val trackLogMinIntervalMs: List<Long> = listOf(
        1_000L, 2_000L, 3_000L, 4_000L, 5_000L, 7_500L, 10_000L,
        15_000L, 20_000L, 30_000L, 45_000L, 60_000L,
    )

    /** Track-log minimum distance steps, m. Default 20. */
    val trackLogMinDistanceMeters: List<Float> = listOf(
        0f, 5f, 10f, 15f, 20f, 25f, 30f, 40f, 50f, 75f, 100f, 150f, 200f,
    )

    /** Track-log accuracy filter steps, m. Default 100 (denser than auto-record). */
    val trackLogAccuracyFilterMeters: List<Float> = listOf(
        10f, 25f, 40f, 50f, 75f, 100f, 125f, 150f, 200f, 300f, 500f,
    )

    /** Track-log retention, days. Default 30, -1 = unlimited. */
    val trackRetentionDays: List<Int> = listOf(
        3, 7, 14, 21, 30, 45, 60, 90, 180, 365, -1,
    )

    /** Track-log size cap, MB. Default 50, -1 = unlimited. */
    val trackMaxSizeMb: List<Int> = listOf(
        5, 10, 20, 30, 50, 75, 100, 150, 200, 250, 350, 500, -1,
    )

    /** Nearby station count. Default 12. */
    val nearbyStationCount: List<Int> = listOf(3, 5, 8, 10, 12, 15, 20, 25, 30)

    /** Nearby station radius, km. Default 10. */
    val nearbyRadiusKm: List<Double> = listOf(
        0.5, 1.0, 2.0, 3.0, 5.0, 7.5, 10.0, 15.0, 20.0, 30.0, 50.0,
    )

    /** Distance-circle interval, m. Default 500. */
    val distanceCircleIntervalMeters: List<Int> = listOf(
        100, 200, 250, 300, 400, 500, 750, 1_000, 1_500, 2_000, 3_000, 5_000, 10_000,
    )

    /** Distance-circle count steps. Default 3. */
    val distanceCircleCount: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)

    /** Same-station notification cooldown, minutes. Default 5, 0 = always. */
    val reNotifyCooldownMinutes: List<Int> = listOf(
        0, 1, 2, 3, 4, 5, 6, 7, 8, 10, 15, 20, 30, 45, 60,
    )

    /** Fixed reminder interval steps, minutes (legacy mirror). Default 5. */
    val reNotifyFixedMinutes: List<Int> = listOf(
        1, 2, 3, 4, 5, 6, 8, 10, 15, 20, 30,
    )

    /** Fixed reminder interval steps, seconds. Default 300 (5min); includes 320 (5min20s). */
    val reNotifyFixedSeconds: List<Int> = listOf(
        60, 120, 180, 240, 300, 320, 360, 480, 600, 900, 1200, 1800,
    )

    /** Random reminder interval steps, seconds (same steps, incl. 320). */
    val reNotifyRandomSeconds: List<Int> = reNotifyFixedSeconds

    /** Top bar opacity presets, percent. Default 96. */
    val topBarOpacityPercent: List<Int> = listOf(30, 50, 70, 85, 96, 100)

    /** Navigation bar height presets, dp. Default 48. */
    val navigationBarHeightDp: List<Int> = listOf(40, 48, 56, 64)

    /** Paused movement-check interval steps, seconds. */
    val pauseMovementCheckIntervalSeconds: List<Int> = reNotifyFixedSeconds

    /** Paused movement threshold steps, m. Default 100. */
    val pauseMovementThresholdMeters: List<Int> = listOf(
        30, 50, 75, 100, 150, 200, 300, 500, 1000,
    )

    /**
     * Random re-notification interval steps, minutes (same steps as the
     * fixed interval; one RangeSlider picks lower/upper). Defaults 3..8.
     */
    val reNotifyRandomMinutes: List<Int> = reNotifyFixedMinutes

    /** Kept for callers that address the bounds separately. */
    val reNotifyRandomMinMinutes: List<Int> = reNotifyRandomMinutes
    val reNotifyRandomMaxMinutes: List<Int> = reNotifyRandomMinutes

    /** Default designated-station alert radius, m. Default 500. */
    val defaultTargetRadiusMeters: List<Int> = listOf(
        50, 100, 150, 200, 250, 500, 1_000,
    )

    /** Banner display duration steps, seconds. Default 5, cap 15. */
    val bannerDurationSec: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7, 8, 10, 12, 15)

    /** TTS speech rate multiplier. Default 1.0. */
    val ttsSpeechRate: List<Float> = listOf(
        0.5f, 0.7f, 0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.3f, 1.5f, 1.75f, 2.0f,
    )

    /** Mini-HUD opacity. Default 0.85. */
    val miniHudAlpha: List<Float> = listOf(
        0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.75f, 0.8f, 0.85f, 0.9f, 0.95f, 1.0f,
    )

    /** Accessed-area fill opacity percent steps. Default 30. */
    val voronoiAccessedFillOpacityPercent: List<Int> = listOf(
        10, 15, 20, 25, 30, 35, 40, 45, 50, 60, 70,
    )

    /** Accessed-area fill color presets: hex to display label. */
    val voronoiAccessedFillColors: List<Pair<String, String>> = listOf(
        "#43A047" to "緑",
        "#1E88E5" to "青",
        "#8E24AA" to "紫",
        "#EC407A" to "ピンク",
        "#E53935" to "赤",
        "#FB8C00" to "橙",
        "#FDD835" to "黄",
        "#00ACC1" to "水色",
        "#6D4C41" to "茶",
        "#757575" to "灰",
    )
}
