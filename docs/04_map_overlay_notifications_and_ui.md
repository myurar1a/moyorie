# 04. 地図・3段階オーバーレイ・通知/TTS/抑止・UI/UX設計（確定版）

## 1. 地図レンダリング抽象化（`MapRenderer`）
- `HomeViewModel` に `StateFlow<MapCameraState>`（緯度経度・ズーム・方位・追従モード）を保持し、Google Maps ↔ MapLibre 動的切替時もカメラ位置を無損失で引き継ぐ（`foss` では MapLibre のみ）。
- **Android 17 ダークテーマ完全制御**：`android:forceDarkAllowed="false"` を指定し、システム側の強制反転を遮断。アプリの `isDarkTheme` 状態に応じて Google Maps（`MapColorScheme.DARK / LIGHT`）および MapLibre スタイルURLを即時同期する。
- **方位表示の一本化**：地図SDK標準コンパスは無効化し、自前の方位ボタン（地図回転時のみ表示、タップで北向きリセット）のみで方位を示す（二重方位表示の解消、両エンジン共通）。

### 1.1 MapLibre Native 強化・法的/規約配慮
- **16KBページサイズ対応**：MapLibre Android 11.13.x 以降を採用。
- **背景地図**：OSM互換無償ベクタータイル（OpenFreeMap等）をデフォルト採用（国土地理院タイルキャッシュに伴う測量法リスク回避）。`HttpRequestUtil.setOkHttpClient(...)` で固有 `User-Agent: Moyorie/<ver> (...)` を付与。設定でライト/ダーク別のカスタムスタイルURL差し替え可。MapLibreのダーク既定スタイルは **Fiord** とする。
- **レイヤー描画順（下→上）**：①ベース地図 → ②**自前鉄道路線レイヤー**（`line_polylines` 可視領域カリング＋`color_hex` データ駆動 `LineLayer`、`NULL` 時はライト `#546E7A` / ダーク `#90A4AE` フォールバック）→ ③ボロノイ領域・境界（最寄り駅セル微ハイライト：`memberStationIds` 判定）→ ④移動記録トラック（閲覧時）→ ⑤同心円レーダー → ⑥駅ピン（未アクセス / アクセス済 / 指定駅 / `showArchivedAccessedStations` ON時の削除済み過去アクセス駅グレーピン / `showExtraClosedStations` ON時の `extra` 未登録廃駅・廃線グレー破線風）。駅メモ属性（`stations.ekimemo_attr`）による色分けは表示目的に限り解禁し、属性相性・スコア計算等のゲームロジックには使わない。属性未取込（`NULL`）の間は通常色へフォールバックする。JR線・新幹線はともに**輪郭＋白帯＋破線**で描き、破線色はJRが黒、新幹線が緑。総幅は他路線の**1.2〜1.35倍**とする。駅アイコン属性モードは属性色を常時不透明で塗り、中心ドット色は新駅分類で切り替える（赤新候補=なし、黄新=黄、今日新=茶、今月アクセス済=白、細い白縁）。分類はmoyorieの記録に基づく推定で、周辺リスト・最寄りバー・選択カードには文字バッジ（赤新/黄新/今日新/済）と推定である旨を表示する。ボロノイ境界は駅メモ仕様と実距離の2系統を各々ON/OFF・色設定でき、重ねて表示できる。色選択プレビューはアイコン・凡例を整列させる。

## 2. 3段階オーバーレイ＆Android 17 App Bubbles
### 2.1 `OverlayLifecycleOwner` & テーマコンテキスト必須化
- `TrackingForegroundService` 内で `LifecycleOwner` + `ViewModelStoreOwner` + `SavedStateRegistryOwner` を実装し、Windowアタッチ/画面点灯時は `RESUMED`、デタッチ時は `DESTROYED` へ遷移させる。
- **重要（Attribute解決クラッシュ防止）**：`Service` コンテキストは Material テーマ属性を持たないため、オーバーレイの `ComposeView` および `MapView` の生成時は必ず **`ContextThemeWrapper(serviceContext, R.style.Theme_Moyorie)`** でラップしたコンテキストを使用する。

