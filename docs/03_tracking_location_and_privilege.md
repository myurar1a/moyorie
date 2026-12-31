# 03. 測位・FGSライフサイクル・Android 17対応・特権基盤設計（確定版）

## 1. `LocationSource` 抽象化（`play` / `foss` 差し替え）
- **インターフェース（`:core:location`）**：`observeLocations(config: LocationStreamConfig): Flow<LocationFix>`, `getLastKnownLocation()`, `inspectAvailability()`。
- **更新間隔・ジッター仕様**：
  - `minIntervalMs` デフォルト `3000L` ms（UI刻み1/2/3/4/5/10/15/30/60秒＋カスタム）、最小距離 `minDistanceMeters` デフォルト `0f` m（UI刻み0/5/10/15/20/30/40/50/75/100m＋カスタム）。最小移動距離と最大測位誤差（刻み50/100/200/500/1000m、既定100m）は設定UIの「測位のしきい値」グループに独立スライダー2本で置き、ワープ記録ON時は最大測位誤差をグレーアウトする。
  - UIからは **1秒未満（0.2秒 / 0.5秒等）も設定可** とし、**`< 1000L` 指定時のみUI上に「※多くのスマートフォンは内蔵GPSの仕様上、1秒（1Hz）が実測の上限となります（外付け高レートGNSS等向け）」と注記表示**する。
  - OS要求の `minUpdateIntervalMillis` は `(minIntervalMs / 2).coerceAtLeast(100L)`。
- **`AospLocationSource`（`foss` 標準）**：API 31+ 標準 `LocationManager.FUSED_PROVIDER` を優先。未サポート端末では `GPS_PROVIDER` + `NETWORK_PROVIDER` を調停統合。
- **`PlayFusedLocationSource`（`play` 専用）**：`FusedLocationProviderClient`（`PRIORITY_HIGH_ACCURACY`）。GMS無効環境では `AospLocationSource` へフォールバック。

## 2. `TrackingForegroundService` 状態マシン＆ライフサイクル
- **マニフェスト宣言＆FGSタイプ方針**：
  - **基本方針**：Google Play 審査リスク回避（`mediaPlayback` 過剰宣言防止）および Android 15+ `BOOT_COMPLETED` 制限回避のため、Android 17 実機で **`location` 単独の FGS（WIU保持時）で TTS が正常再生できるか事前検証し、問題なければ `android:foregroundServiceType="location"` 単独** とする。
  - **フォールバック方針（OEM/OS検証で `mediaPlayback` 併記が必須と判明した場合のみ）**：
    - マニフェスト宣言を `location|mediaPlayback` とし、`ServiceCompat.startForeground()` へ渡すフラグを `StartTrigger` で動的切替する。
    - 通常起動（`USER_ACTIVITY` / `QUICK_TILE`）：`FOREGROUND_SERVICE_TYPE_LOCATION or FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`。
    - **`BOOT_COMPLETED` 起動**：Android 15+ の全面禁止クラッシュ回避のため **`FOREGROUND_SERVICE_TYPE_LOCATION` のみ** を渡し、`isAudioHardeningRestricted = true` とする。ユーザーが `MainActivity` を開いた際（`ACTION_REFRESH_FOREGROUND_CAPABILITY` 受信時）に `LOCATION or MEDIA_PLAYBACK` へ昇格させ、`isAudioHardeningRestricted = false` に解除する。
- **Single Source of Truth**：測位・最寄り駅判定・自動塗りつぶし・通知・オーバーレイ・TTSをServiceが一元管理し、UIは `StateFlow<TrackingState>`（`Stopped` / `Running` / `Paused`）を購読する。
- **ライフサイクル不変条件（第2回品質修正で確定）**：
  - 停止中への `PAUSE` / `STOP` / `REFRESH` / TTSテスト等はサービスを幽霊状態で残さず即終了する。TTSテストは停止中は測位を開始せず直接発話する。
  - `START_NOT_STICKY` とする。セッション状態（Paused・BOOT時音声制限）は永続化されていないため、sticky再起動で通常開始として復活させない。
  - 状態遷移ごとに世代番号を進め、処理中fixの通知・バナー・TTS・snapshot反映は現世代の場合のみコミットする。
  - 位置情報ストリームは正常終了しない契約とし、失敗は例外終了→エラー表示＋有界バックオフで再購読する（無言で `Running` のまま止まらない）。
