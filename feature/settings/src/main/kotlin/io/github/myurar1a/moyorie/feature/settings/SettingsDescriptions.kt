package io.github.myurar1a.moyorie.feature.settings

import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.ReNotifyMode
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
import io.github.myurar1a.moyorie.core.model.VibrationPattern
import io.github.myurar1a.moyorie.core.ui.SettingsValueFormat

/**
 * Every settings description text and category summary in one place, so
 * wording can be tuned later without touching the screen layout.
 */
object SettingsDescriptions {

    // 1. Location & auto-record
    const val MIN_INTERVAL =
        "位置情報を取得する間隔です。短いほど最寄駅の変化に早く気づけますが、電池消費が増えます。"
    const val MIN_DISTANCE =
        "前回位置からこの距離以上動いたときだけ新しい位置として扱います。0mでは距離による間引きをしません。"
    const val AUTO_FILL =
        "最寄駅のエリアに入ったときに、その駅を自動でアクセス記録します。"
    const val AUTO_FILL_WARP =
        "電車の高速移動などで位置が大きく跳んだ場合も、その間の駅を記録します。"
    const val AUTO_FILL_MAX_ACCURACY =
        "測位誤差がこの値より大きい位置では自動記録しません。誤記録を防ぎます。"

    // 2. Track log
    const val TRACK_LOG =
        "移動した軌跡（GPSログ）を端末内に保存し、記録タブで振り返れるようにします。外部には送信されません。"
    const val TRACK_LOG_SYNC_INTERVAL =
        "移動記録の最小間隔を測位間隔と同じにします。測位間隔を変えると移動記録にも反映されます。"
    const val TRACK_LOG_MIN_INTERVAL =
        "軌跡の点を保存する最小の時間間隔です。"
    const val TRACK_LOG_MIN_DISTANCE =
        "前回の保存点からこの距離以上動いたときだけ新しい点を保存します。"
    const val TRACK_LOG_ACCURACY_FILTER =
        "測位誤差がこの値より大きい点は保存しません。"
    const val TRACK_RETENTION =
        "この日数より古い移動記録を自動で削除します。無制限にすると削除しません。"
    const val TRACK_MAX_SIZE =
        "移動記録の保存サイズ上限です。超えた分は古いものから削除されます。"

    // 3. Nearby & calculation
    const val DISTANCE_MODE =
        "最寄駅の判定方法です。駅メモ仕様は経緯度そのままで最寄駅を判定します（駅メモ本体と同じ）。距離の表示と半径設定は実距離のままです。精密計算は楕円体モデルによる実距離で判定します。"
    const val NEARBY_LIMIT_TYPE =
        "周辺駅リストに表示する駅の絞り込み方法です。"
    const val NEARBY_COUNT =
        "周辺駅として表示する最大件数です。"
    const val NEARBY_RADIUS =
        "現在地からこの半径以内の駅だけを周辺駅として表示します。"

    // 4. Map & display
    const val MAP_ENGINE =
        "地図の表示エンジンです。MapLibreはオフライン寄り、Google MapsはGoogleの地図を使います。"
    const val THEME_MODE =
        "アプリ全体の明るさです。地図の明るさは「地図テーマ」で別に設定できます。"
    const val MAP_THEME_MODE =
        "地図だけの明るさです。「アプリテーマに合わせる」ではアプリテーマに連動し、ライト／ダークでは地図スタイル・JR線の色・Google Mapsの配色を固定します。"
    const val KEEP_SCREEN_ON =
        "測位中（アプリ表示中・全タブ）だけ画面を消灯させません。一時停止・停止で解除されます。追加の権限は不要です。"
    const val TOP_BAR =
        "探索タブ上部バー（フルスクリーンの細バー含む）の背景色と不透明度です。文字色は読みやすい方を自動で選び、不透明度50%未満では文字の影とアイコンの下地で読みやすさを補います。"
    const val NAV_BAR_HEIGHT =
        "下部ナビゲーションバーの高さです。マルチウィンドウ（分割）表示のときだけ一段低くなります。"
    const val NAV_BAR_LABELS =
        "ナビゲーションバーに「探索／記録／設定」のラベルを表示します。"
    const val STYLE_URL =
        "MapLibreで使う地図スタイルのURLです。変更すると、そのホストへ表示範囲に対応するタイル要求が送信されます。"
    const val STATION_PIN_COLOR =
        "駅アイコンの色の付け方です。駅メモ属性モードではeco/heat/coolの色で表示し、アクセス済みは中心の白丸で示します。"
    const val SHOW_LINES =
        "地図上に鉄道路線の線を表示します。"
    const val SHOW_VORONOI =
        "各駅の担当エリア（ボロノイ境界）を地図上に表示します。駅メモ仕様は駅メモ本体の判定エリアです。"
    const val VORONOI_DUAL =
        "実距離のボロノイ境界は、楕円体モデルによる実距離で最も近い駅のエリアです。駅メモ仕様と重ねて表示でき、色はそれぞれ変更できます。"
    const val VORONOI_ACCESSED_FILL =
        "アクセス済み駅の担当エリアを指定色で塗ります。達成状況が一目で分かります。"
    const val DISTANCE_CIRCLES =
        "現在地を中心とした同心円を表示し、距離の目安にします。"
    const val DISTANCE_CIRCLE_INTERVAL =
        "同心円1つ分の半径の間隔です。"
    const val DISTANCE_CIRCLE_COUNT =
        "表示する同心円の個数です。"
    const val FULLSCREEN_AUTO =
        "分割画面やポップアップ表示になったとき、自動でフルスクリーン表示に切り替えます。"
    const val ZOOM_BUTTONS =
        "地図右下に拡大・縮小ボタンを表示します。ピンチ操作でも拡大縮小できます。"

