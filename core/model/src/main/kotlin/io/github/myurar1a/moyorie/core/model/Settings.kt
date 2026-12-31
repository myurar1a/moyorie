package io.github.myurar1a.moyorie.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class DistanceMode {
    /** Ekimemo game spec: Euclidean distance on raw lat/lng degrees. */
    EKIMEMO_GAME,

    /**
     * Legacy simple approximation. Kept so old saved settings decode;
     * treated as [EKIMEMO_GAME] (see [effective]).
     */
    SIMPLE_APPROX,

    /** Precise real distance (WGS84 ellipsoid). */
    GEODESIC_VINCENTY,
    ;

    /** The mode actually used for judgment; legacy values map to game spec. */
    val effective: DistanceMode
        get() = if (this == SIMPLE_APPROX) EKIMEMO_GAME else this

    val isGameSpec: Boolean get() = effective == EKIMEMO_GAME
}

@Serializable
enum class NearbyLimitType {
    COUNT,
    RADIUS,
    BOTH,
}

@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/**
 * Map-only theme, independent of the app theme ([ThemeMode]).
 * [FOLLOW_APP] (default) mirrors the app theme; LIGHT/DARK pin the map
 * style, rail colours and Google colour scheme regardless of the app.
 */
@Serializable
enum class MapThemeMode {
    FOLLOW_APP,
    LIGHT,
    DARK,
    ;

    /** Whether the map renders dark, given the resolved app theme. */
    fun isDark(appDark: Boolean): Boolean = when (this) {
        FOLLOW_APP -> appDark
        LIGHT -> false
        DARK -> true
    }
}

@Serializable
enum class TtsTargetFilter {
    ALL,
    UNACCESSED_ONLY,
    TARGET_ONLY,
}

@Serializable
enum class MiniHudTapAction {
    OPEN_APP,
    EXPAND_RADAR,
    EXPAND_MAPLIBRE,
}

@Serializable
enum class PrivilegeBackend {
    AUTO,
    ROOT_ONLY,
    SHIZUKU_ONLY,
    DISABLED,
}

@Serializable
enum class HudAnchorEdge {
    START,
    END,
}

/** Re-notification while staying at the same nearest station. */
@Serializable
enum class ReNotifyMode {
    OFF,
    FIXED,
    RANDOM,
}

/** Vibration pattern played on station access / nearest-station change. */
@Serializable
enum class VibrationPattern {
    NONE,
    SHORT,
    DOUBLE,
    LONG,
    TRIPLE,

    /** Short pulse repeated [AppSettings.vibrationRepeatCount] times. */
    REPEAT,
}

/** How station pin fill colors are chosen on the map. */
@Serializable
enum class StationPinColorMode {
    /** Legacy encoding: fill color = access state. */
    ACCESS_STATE,

    /** Fill color = Ekimemo attribute; access state = opacity + outline. */
    EKIMEMO_ATTR,
}

/**
 * Ekimemo station attribute, imported for display purposes only
 * (no game-logic use). `null` on [Station.ekimemoAttr] means the
 * attribute is absent upstream (extra dataset / not yet migrated),
 * while [UNKNOWN] is an explicit upstream `unknown` value.
 */
@Serializable
enum class EkimemoAttr {
    ECO,
    HEAT,
    COOL,
    UNKNOWN,
}

@Serializable
enum class AccessSource(val code: Int) {
    AUTO(0),
    MANUAL(1),
    JSON_RESTORE(2),
    CSV_IMPORT(3),
    ;

    companion object {
        fun fromCode(code: Int): AccessSource = entries.firstOrNull { it.code == code } ?: AUTO
    }
}

/**
 * Backup-eligible user preferences.
 * Device-local transient UI/maintenance state lives exclusively in [DeviceLocalState].
 */