- **一時停止（Pause）の振る舞い**：`stopForeground()` は呼ばず、`LocationSource` Flow購読のみ停止して常駐通知を「一時停止中（再開 / 終了ボタン付き）」へ更新する（WIU・前回駅記憶・クールダウン・接近ヒステリシス状態を維持）。
- **判定と記録のフィルタ分離**：最寄り駅判定・通知・自動塗りつぶしはデフォルトでGPSジャンプ（ワープ）を除外せず全採用。移動記録（`track_points`）は独立間引き・精度しきい値フィルタを適用。`trackLogSyncIntervalWithLocation` がONのときは、移動記録の最小間隔の実効値を測位間隔 `minIntervalMs` と同一化して記録判定に使う（OFF時は `trackLogMinIntervalMs`。最小距離・誤差フィルタはどちらのモードでも別設定のまま）。
- **指定駅接近アラート「進入エッジ発火」＆ヒステリシス**：
  - Serviceメモリ上に `ConcurrentHashMap<String, TargetStationAlertState>`（`isInside: Boolean`, `lastTriggeredAtMs: Long`）を保持（Stop時・対象駅削除・半径変更時に該当エントリリセット）。
  - **進入（発火）条件**：`alertEnabled == true` かつ `!isInside` かつ `distanceMeters <= effectiveRadiusMeters` かつ `now - lastTriggeredAtMs >= 60_000L`（`TARGET_ALERT_MIN_COOLDOWN_MS`）。発火時に `isInside = true`, `lastTriggeredAtMs = now`。
  - **離脱（再武装）条件**：`rearmRadiusMeters = max(effectiveRadiusMeters * 1.25f, effectiveRadiusMeters + 100f)` とし、`isInside && distanceMeters >= rearmRadiusMeters` で `isInside = false` へ戻す。
- **TTS読み上げ対象フィルタ判定**：
  - `ttsEnabled == false` または `isAudioHardeningRestricted == true` または他アプリ抑止中 → 読み上げない。
  - 指定駅接近アラート発火時：`ttsAlwaysReadTargetAlert == true` または `ttsTargetFilter == TARGET_ONLY` なら読み上げる。
  - 最寄り駅更新時（クールダウン外）：`ALL` → 読む / `UNACCESSED_ONLY` → 未アクセス時のみ読む / `TARGET_ONLY` → 読まない。
- **最寄駅のリマインダ通知タイマー（繰り返し）**：同一駅が最寄りの間、間隔ごとにリマインダ通知を繰り返す（1回限りではない）。モードは `reNotifyMode`（既定 `FIXED`）で、`FIXED` は `reNotifyFixedSeconds`（既定300秒、刻みに5分20秒=320秒を含む）固定、`RANDOM` は `reNotifyRandomMinSeconds`〜`reNotifyRandomMaxSeconds`（既定180〜480秒、320秒を含む）から**毎回の武装ごとに抽選**し直す。`OFF` で無効。間隔は秒単位（カスタムは総秒数・1秒刻み・下限1秒、上限120分）で、旧分値（`reNotifyFixedMinutes` 等）からは `normalized()` が自動移行し、ダウングレード互換のため丸めた分値を鏡写しする。コード識別子・JSONキーは改名前のまま。
  - 実装はFGS内コルーチン `delay` の単一pendingで、世代ゲート（`TrackingSessionGate`）と統合する。正確アラーム権限は使わない。永続化しないため、Stop／プロセスkillで破棄される。
  - 武装・破棄規則：駅変更で再武装（変更通知がクールダウン抑止された場合も武装する）。同一駅のfix継続ではリセットしない。Pauseで破棄し、Resume後の最初のfixで現在最寄駅に対して再武装する。設定変更は次回武装から適用するが、モードの `OFF` 化だけは即時破棄する。
  - 発火時は Running・世代一致・最寄り駅一致を再確認する。通知は既存チャネル・通知ID 1002を上書きし、タイトル「{駅名}（リマインダ通知・{赤新/黄新/今日新/済}）」、本文「{路線} / {最終fixの実距離}・最寄駅になってから約n分」。発火時にクールダウンへ記録し、直後のfix通知との二重発火を防ぐ。バナー/TTS連動は `reNotifyWithBannerAndTts`（既定OFF）に従い、TTSは既存フィルタを通す。他アプリ抑止中は既存方針どおり無音（`setSilent(true)`）で通知自体は出す。
  - 発火時にアクセス事実（`getActiveAccess` の first/last）で再分類する。月跨ぎ・日跨ぎ滞在では黄新/今日新として検知し、バイブもリマインダ通知ではなく黄新/今日新イベントで鳴らす（滞在・期間ごとに1回だけ消費し、以後の繰り返しはリマインダ通知に戻る）。クールダウン再発火時も同様に再分類する。
  - 既存のクールダウン（`reNotifyCooldownMinutes`、fix受信時に判定して抑止する別物）とは独立に併存する。設定UIではクールダウンをリマインダ通知詳細画面内に置くが、値はリマインダ通知間隔と連動させない。