    // 5. Notifications & suppression
    const val RENOTIFY_COOLDOWN =
        "同じ駅を短時間に何度も通知しないための間隔です。「常に」は毎回通知します。リマインダ通知の間隔とは独立した設定で、連動しません。"
    const val RENOTIFY =
        "同じ駅が最寄りのまま一定時間が過ぎたら、もう一度通知します。駅メモで同じ駅に留まる間の再アクセスの目安になります。"
    const val RENOTIFY_FIXED =
        "最寄駅になってからこの時間が過ぎるごとにリマインダ通知します。カスタムは総秒数で1秒刻みです。"
    const val RENOTIFY_RANDOM =
        "リマインダ通知までの時間は、下限〜上限の間で毎回ランダムに決まります。"
    const val RENOTIFY_BANNER_TTS =
        "リマインダ通知のときに、通知だけでなくバナー表示と音声読み上げも行います。"
    const val RENOTIFY_DURING_PAUSE =
        "一時停止中もリマインダ通知の残り時間を進め、時間になったら通知します（位置は更新されません）。バナーと読み上げは一時停止中は出ません。"
    const val PAUSE_MOVEMENT_CHECK =
        "一時停止中に定期的に単発測位し、移動していたら知らせます。位置は端末のメモリ内でのみ使い、保存・送信しません。"
    const val PAUSE_MOVEMENT_SYNC =
        "移動確認の間隔をリマインダ通知の間隔と同期します。OFFでは個別に間隔を設定できます。"
    const val PAUSE_MOVEMENT_INTERVAL =
        "一時停止中の移動確認を行う間隔です。"
    const val PAUSE_MOVEMENT_THRESHOLD =
        "一時停止した位置からこの距離を超えて移動したら検知します（測位精度の分を差し引いて判定します）。"
    const val PAUSE_MOVEMENT_AUTO_RESUME =
        "移動を検知したら自動で測位を再開します。OFFでは通知で再開を促すだけです。自動再開でも、一時停止中に通過した経由駅は記録されません。"
    const val DISTINCT_ACCESS_SOUND =
        "アクセス済み駅と未アクセス駅で通知音を変えます。"
    const val DEFAULT_TARGET_RADIUS =
        "指定駅に近づいたことを知らせる既定の距離です。"
    const val VIBRATION =
        "指定駅接近・赤新・黄新・今日新・最寄駅変更・リマインダ通知のときに振動で知らせます。イベントごとにパターンを設定でき、対象アプリ起動中の抑止設定に従います。"

    // 6. TTS
    const val TTS =
        "最寄駅の変化などを音声で読み上げます。"
    const val TTS_TARGET_FILTER =
        "読み上げる駅の対象を絞り込みます。"
    const val TTS_ALWAYS_TARGET =
        "対象の絞り込みに関わらず、指定駅接近は常に読み上げます。"
    const val TTS_PREFER_KANA =
        "駅名の読み仮名を使って読み上げ、誤読を減らします。"
    const val TTS_SPEECH_RATE =
        "読み上げの速さです。"