@Serializable
data class AppSettings(
    // Location & recording
    val minIntervalMs: Long = 3_000L,
    val minDistanceMeters: Float = 0f,
    val autoFillEnabled: Boolean = true,
    val autoFillAllowWarp: Boolean = true,
    val autoFillMaxAccuracyMeters: Float = 100f,
    val trackLogEnabled: Boolean = false,
    val trackLogMinIntervalMs: Long = 5_000L,
    val trackLogMinDistanceMeters: Float = 20f,
    val trackLogAccuracyFilterMeters: Float = 100f,
    val trackRetentionDays: Int = 30,
    val trackMaxSizeMb: Int = 50,
    // Spatial & calculation
    val distanceMode: DistanceMode = DistanceMode.EKIMEMO_GAME,
    val nearbyLimitType: NearbyLimitType = NearbyLimitType.COUNT,
    val nearbyStationCount: Int = 12,
    val nearbyRadiusKm: Double = 10.0,
    // Advanced (reference display & extra dataset)
    val showArchivedAccessedStations: Boolean = false,
    val includeExtraDataset: Boolean = false,
    val showExtraClosedStations: Boolean = false,
    // Map & appearance
    val mapEngine: MapEngine = MapEngine.MAPLIBRE,
    val lightStyleUrl: String = DEFAULT_LIGHT_STYLE_URL,
    val darkStyleUrl: String = DEFAULT_DARK_STYLE_URL,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val mapThemeMode: MapThemeMode = MapThemeMode.FOLLOW_APP,
    val showVoronoi: Boolean = true,
    val showRadarCircles: Boolean = false,
    val distanceCircleIntervalMeters: Int = 500,
    val distanceCircleCount: Int = 3,
    val showLinePolylines: Boolean = true,
    // Notifications, TTS, overlay
    val reNotifyCooldownMinutes: Int = 5,
    val distinctAccessNotification: Boolean = true,
    val defaultTargetRadiusMeters: Int = 500,
    val ttsEnabled: Boolean = false,
    val ttsTargetFilter: TtsTargetFilter = TtsTargetFilter.ALL,
    val ttsAlwaysReadTargetAlert: Boolean = true,
    val ttsPreferKana: Boolean = true,
    val ttsSpeechRate: Float = 1.0f,
    val bannerOverlayEnabled: Boolean = true,
    val bannerDurationSec: Int = 5,
    /** Banner background "#RRGGBB"; null = theme default surface. */
    val bannerBackgroundColorHex: String? = null,
    /** Banner background opacity percent (20..100); text stays opaque. */
    val bannerBackgroundAlphaPercent: Int = 100,
    /** Banner width as percent of screen width (50..100). */
    val bannerWidthPercent: Int = 100,
    val miniHudEnabled: Boolean = false,
    val miniHudAlpha: Float = 0.85f,
    val miniHudTapAction: MiniHudTapAction = MiniHudTapAction.OPEN_APP,
    val suppressWhenTargetAppForeground: Boolean = false,
    val targetAppPackages: Set<String> = emptySet(),
    // UX redesign (defaults tuned for an Ekimemo support app).
    // Re-notification while the same station stays nearest: FIXED repeats
    // every [reNotifyFixedMinutes]; RANDOM picks a fresh interval in
    // [reNotifyRandomMinMinutes, reNotifyRandomMaxMinutes] each time.
    val reNotifyMode: ReNotifyMode = ReNotifyMode.FIXED,
    val reNotifyFixedMinutes: Int = 5,
    val reNotifyRandomMinMinutes: Int = 3,
    val reNotifyRandomMaxMinutes: Int = 8,
    val reNotifyWithBannerAndTts: Boolean = false,
    val vibrationPattern: VibrationPattern = VibrationPattern.DOUBLE,
    /** Pulse count for [VibrationPattern.REPEAT] (2..5). */
    val vibrationRepeatCount: Int = 2,
    // Event-specific vibration (UX round 3). [vibrationCommon] is null in
    // settings saved before this schema; [normalized] derives it from the
    // legacy [vibrationPattern]/[vibrationRepeatCount] fields. A null
    // per-event spec means "inherit the common spec".
    val vibrationEnabled: Boolean = true,
    val vibrationCommon: VibrationSpec? = null,
    val vibrationTargetApproach: VibrationSpec? = null,
    val vibrationRedNew: VibrationSpec? = null,
    val vibrationYellowNew: VibrationSpec? = null,
    val vibrationTodayNew: VibrationSpec? = null,
    val vibrationNearestChange: VibrationSpec? = null,
    val vibrationReNotify: VibrationSpec? = null,
    val stationPinColorMode: StationPinColorMode = StationPinColorMode.EKIMEMO_ATTR,
    val stationPinAttrAccessOutlineEnabled: Boolean = true,
    val voronoiAccessedFillEnabled: Boolean = false,
    val voronoiAccessedFillColorHex: String = "#43A047",
    /** Legacy float opacity; superseded by [voronoiAccessedFillOpacityPercent] (old value is reset). */
    val voronoiAccessedFillOpacity: Float = 0.18f,
    /** Accessed-area fill opacity percent (0..100, UX round 4). */
    val voronoiAccessedFillOpacityPercent: Int = 30,
    /** Dual Voronoi boundary display: game-spec and/or real-distance lines. */
    val voronoiShowGameSpec: Boolean = true,
    val voronoiShowRealDistance: Boolean = false,
    val voronoiGameColorHex: String = "#1E88E5",
    val voronoiRealColorHex: String = "#607D8B",
    val fullscreenAutoInMultiWindow: Boolean = true,
    val zoomButtonsVisible: Boolean = true,
    /** When true, track-log min interval follows [minIntervalMs]. */
    val trackLogSyncIntervalWithLocation: Boolean = false,
    // Reminder seconds (UX round 4). Null in settings saved before this
    // schema: [normalized] derives them from the legacy minute fields and
    // mirrors back (rounded minutes) for downgrade compatibility.
    val reNotifyFixedSeconds: Int? = null,
    val reNotifyRandomMinSeconds: Int? = null,
    val reNotifyRandomMaxSeconds: Int? = null,
    /** Keep the reminder timer running (and firing) while paused. */
    val reNotifyDuringPause: Boolean = false,
    // Paused movement check (UX round 4): periodic one-shot fixes while
    // paused. Position stays in memory only, never persisted/sent.
    val pauseMovementCheckEnabled: Boolean = false,
    /** True: check interval follows the reminder interval. */
    val pauseMovementCheckSyncWithReminder: Boolean = true,
    val pauseMovementCheckIntervalSeconds: Int = 300,
    val pauseMovementThresholdMeters: Int = 100,
    /** True: auto-resume on detection; false: only prompt via notification. */
    val pauseMovementAutoResume: Boolean = false,
    // Layout & appearance (UX round 4)
    /** Top status bar background "#RRGGBB"; null = theme default surface. */
    val topBarBackgroundColorHex: String? = null,
    /** Top bar background opacity percent (0..100); text stays opaque. */
    val topBarOpacityPercent: Int = 96,
    /** Bottom navigation bar height in dp (custom range 36..80). */
    val navigationBarHeightDp: Int = 48,
    val navigationBarShowLabels: Boolean = false,
    /** FLAG_KEEP_SCREEN_ON while tracking (Running only). */
    val keepScreenOnWhileTracking: Boolean = false,
    // Privilege (used only in privileged variants)
    val privilegeBackend: PrivilegeBackend = PrivilegeBackend.AUTO,
    val autoStartOnBoot: Boolean = false,
    val lmkdProtectionEnabled: Boolean = false,
    val realtimeForegroundMonitor: Boolean = false,
    val wifiScanThrottleDisabled: Boolean = false,
    val stationaryThrottleDisabled: Boolean = false,
    // Self-updater (used only in direct variants)
    val autoCheckAppUpdates: Boolean = true,
    val dismissedUpdateVersionCode: Int = 0,
) {
    /**
     * Migrates legacy vibration fields to the event-specific schema and
     * mirrors the common spec back into the legacy fields (downgrade
     * compatibility). Apply at DataStore decode and backup restore.
     * Idempotent: once [vibrationCommon] is set, null event specs keep
     * meaning "inherit common".
     */
    fun normalized(): AppSettings {
        val legacyDerived = vibrationCommon == null
        val common = (vibrationCommon ?: when (vibrationPattern) {
            VibrationPattern.REPEAT ->
                VibrationSpec(VibrationPattern.SHORT, vibrationRepeatCount.coerceIn(1, 5))
            else -> VibrationSpec(vibrationPattern, 1)
        }).sanitized()
        // Reminder seconds migration: derive from legacy minutes when
        // absent, otherwise mirror rounded minutes back for downgrade.
        val fixedSeconds = (reNotifyFixedSeconds ?: reNotifyFixedMinutes * 60)
            .coerceIn(1, 120 * 60)
        var randomMinSeconds = (reNotifyRandomMinSeconds ?: reNotifyRandomMinMinutes * 60)
            .coerceIn(1, 120 * 60 - 1)
        var randomMaxSeconds = (reNotifyRandomMaxSeconds ?: reNotifyRandomMaxMinutes * 60)
            .coerceIn(randomMinSeconds + 1, 120 * 60)
        if (randomMaxSeconds <= randomMinSeconds) {
            randomMinSeconds = (randomMaxSeconds - 1).coerceAtLeast(1)
        }
        return copy(
            reNotifyFixedSeconds = fixedSeconds,
            reNotifyRandomMinSeconds = randomMinSeconds,
            reNotifyRandomMaxSeconds = randomMaxSeconds,
            reNotifyFixedMinutes = ((fixedSeconds + 30) / 60).coerceIn(1, 120),
            reNotifyRandomMinMinutes = ((randomMinSeconds + 30) / 60).coerceIn(1, 119),
            reNotifyRandomMaxMinutes = ((randomMaxSeconds + 30) / 60)
                .coerceIn(((randomMinSeconds + 30) / 60).coerceIn(1, 119) + 1, 120),
            voronoiAccessedFillOpacityPercent =
                voronoiAccessedFillOpacityPercent.coerceIn(0, 100),
            // Mirror percent into the legacy float for downgrade readers.
            voronoiAccessedFillOpacity = voronoiAccessedFillOpacityPercent
                .coerceIn(0, 100) / 100f,
            topBarOpacityPercent = topBarOpacityPercent.coerceIn(0, 100),
            navigationBarHeightDp = navigationBarHeightDp.coerceIn(36, 80),
            pauseMovementCheckIntervalSeconds =
                pauseMovementCheckIntervalSeconds.coerceIn(1, 120 * 60),
            pauseMovementThresholdMeters = pauseMovementThresholdMeters.coerceIn(10, 5_000),
            vibrationCommon = common,
            vibrationTargetApproach = vibrationTargetApproach?.sanitized()
                ?: if (legacyDerived) VibrationSpec.TARGET_APPROACH_DEFAULT.sanitized() else null,
            vibrationRedNew = vibrationRedNew?.sanitized()
                ?: if (legacyDerived) VibrationSpec.RED_NEW_DEFAULT.sanitized() else null,
            vibrationYellowNew = vibrationYellowNew?.sanitized()
                ?: if (legacyDerived) VibrationSpec.YELLOW_NEW_DEFAULT.sanitized() else null,
            vibrationTodayNew = vibrationTodayNew?.sanitized(),
            vibrationNearestChange = vibrationNearestChange?.sanitized(),
            vibrationReNotify = vibrationReNotify?.sanitized()
                ?: if (legacyDerived) VibrationSpec.RE_NOTIFY_DEFAULT.sanitized() else null,
            // Mirror for downgrade: REPEAT is never written back.
            vibrationPattern = common.pattern,
            vibrationRepeatCount = common.repeatCount,
            bannerBackgroundAlphaPercent = bannerBackgroundAlphaPercent.coerceIn(20, 100),
            bannerWidthPercent = bannerWidthPercent.coerceIn(50, 100),
        )
    }

    /** Common spec, deriving from legacy fields if not yet normalized. */
    fun resolvedVibrationCommon(): VibrationSpec =
        normalized().vibrationCommon ?: VibrationSpec.COMMON_DEFAULT

    /** Reminder fixed interval in seconds (migrated/clamped). */
    fun reNotifyFixedSecondsResolved(): Int = normalized().reNotifyFixedSeconds ?: 300

    /** Reminder random range in seconds (migrated/clamped, min < max). */
    fun reNotifyRandomSecondsResolved(): IntRange {
        val n = normalized()
        return (n.reNotifyRandomMinSeconds ?: 180)..(n.reNotifyRandomMaxSeconds ?: 480)
    }

    /** Effective spec for [event] (event override or inherited common). */
    fun vibrationSpecFor(event: VibrationEvent): VibrationSpec {
        val n = normalized()
        val override = when (event) {
            VibrationEvent.TARGET_APPROACH -> n.vibrationTargetApproach
            VibrationEvent.RED_NEW -> n.vibrationRedNew
            VibrationEvent.YELLOW_NEW -> n.vibrationYellowNew
            VibrationEvent.TODAY_NEW -> n.vibrationTodayNew
            VibrationEvent.NEAREST_CHANGE -> n.vibrationNearestChange
            VibrationEvent.RE_NOTIFY -> n.vibrationReNotify
        }
        return override ?: n.resolvedVibrationCommon()
    }

    companion object {
        const val MIN_INTERVAL_FLOOR_MS = 200L
        const val MIN_INTERVAL_CEIL_MS = 300_000L
        const val DEFAULT_LIGHT_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
        const val DEFAULT_DARK_STYLE_URL = "https://tiles.openfreemap.org/styles/fiord"
        const val LEGACY_BUGGY_DARK_STYLE_URL = "https://tiles.openfreemap.org/styles/positron"
        const val DEFAULT_LINE_COLOR_LIGHT = "#546E7A"
        const val DEFAULT_LINE_COLOR_DARK = "#90A4AE"
        const val MIN_CIRCLE_INTERVAL_METERS = 100
        const val MAX_CIRCLE_INTERVAL_METERS = 10_000
        const val MIN_CIRCLE_COUNT = 1
        const val MAX_CIRCLE_COUNT = 10
    }
}