- **バイブレーション（イベント別）**：イベントは優先順位順に `TARGET_APPROACH`（指定駅接近）> `RED_NEW`（赤新）> `YELLOW_NEW`（黄新）> `TODAY_NEW`（今日新）> `NEAREST_CHANGE`（最寄駅変更）> `RE_NOTIFY`（リマインダ通知タイマー＋クールダウン再発火）。各イベントの波形は `vibrationSpecFor(event)`（イベント別上書き、nullは共通 `vibrationCommon` を継承）で解決し、`VibrationWaveform.timings(spec)`（パターン×繰り返し回数1〜5×間隔×速度50〜200%、総時間6秒上限）で再生する。旧 `vibrationPattern`/`vibrationRepeatCount` は `AppSettings.normalized()` で移行する（`REPEAT`+n → `SHORT`×n。DataStoreデコード時とバックアップ復元時に適用し、冪等）。
  - **発火条件**：指定駅接近は進入エッジ発火時。赤新/黄新/今日新は**検知ベース**で、自動記録OFF・精度フィルタで記録しない場合も、記録前のアクセス事実（Asia/Tokyo、日時不明=0は「済」）で分類して検知・バッジ表示・バイブする（記録はしない）。最寄駅変更と新駅検知のバイブは駅単位クールダウン通知の成立に連動させる（最寄駅の往復フリップフロップで連打しないため。クールダウン抑止中は検知を消費せず、次回成立時に検知する）。同一駅滞在中の検知は滞在・期間（赤新=滞在ごと、黄新=月ごと、今日新=日ごと）で1回だけ消費し、繰り返しのリマインダ通知で赤新等を再生しない。手動記録では鳴らさない。
  - **同時発火と仲裁**：同一fixで複数イベントが重なったら最優先の1つだけ鳴らす。再生中波形の優先度と終了時刻を保持し、同等以下の優先度は破棄（キューイングしない）、高優先は割り込む。設定画面のテスト再生（`VibrationController.playTest(spec)`）はマスターOFF・抑止中でも鳴る明示プレビューで、最低優先度として記録されるため実イベントが割り込める。一時停止・停止で再生を打ち切る。
  - **マスター・抑止・DND**：`vibrationEnabled`（マスター）OFF時は全イベント鳴らさない。他アプリ抑止中は赤新含め全イベントを通知音・TTSとともに抑止する（バイパスしない）。通知チャネルではなく直接 `Vibrator`（`VibratorManager`）で鳴らし（通知権限なし・バナーのみ運用でも鳴る）、`VibrationAttributes.USAGE_NOTIFICATION` でDND・サイレントを迂回しない。権限は通常権限 `VIBRATE` を `feature/tracking` マニフェストへ宣言する（ランタイム要求なし、全フレーバー可）。
  - **バッジと距離表示**：最寄駅通知・リマインダ通知・指定駅接近通知・バナー（常駐通知も）には赤新/黄新/今日新/済バッジを併記し、距離は判定距離ではなく実距離（`NearbyStation.displayDistanceMeters`、指定駅は測地距離を別途計算）を表示する。新駅候補は自動記録直後でも未アクセス用チャネルで通知する。
  - **バナー表示設定**：背景不透明度（`bannerBackgroundAlphaPercent` 20〜100%、文字・バッジは不透明のまま）と幅（`bannerWidthPercent` 画面幅の50〜100%、中央寄せ）を適用し、駅名は最大2行＋省略。オーバーレイ権限未許可時にHeads-up通知へフォールバックしない（従来どおり）。
  - **ミニHUD**：当面無効。`MINI_HUD_AVAILABLE=false`（`feature/tracking` overlay）を表示条件に入れ、保存済み `miniHudEnabled=true` でも表示しない（設定値は保持し、設定UI側はグレーアウト）。