### 2.2 通知バナーオーバーレイ（必須）
- 最寄り駅変化・指定駅接近時に画面上部へ数秒フローティング表示（タップで即消去）。
- 表示内容：代表路線名＋「ほかN路線」、駅名、**現在地から最寄り駅までの距離**、アクセス状態バッジ（※前駅からの距離は表示しない）。
- **バナー詳細設定**：表示時間（既定5秒）、背景色設定（文字色は背景色から自動決定）、背景不透明度（20〜100%）、幅（画面幅の50〜100%）をバナー詳細画面に集約し、モックプレビューへ反映する（文字は透けない）。
- **権限未許可時の厳密ルール**：`Settings.canDrawOverlays` が `false` の場合、標準の Heads-up Notification へ自動フォールバックさせない。通常通知とバナー機能は独立とし、「バナーのみ使用不可（利用ONまたはタップ時に権限を再要求）」とする。
- **探索タブ表示中・フルスクリーン中の表示抑制**：探索タブが表示されている間はフルスクリーン・非フルスクリーンを問わず、また記録・設定タブでもフルスクリーン中はバナーを表示しない（表示中のバナーも消す）。探索タブ／フルスクリーンの細バー自体が最寄駅を表示しており、バナーが覆うだけになるため。非フルスクリーンの記録・設定タブ表示中、または背景では従来どおり表示する。前景・表示タブ・フルスクリーン状態はUI側（app/home）が `AppDisplayStateHolder`（`feature/tracking`）へ書き込み、tracking側は参照のみ行う。**これは表示可能なバナーの表示抑制であり、上記のフォールバック禁止ルールとは別物**である（抑制時にHeads-up通知へ振り替えることはしない。通知・TTS・バイブは通常どおり）。

### 2.3 常駐ミニHUDオーバーレイ（任意ON/OFF・現時点では未対応）
- 設定UIではグレーアウトし「今後のアップデートで対応予定」と表示する。カテゴリ要約にもHUDを含めない。以下は対応時の設計。
- ドラッグ移動（画面端スナップ＋相対比率保存）・半透明スライダー・折りたたみ（ピル表示 ⇄ 詳細HUD）に対応。
- **座標クランプ計算**（オーバーレイ起動時・`onConfigurationChanged`・Fold展開/収納時・HUDサイズ変化時、`DeviceLocalState` の相対比率を使用）：
  1. `WindowManager.currentWindowMetrics` の `bounds` と `WindowInsets.Type.systemBars() or displayCutout()` から安全矩形 `(safeLeft, safeTop, safeRight, safeBottom)` を算出。
  2. `movableW = (safeRight - safeLeft - hudWidthPx).coerceAtLeast(0)`, `movableH = (safeBottom - safeTop - hudHeightPx).coerceAtLeast(0)`。
  3. `targetX = if (state.miniHudAnchorEdge == START) safeLeft else (safeLeft + (movableW * state.miniHudPosXRatio).roundToInt())` を `safeLeft..(safeLeft + movableW)` でクランプ。`targetY = (safeTop + (movableH * state.miniHudPosYRatio).roundToInt())` を `safeTop..(safeTop + movableH)` でクランプ。
  4. ドラッグ終了（`ACTION_UP`）および折りたたみ切替時にスナップ後比率を `DeviceLocalStateDataSource` へ非同期保存（`movable == 0` 時は `0f`）。
- **タップ時展開（設定で選択）**：
  1. 本体アプリ（またはマルチウィンドウ）起動。
  2. オーバーレイWindow内ミニマップ展開：
     - **軽量モード（推奨）**：純Compose `Canvas` ミニレーダー。
     - **高精細モード**：MapLibre `MapLibreMapOptions.createFromAttributes(themedContext).textureMode(true)`。
- **`MiniMapLifecycleBridge`（ライフサイクル完全ガード）**：
  - 複数経路からの二重呼び出しや順序逆転による MapLibre ネイティブクラッシュを防ぐため、`ACTION_SCREEN_OFF` 受信は **`OverlayLifecycleOwner` の状態を `CREATED`（または `STARTED`）へ落とす** 処理に一元化する。
  - `MiniMapLifecycleBridge` は現在の `Lifecycle.State` を追跡し、**必ず `onCreate(null) -> onStart() -> onResume()` / `onPause() -> onStop() -> onDestroy()` の単調かつ重複なし遷移のみ** を `MapView` へ転送する。
  - `Service.onLowMemory()`（および適切な `onTrimMemory` レベル）は `mapView.onLowMemory()` へ転送する。
  - 初期化直後の黒一瞬を隠すためテーマ色オーバーレイを重ね、`addOnDidFinishLoadingStyleListener` 完了後にフェードアウト＋レイヤー注入を行う。