/**
 * Device-local transient UI & DB maintenance state.
 * MUST NOT be included in JSON backups.
 */
data class DeviceLocalState(
    val miniHudAnchorEdge: HudAnchorEdge = HudAnchorEdge.END,
    val miniHudPosXRatio: Float = 1.0f,
    val miniHudPosYRatio: Float = 0.25f,
    val miniHudCollapsed: Boolean = false,
    val pendingVacuumDeletedTrackCount: Int = 0,
    val lastTrackVacuumAtMs: Long = 0L,
    // Station DB update check cache: ETag of latest_info*.json paired with
    // the version tag it was observed for. Only meaningful together; the
    // ETag must be stored after that version was actually built/installed.
    val stationDbMainEtag: String? = null,
    val stationDbMainEtagVersionTag: String? = null,
    val stationDbExtraEtag: String? = null,
    val stationDbExtraEtagVersionTag: String? = null,
)

/**
 * Pure banner background/text color decision, shared by the settings
 * preview (core:ui) and the overlay banner (feature:tracking), which
 * cannot depend on each other. Colors are 0xAARRGGBB in a [Long].
 */
object BannerColorPolicy {
    const val TEXT_ON_DARK_ARGB: Long = 0xFFFFFFFFL
    const val TEXT_ON_LIGHT_ARGB: Long = 0xFF000000L

    /**
     * Picks white or black text for [backgroundArgb], whichever has the
     * higher WCAG contrast ratio against the background.
     */
    fun textColorArgbForBackground(backgroundArgb: Long): Long {
        val luminance = relativeLuminance(backgroundArgb)
        val contrastWithWhite = 1.05 / (luminance + 0.05)
        val contrastWithBlack = (luminance + 0.05) / 0.05
        return if (contrastWithWhite >= contrastWithBlack) {
            TEXT_ON_DARK_ARGB
        } else {
            TEXT_ON_LIGHT_ARGB
        }
    }

    /** WCAG relative luminance (0.0 black .. 1.0 white); alpha ignored. */
    fun relativeLuminance(argb: Long): Double {
        fun linear(channel: Long): Double {
            val srgb = channel / 255.0
            return if (srgb <= 0.03928) {
                srgb / 12.92
            } else {
                Math.pow((srgb + 0.055) / 1.055, 2.4)
            }
        }
        val r = linear((argb shr 16) and 0xFF)
        val g = linear((argb shr 8) and 0xFF)
        val b = linear(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}