## 3. Android 17（API 37）対応・Quick Settings Tile・Doze対策
- **Quick Settings Tile（`TrackingTileService`）**：
  - `Running` / `Paused` 時は即 Pause / Resume トグル。
  - `Stopped` からの新規開始時は `ACCESS_FINE_LOCATION` ＋ `ACCESS_BACKGROUND_LOCATION` を必須チェック。未許可時は勝手に `MainActivity` を起動せず、権限設定誘導通知（`POST_NOTIFICATIONS` 未許可時はTileの `subtitle` / `showDialog()` 等で代替案内）を出して終了。
- **Background Audio Hardening 対策**：`BOOT_COMPLETED` 起動時は `isAudioHardeningRestricted = true` としてTTSを安全スキップし、`MainActivity` 前面復帰時に解除する。
- **Doze除外案内**：初回オンボーディングおよび設定画面で `PowerManager.isIgnoringBatteryOptimizations` を確認し誘導。

## 4. `privileged` 特権実行基盤（`:impl:privilege-privileged`）
`standard` フレーバーでは `NoOpPrivilegeExecutor` のみがリンクされ、Root/Shizuku関連コード・権限・コンポーネントは一切含まれない。

### 4.1 バックエンド構成と判定ルール
- 設定で **「自動（Root優先） / Rootのみ / Shizukuのみ / 使用しない」** を選択可能。
- **Root判定（Magisk / KernelSU / APatch 対応）**：`/system/bin/su` 等のファイル存在チェックは禁止し、`com.github.topjohnwu.libsu:core` の `Shell.getShell()` で実際に `id`（`uid=0`）を実行して判定（`SHIZUKU_ONLY` / `DISABLED` 時は呼ばない）。
- **Shizuku統合**：`Shizuku.bindUserService` + AIDL（`IShizukuShellService`）を使用し、許可された定数 Action ID のみ実行。

### 4.2 特権コマンド・Root限定機能・電源/例外ガード
| 機能 / アクション | 実行コマンド・手法 | Root | Shizuku | フォールバック・安全規則 |
| :--- | :--- | :---: | :---: | :--- |
| **BG・スタンバイ解除** | `cmd appops set <pkg> RUN_ANY_IN_BACKGROUND / RUN_IN_BACKGROUND allow`, `am set-standby-bucket <pkg> active` | ◎ | ○ | 失敗時はUIに項目別表示 |
| **特殊権限付与** | `cmd appops set <pkg> GET_USAGE_STATS / SYSTEM_ALERT_WINDOW allow` | ◎ | ○ | 各標準システム設定画面へ誘導 |
| **位置情報権限補助** | `pm grant <pkg> ACCESS_FINE_LOCATION / COARSE / BACKGROUND` | ◎ | ○ | 標準権限ダイアログ/設定へ誘導 |
| **Dozeホワイトリスト** | `dumpsys deviceidle whitelist +<pkg>` | ◎ | △ | 標準Doze除外ダイアログへ誘導 |
| **BG測位スロットル除外** | `location_background_throttle_package_whitelist` を読込し既存値を壊さず `<pkg>` 安全追記 | ◎ | △ | 既存値を上書き破壊しない |
| **Wi-Fiスキャン制限解除** | `settings put global wifi_scan_throttle_enabled 0`（任意独立トグル） | ◎ | △ | 開発者向けオプション案内 |
| **静止時スロットル解除** | `settings put global location_enable_stationary_throttle 0`（任意独立トグル） | ◎ | △ | 非対応時は結果通知のみ |
| **再起動後自動再開** | `BootCompletedReceiver` (`BOOT_COMPLETED` のみ) | ◎ | ✕ | 下記 §4.3 参照 |
| **システム測位設定最適化** | `wifi_scan_always_enabled 1` / `ble_scan_always_enabled 1` | ◎ | ✕ | 位置情報スキャン設定画面へ誘導 |
| **LMKDプロセス保護** | `/proc/<pid>/oom_score_adj` へ `-500` 書込＋読戻検証 | ◎ | ✕ | 下記 §4.4 参照 |
| **遅延ゼロ他アプリ監視** | 専用独立シェルで `dumpsys activity activities` 250ms監視 | ◎ | ✕ | 下記 §4.5 参照 |
| **高度測位診断表示** | GNSS捕捉数・CN0・Doze・Bucket・`oom_score_adj`・スキャン状態一覧 | ◎ | ○ | 権限不足項目は `N/A` 表示 |