### 2.4 Android 17 App Bubbles 対応
- `MainActivity` は `resizeableActivity="true"`, `launchMode="singleTop"`、画面向き固定なし。
- App Bubbles 狭小時は高さコンパクト判定でボトムシート Peek 高さを縮め、地図領域を最優先確保。

## 3. 通知・TTS・他アプリ起動中抑止
- **通知チャネル分離**：`ch_tracking_ongoing`（常駐）、`ch_station_unaccessed`（未アクセス音/バイブ）、`ch_station_accessed`（既アクセス差別化）、`ch_target_alert`（指定駅接近）、`ch_system_alerts`（自動再開失敗・権限誘導等）。
- **クールダウン**：駅単位で `reNotifyCooldownMinutes`（デフォルト5分、カスタム可）の間は通知・バナー・TTSを抑止。設定UIでは「最寄駅の再通知」詳細画面内に置くが、値は再通知間隔と独立に保持する。
- **最寄駅の再通知（繰り返し）**：同一駅滞在中、固定間隔（既定5分、刻み1/2/3/4/5/6/8/10/15/20/30分）またはランダム間隔（既定3〜8分を毎回抽選、上下限はRangeSlider1本で刻みは固定と同じ）で再通知を繰り返す。クールダウンとは独立した別機能で、詳細は `docs/03` §2。通知文言はタイトル「{駅名}（再通知）」、本文「{路線} / {距離}・最寄駅になってから約n分」。バナー/TTS連動は設定（既定OFF）に従う。
- **バイブレーション**：イベント別（指定駅接近／赤新／黄新／今日新／最寄駅変更／再通知）に直接 `Vibrator` で鳴らす。マスター＋共通設定＋イベント別上書き（「共通を使う」で継承）を持ち、各スペックはパターン（短い/2連/長い/3連/なし）・回数1〜5・間隔150/300/500/800ms・速度50/75/100/150/200%で編集でき、継承解決後のスペックをテスト再生できる。通知権限なしでも鳴る。`USAGE_NOTIFICATION` でDND・サイレントを迂回しない。詳細は `docs/03` §2。
- **TTS読み上げ**：読み仮名（`name_kana`）優先オプション、`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` ＋ `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`。対象絞り込みは `docs/03` §2 に準拠。
- **他アプリ起動中抑止（`ForegroundAppMonitor`）**：
  - **`QUERY_ALL_PACKAGES` 不使用**。`<queries>` 限定宣言＋ユーザーによるパッケージ名手動追加に対応。
  - 標準は `UsageStatsManager.queryEvents()` 追跡（`ACTION_SCREEN_OFF` でキャッシュ即リセット）。
  - 抑止中は **通知音・バイブ・TTSのみを抑止** し、バナー・常駐通知テキスト・自動記録は継続。再通知タイマーの通知も同様に無音・無バイブで出す。

## 4. 画面・ナビゲーション設計
Material 3 `NavigationSuiteScaffold` により、`Compact`（BottomNav）／`Medium・Expanded`（NavigationRail）を自動適応し、3タブそれぞれのバックスタックを維持。