    // 7. Overlay
    const val OVERLAY_PERMISSION =
        "他アプリの上にバナーやミニHUDを表示するための権限です。未許可でも通常通知は使えます（バナーのみ使用不可）。"
    const val BANNER_OVERLAY =
        "最寄駅の変化を画面上部のバナーで知らせます。"
    const val BANNER_DURATION =
        "バナーを表示し続ける時間です。"
    const val BANNER_DETAIL =
        "表示時間・背景色・不透明度・幅を設定します。"
    const val BANNER_ALPHA =
        "バナー背景の不透明度です。文字は透けません。"
    const val BANNER_WIDTH =
        "バナーの幅を画面幅に対する割合で設定します。"
    const val BANNER_BACKGROUND =
        "バナーの背景色です。未設定ではテーマの既定色を使い、色を指定すると文字色は白・黒から読みやすい方を自動で選びます。"
    const val MINI_HUD =
        "小さな常駐ウィンドウで最寄駅を常に表示します。今後のアップデートで対応予定です。"
    const val MINI_HUD_ALPHA =
        "ミニHUDの不透明度です。低いほど透けて見えます。"
    const val MINI_HUD_TAP_ACTION =
        "ミニHUDをタップしたときの動作です。"
    const val SUPPRESS_FOREGROUND =
        "登録したアプリ（駅メモなど）が前面にある間、通知音・バイブレーション・読み上げを抑止します。バナーと自動記録は継続します。"
    const val SUPPRESS_PACKAGES =
        "抑止の対象にするアプリのパッケージ名を登録します。"

    // 8. Station data
    const val STATION_DB_UPDATE =
        "有志DBから最新の駅データを取得して更新します。通信先はGitHubです。"

    // Category summaries (shown in accordion headers).
    fun summaryLocation(s: AppSettings): String =
        "${SettingsValueFormat.formatIntervalMs(s.minIntervalMs)}／自動記録${onOff(s.autoFillEnabled)}"

    fun summaryTrackLog(s: AppSettings): String =
        if (s.trackLogEnabled) {
            val interval = if (s.trackLogSyncIntervalWithLocation) {
                "測位間隔と同一"
            } else {
                SettingsValueFormat.formatIntervalMs(s.trackLogMinIntervalMs)
            }
            "ON／$interval"
        } else {
            "OFF"
        }

    fun summaryNearby(s: AppSettings): String =
        "${s.nearbyStationCount}駅／${trimNumber(s.nearbyRadiusKm)}km"

    fun summaryMap(s: AppSettings): String {
        val pin = when (s.stationPinColorMode) {
            StationPinColorMode.ACCESS_STATE -> "アクセス状態色"
            StationPinColorMode.EKIMEMO_ATTR -> "駅メモ属性色"
        }
        return "$pin／塗り${onOff(s.voronoiAccessedFillEnabled)}"
    }

    fun summaryNotifications(s: AppSettings): String {
        val renotify = when (s.reNotifyMode) {
            ReNotifyMode.OFF -> "リマインダOFF"
            ReNotifyMode.FIXED -> "リマインダ${formatSeconds(s.reNotifyFixedSecondsResolved())}"
            ReNotifyMode.RANDOM -> {
                val range = s.reNotifyRandomSecondsResolved()
                "リマインダ${formatSeconds(range.first)}〜${formatSeconds(range.last)}"
            }
        }
        val vibration = if (s.vibrationEnabled) {
            "バイブ${VibrationSpecText.summary(s.resolvedVibrationCommon())}"
        } else {
            "バイブOFF"
        }
        return "$renotify／$vibration／抑止${onOff(s.suppressWhenTargetAppForeground)}"
    }

    fun summaryLayout(s: AppSettings): String =
        "ナビ${s.navigationBarHeightDp}dp／上部バー${s.topBarOpacityPercent}%"

    /** "5分20秒" / "45秒" / "2分" style for reminder intervals. */
    fun formatSeconds(totalSeconds: Int): String {
        val sec = totalSeconds.coerceAtLeast(0)
        return when {
            sec < 60 -> "${sec}秒"
            sec % 60 == 0 -> "${sec / 60}分"
            else -> "${sec / 60}分${sec % 60}秒"
        }
    }

    fun summaryTts(s: AppSettings): String =
        if (s.ttsEnabled) "ON／${"%.1f".format(s.ttsSpeechRate)}倍" else "OFF"

    fun summaryOverlay(s: AppSettings): String =
        "バナー${onOff(s.bannerOverlayEnabled)}"

    fun summaryStationData(versionTag: String?): String = versionTag ?: "読み込み中"

    fun vibrationLabel(pattern: VibrationPattern, repeatCount: Int = 2): String =
        VibrationSpecText.patternName(pattern)


    private fun onOff(value: Boolean): String = if (value) "ON" else "OFF"

    private fun trimNumber(value: Double): String =
        if (value == value.toInt().toDouble()) value.toInt().toString() else "%.1f".format(value)
}
