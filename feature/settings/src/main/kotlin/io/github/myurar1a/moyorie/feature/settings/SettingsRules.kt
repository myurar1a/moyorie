package io.github.myurar1a.moyorie.feature.settings

import io.github.myurar1a.moyorie.core.model.AppSettings

data class AdvancedSettingsAvailability(
    val archivedEnabled: Boolean,
    val archivedStatusText: String,
    val extraDisplayEnabled: Boolean,
)

/**
 * Pure rule helper for the 3 mandatory "高度な設定" toggles & conditional UI notes.
 */
object SettingsRules {
    const val TITLE_SHOW_ARCHIVED = "駅メモの登録駅から削除された駅を地図に表示"
    const val DESC_SHOW_ARCHIVED =
        "データ更新で駅メモの登録駅から削除された過去アクセス駅をグレーピンで参考表示します（判定・ボロノイ・通知・達成率の対象外）。"

    const val TITLE_INCLUDE_EXTRA = "拡張廃駅データ（extra）を取り込む"
    const val DESC_INCLUDE_EXTRA =
        "有志DBの out/extra/（Wikipedia由来の駅メモ未登録の廃駅・廃線）を追加ダウンロードします。データサイズが増えるため通常はOFFを推奨します。"

    const val TITLE_SHOW_EXTRA_CLOSED = "駅メモ未登録の廃駅・廃線を地図に表示"
    const val DESC_SHOW_EXTRA_CLOSED =
        "拡張データに含まれる、駅メモではアクセスできない廃駅・廃線をグレー破線風で参考表示します（判定・ボロノイ・通知・達成率の対象外）。"

    const val NOTE_SUB_SECOND_INTERVAL =
        "※多くのスマートフォンは内蔵GPSの仕様上、1秒（1Hz）が実測の上限となります（外付け高レートGNSS等向け）"

    const val NOTE_GEODESIC_VORONOI =
        "※精密計算モード時は、平面投影ベースのボロノイ境界付近で微小な差が生じる場合があります"

    fun evaluateAdvanced(
        settings: AppSettings,
        archivedAccessedCount: Int,
        extraStationCount: Int,
    ): AdvancedSettingsAvailability {
        val archivedEnabled = archivedAccessedCount > 0
        val archivedStatus = if (archivedEnabled) {
            "該当する過去アクセス駅: ${archivedAccessedCount}件"
        } else {
            "現在該当する駅はありません"
        }
        val extraDisplayEnabled = settings.includeExtraDataset && extraStationCount > 0
        return AdvancedSettingsAvailability(
            archivedEnabled = archivedEnabled,
            archivedStatusText = archivedStatus,
            extraDisplayEnabled = extraDisplayEnabled,
        )
    }

    fun shouldShowSubSecondNote(minIntervalMs: Long): Boolean = minIntervalMs < 1_000L

    /**
     * Validates a custom MapLibre style URL before it is persisted. Only
     * https URLs with a host are accepted: the style document and the tiles
     * it references disclose the viewed area to that host, so plain http
     * (and half-typed URLs) must never reach the map. Returns an error
     * message, or null when valid.
     */
    fun validateStyleUrl(raw: String): String? {
        val url = raw.trim()
        if (url.isEmpty()) return "URLを入力してください"
        if (url.any { it.isWhitespace() }) return "URLに空白を含めることはできません"
        if (!url.startsWith("https://", ignoreCase = true)) return "https:// で始まるURLのみ使用できます"
        val host = url.substring("https://".length).substringBefore('/').substringBefore('?')
        if (host.isEmpty() || !host.contains('.')) return "ホスト名を含むURLを入力してください"
        return null
    }

    // Slider ranges for settings that previously had no UI. Values are
    // clamped here so a restored backup with out-of-range values cannot
    // push a slider outside its range.
    fun clampMinDistanceMeters(v: Float): Float = v.coerceIn(0f, 100f)
    fun clampAutoFillMaxAccuracyMeters(v: Float): Float = v.coerceIn(10f, 1_000f)
    fun clampTrackLogMinIntervalMs(v: Long): Long = v.coerceIn(1_000L, 60_000L)
    fun clampTrackLogMinDistanceMeters(v: Float): Float = v.coerceIn(0f, 200f)
    fun clampTrackLogAccuracyFilterMeters(v: Float): Float = v.coerceIn(10f, 500f)
    fun clampTrackRetentionDays(v: Int): Int = v.coerceIn(1, 365)
    fun clampTrackMaxSizeMb(v: Int): Int = v.coerceIn(5, 500)
    fun clampNearbyRadiusKm(v: Double): Double = v.coerceIn(0.5, 50.0)
    fun clampDefaultTargetRadiusMeters(v: Int): Int = v.coerceIn(50, 2_000)
    fun clampTtsSpeechRate(v: Float): Float = v.coerceIn(0.5f, 2.0f)
    fun clampBannerDurationSec(v: Int): Int = v.coerceIn(1, 15)
    fun clampVibrationRepeatCount(v: Int): Int = v.coerceIn(2, 5)

    /**
     * Validates the random re-notification interval bounds. Returns an
     * error message when the pair must not be saved, or null when valid.
     * Bounds are minutes in 1..120 and the lower bound must be strictly
     * below the upper bound.
     */
    fun validateReNotifyRandomRange(minMinutes: Int, maxMinutes: Int): String? =
        validateReNotifyRandomRangeSeconds(minMinutes * 60, maxMinutes * 60)

    /** Seconds version (UX round 4): bounds are 1s..120min, min < max. */
    fun validateReNotifyRandomRangeSeconds(minSeconds: Int, maxSeconds: Int): String? = when {
        minSeconds !in 1..7200 || maxSeconds !in 1..7200 ->
            "リマインダ通知の間隔は1秒〜120分で設定してください"
        minSeconds >= maxSeconds ->
            "下限は上限より小さい値にしてください" +
                "（現在: 下限${SettingsDescriptions.formatSeconds(minSeconds)} / " +
                "上限${SettingsDescriptions.formatSeconds(maxSeconds)}）"
        else -> null
    }

    fun buildLicenseCreditsText(includesExtra: Boolean): String = buildString {
        appendLine("ライセンス: CC BY-SA 4.0（クリエイティブ・コモンズ 表示 - 継承 4.0 国際）")
        appendLine("データ元: Seo-4d696b75/station_database")
        appendLine("出典: 駅データ.jp / 【駅メモ！】駅の思い出 / 国土数値情報ダウンロードサービス（鉄道ポリライン）")
        if (includesExtra) {
            appendLine("拡張データ出典: wikipedia - 日本の廃止鉄道路線")
        }
        appendLine("アイコン: Material Symbols（Google, Apache License 2.0）を改変して使用")
        appendLine("免責: 正確性・最新性の保証なし。生命・安全に関わる用途への適用を禁止します。")
        append("プライバシー: 位置情報・移動ログ・アクセス記録・設定はすべて端末内のみで処理され、外部サーバーへ送信されません。")
    }
}