### 4.3 `BootCompletedReceiver` 例外ガード仕様
- `LOCKED_BOOT_COMPLETED` は不使用（暗号化領域の DataStore / Room が未解除のため）。
- `onReceive()` 内は **`goAsync()` ＋ `withTimeout(8_000L)`** でラップし、ANR（10秒制限）を防止。
- 起動前チェック順序：①`autoStartOnBoot == true` かつ Root 利用可能設定 → ②`ACCESS_FINE_LOCATION`＋`ACCESS_BACKGROUND_LOCATION` 付与済み → ③`libsu` Root確認。
- **`try-catch` 二重化**：`BootCompletedReceiver` の `ContextCompat.startForegroundService()` と `TrackingForegroundService.onStartCommand()` 内の `ServiceCompat.startForeground()` の双方で `ForegroundServiceStartNotAllowedException` / `SecurityException` / `IllegalStateException` を捕捉。失敗時はクラッシュさせず `ch_system_alerts` へ通知して終了（Service側は `stopSelf()`）。

### 4.4 `oom_score_adj` 再適用・検証・安全復元
- 書込目標値は `-500`（システム領域 `-1000`〜`-800` は指定禁止）。
- **適用・再適用タイミング**：①`Running` 遷移直後 → ②`Paused` ⇄ `Running` 切替時 → ③`MainActivity.onStop()` 時 → ④画面点灯かつ `Running` 中のみ5分おきに確認・再書込。
- 書込後に読戻検証して診断UIへ反映（失敗時は通常FGS優先度で継続）。
- **`onDestroy()` 復元ガード**：起動時に取得していた初期値が **`> 0` の場合のみ** 初期値へ書き戻す。初期値が `<= 0` だった場合は `stopForeground()` 後の OS（`OomAdjuster`）再計算に委ねる（プロセス優先度 `0` 張り付き防止）。

### 4.5 遅延ゼロ他アプリ監視（電源制御＆障害分離）
- **稼働条件**：`TrackingState == Running` かつ `PowerManager.isInteractive == true` かつ `suppressWhenTargetAppForeground == true` のみ稼働。`ACTION_SCREEN_OFF` 受信で即停止＆キャッシュリセット、`ACTION_SCREEN_ON` で再開。
- **シェル分離**：`libsu` 共有メインシェル競合を防ぐため、監視専用の独立シェルインスタンスを使用。
- **障害判定と遷移中空結果の分離**：
  - 異常（シェル切断・非0終了コード・1,000msタイムアウト・完全空出力）：**3回連続** で指数バックオフ再接続を最大2回試行し、復旧不可ならセッション中 `UsageStatsManager` へ自動フォールバック。
  - コマンド成功だが `mResumedActivity` が `null`：画面遷移中の一瞬はエラー加算せず「対象外アプリ（抑止解除）」として扱い、**20回連続（5秒間）ずっと取得不能** な場合のみOS仕様変更とみなしてフォールバックし、診断UIへ理由表示。
- **一時停止中のリマインダ継続と移動確認（UX調整第4弾）**：`reNotifyDuringPause`（既定OFF）ONでは一時停止中もリマインダの残り時間が時計どおり進み発火する。本文に「（一時停止中・位置未更新）」を付け、バイブは通常どおり（月跨ぎ格上げ維持）、バナー/TTSは抑止する。再開時に駅が変わっていたら旧pendingを破棄して変更通知を優先し二連発を防ぐ。停止・OFF化で破棄する。移動確認は `pauseMovementCheckEnabled`（既定OFF）の定期単発測位方式で、確認間隔は既定でリマインダ間隔と同期（個別設定も可）、距離閾値既定100m（カスタマイズ可）、基準点は一時停止時点のlastFixで精度半径を差し引いて判定する。検知条件は閾値超または最寄駅変化（50m超移動か2回連続確認で境界対策）。既定は通知アクション「再開する／このまま一時停止」で促すだけ、`pauseMovementAutoResume` ONでは通常経路で再開し「移動を検知して再開しました」を1回通知する（経由駅は記録されない）。リマインダと監視は単一ループで駆動し、通知は同一ID（1002）置換で二重表示を防ぐ。確認位置はメモリ内のみで保存・送信しない。