1. **① 探索タブ（`HomeScreen`）**：全面地図＋上部フローティングステータスカード＋3段階ボトムシート（大画面横長は左側常駐サイドパネル）。地図クラスタは右上（レイヤー・方位）と右下（フルスクリーン・現在地・ズーム）に置き、分割表示時は右上クラスタを左上へ移す。ドロワーEXPANDED時は右下を非表示、HALFで衝突する場合は右上を左上へ移し、それでも重なれば右下を非表示にする（最後に隠すのは右下）。フルスクリーン時も細い最寄駅・制御バー（1行40〜44dp）を表示し、フルスクリーンは他タブへ遷移しても継続する（ナビバー非表示維持、記録・設定タブでも細バー＋オーバーレイメニューボタンを表示）。解除は手動時が右下、自動時（分割）がメニュー最上部。ボタンはフルスクリーン時42dp→36dpへ段階縮小し、それでも収まらなければ「フルスクリーン→拡大縮小→現在地」の順に隠す（メニューボタンは隠さない。右下解除が隠れたらメニュー上部へ解除を昇格）。メニューはアイコン＋ラベルのタイルグリッド（探索/記録/設定/駅検索/フルスクリーン解除）とし、駅検索は探索タブへ遷移して開く。戻る優先順位はシート/ダイアログ＞設定詳細＞フルスクリーン解除＞タブ履歴。現在地ボタンは追従中を塗りつぶし＋色付きで示し、タップで追従ON（追従中タップは寄せ直しのみ）、解除はドラッグのみ。測位開始時は自動で追従ON（既定）。
2. **② 記録タブ（`RecordsScreen`）**：全国達成率（`is_ekimemo_active == 1` のみ分母、削除済み過去アクセス駅・`extra` 廃駅は別枠）＋都道府県/路線別達成率＋駅検索・手動記録＋移動記録閲覧/地図描画/削除＋JSONバックアップ・汎用CSV移行。
3. **③ 設定・データ管理タブ（`SettingsScreen`）**：Stellar風カード（角丸24dp、アイコンチップ、シェブロン、セグメント選択）でカテゴリを表示し、詳細リンクに現在値サマリは付けない。詳細から戻る際はスクロール位置を保持し、戻る表示は矢印のみ。数値項目は刻みスライダー＋カスタムに統一する（測位間隔1/2/3/4/5/10/15/30/60秒・既定3秒、最小移動距離0/5/10/15/20/30/40/50/75/100m・既定0m、最大測位誤差50/100/200/500/1000m・既定100m、最寄駅の再通知固定1/2/3/4/5/6/8/10/15/20/30分、ランダムはRangeSlider上下限1本で刻みは固定と同じ、指定駅半径50/100/150/200/250/500/1000m、バナー表示時間既定5秒）。最小移動距離と最大測位誤差は「測位のしきい値」グループの独立スライダー2本とし、ワープ記録ON時は最大測位誤差をグレーアウトする。カテゴリは「通知・抑止」（抑止＋パッケージ管理を含む）と「オーバーレイ」（バナー詳細・ミニHUD）に分ける。測位/記録設定（`< 1000ms` 注記）、計算/抽出設定（距離モードは「駅メモ仕様（既定）」と「精密計算（実距離・楕円体）」の2択。駅メモ仕様は経緯度そのままで最寄駅を判定し（駅メモ本体と同じ）、距離表示と半径設定は実距離のまま。精密計算時のみボロノイ誤差注記）、地図/外観（MapLibreダーク既定Fiord）、通知/TTS（対象フィルタ含む）、駅DBオンライン更新、**高度な設定**（下記3項目）、`privileged`専用（特権設定・高度診断）、クレジット/ライセンス（**`CC BY-SA 4.0`**・出典：駅データ.jp / 【駅メモ！】駅の思い出 / 国土数値情報 / `extra` 利用時は `wikipedia - 日本の廃止鉄道路線`・免責：正確性非保証・生命安全用途禁止）。
   - **「高度な設定」配下の3項目**：
     1. `showArchivedAccessedStations`（既定 `false`）— **「駅メモの登録駅から削除された駅を地図に表示」**
        - 説明：データ更新で駅メモの登録駅から削除された過去アクセス駅をグレーピンで参考表示します（判定・ボロノイ・通知・達成率の対象外）。
        - 制御：`user.db` の `is_deleted = 0` のうち `station.db` に存在しない駅数が `0` 件のときはグレーアウト（操作不可）とし、該当件数（または「現在該当する駅はありません」）を表示。
     2. `includeExtraDataset`（既定 `false`）— **「拡張廃駅データ（extra）を取り込む」**
        - 説明：有志DBの `out/extra/`（Wikipedia由来の駅メモ未登録の廃駅・廃線）を追加ダウンロードします。データサイズが増えるため通常はOFFを推奨します。
        - 制御：ON時に確認ダイアログを表示してオンライン取得・更新、OFF戻し時は `out/main/` のみに戻す確認を表示。
     3. `showExtraClosedStations`（既定 `false`）— **「駅メモ未登録の廃駅・廃線を地図に表示」**
        - 説明：拡張データに含まれる、駅メモではアクセスできない廃駅・廃線をグレー破線風で参考表示します（判定・ボロノイ・通知・達成率の対象外）。
        - 制御：`includeExtraDataset == false` または `db_metadata.extra_station_count == 0` のときはグレーアウト（操作不可）。
4. **初回段階的オンボーディング**：①位置情報(使用中)+通知 → ②常に許可（タイル開始用説明）→ ③Doze除外案内 → ④オーバーレイ権限（任意）。