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

    fun buildLicenseCreditsText(includesExtra: Boolean): String = buildString {
        appendLine("ライセンス: CC BY-SA 4.0（クリエイティブ・コモンズ 表示 - 継承 4.0 国際）")
        appendLine("データ元: Seo-4d696b75/station_database")
        appendLine("出典: 駅データ.jp / 【駅メモ！】駅の思い出 / 国土数値情報ダウンロードサービス（鉄道ポリライン）")
        if (includesExtra) {
            appendLine("拡張データ出典: wikipedia - 日本の廃止鉄道路線")
        }
        appendLine("免責: 正確性・最新性の保証なし。生命・安全に関わる用途への適用を禁止します。")
        append("プライバシー: 位置情報・移動ログ・アクセス記録・設定はすべて端末内のみで処理され、外部サーバーへ送信されません。")
    }
}
