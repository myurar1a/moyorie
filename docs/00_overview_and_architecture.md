# 00. プロジェクト概要・基本要件・全体アーキテクチャ設計（確定版）

## 1. プロジェクト背景と目的
- **アプリ名**：モヨリー（moyorie）
- **ベースパッケージ名**：`io.github.myurar1a.moyorie`
- **背景**：既存のAndroid向け「駅メモ！」支援アプリ（最寄り駅サーチ）の更新停止に伴う駅データの陳腐化、および最新OS（Android 17 / API 37）での動作不具合を解消するため、ゼロから新規構築する個人開発アプリ。
- **解決すべき4大技術課題**：
  1. バックグラウンド測位・監視の安定性確保（Doze・アプリスタンバイ・OS測位スロットル対策）
  2. 画面遷移や他アプリ切り替えで測位・アプリが停止しないライフサイクル設計
  3. 地図オーバーレイ描画（駅ピン・ボロノイ線・ポリゴン・路線）の高速・安定描画
  4. Android 17 環境でのMaterial 3デザイン・ダークテーマ安定化（OSによるマップ強制ダーク反転の根絶）

## 2. スコープ定義・禁止事項・プライバシー方針
### 2.1 機能スコープ
- **必須スコープ（MVP）**：
  - 新駅・廃駅データへのオンライン追従（有志DB `Seo-4d696b75/station_database` の `out/main/` を基本とし、「高度な設定」で明示ONにした場合のみ `out/extra/` を追加取得）。
  - 測位・最寄り駅判定・周辺駅リスト・ボロノイ図・自前鉄道路線描画・移動記録（オプション）・通知・TTS・バナー/ミニHUDオーバーレイ・達成率/手動記録・JSONバックアップ・汎用CSV移行。
  - 赤新/黄新/今日新の新駅検知は、moyorie自身のアクセス記録（月次記録含む、詳細は `docs/01` §3.1.1）に基づく**支援表示**として含める。ゲーム側の記録そのものではなく、再接続アクセス等 moyorie が観測できない事象により実際と異なり得る推定である旨をUIに明記する。
- **MVP対象外（スコープアウト）**：
  - 駅メモ固有の駅属性（eco / heat / cool 等）を使ったゲームロジック（属性相性・スコア計算等）。属性自体は**表示目的に限り**取り込み・保持・表示してよい（駅アイコン色等。`attr` を `stations.ekimemo_attr` へ保存、詳細は `docs/01` §2.3・§4）。
  - 移動記録・アクセス記録のクラウド同期（Google連携アップロード／ダウンロード）。ただし将来追加を見据えた同期用メタデータカラム・抽象化のみデータ構造へ組み込む。
- **絶対禁止事項（対象外）**：
  - ゲーム規約違反・不正行為につながる機能（Mock Locationによる位置情報偽装、他アプリのメモリ改ざん・フック等）。

### 2.2 プライバシー方針（Play Data Safety 対策）
- 位置情報、移動記録（GPSログ）、アクセス済み駅データ、指定駅、設定情報は **完全端末内処理** とし、これらの内容を外部サーバーへ送信しない。
- アプリが行う外部通信は以下の3用途に限定する。いずれも「取得」専用だが、通信に伴い相手先へIPアドレスとUser-Agentが渡る点は申告・説明上「送信なし」とは言わない：
  1. 駅データ更新取得（GitHub `station_database`。IPアドレス・User-Agent・ETagがGitHubへ渡る）
  2. 地図タイル取得（OpenFreeMap / Google Maps / ユーザー指定スタイルURL。**表示範囲に対応するタイル座標**とIPアドレスがタイル事業者へ渡るため、表示範囲のおおよその位置は事業者に知られ得る。スタイルURLをユーザーが変更した場合はそのホストが相手先になる）
  3. アプリ更新確認・APK取得（※GitHub直接配布 `direct` バリアントのみ）
- Play Data Safety / F-Droid申告では、地図タイル取得に伴う上記の開示を踏まえて申告すること。

## 3. 技術スタック・OS要件・秘匿情報管理
- **言語 / UI**：Kotlin / Jetpack Compose（Material 3 / `WindowSizeClass` ベース Adaptive UI）
- **アーキテクチャ**：MVVM + Clean Architecture ベース（単方向データフロー / Coroutines & StateFlow / Hilt / Room / DataStore）
- **SDK 要件**：
  - `minSdk = 31`（Android 12）
  - `targetSdk = 37`（Android 17）
  - `compileSdk = 37`
- **Android 17（API 37）必須対応要件**：
  1. `targetSdk 37` における大画面・小窓リサイズ制限の強制無視に対応した完全リサイズ可能UI（App Bubbles対応）。
  2. ネイティブライブラリ（MapLibre Native 11.13.x 以降等）は **16KB メモリページサイズ対応版** を使用し、`jniLibs.useLegacyPackaging = false` を設定。
  3. Foreground Service の Background Audio Hardening（WIU capability 要件）および `BOOT_COMPLETED` 起動制限（API 35+）への準拠。
  4. OSによる自動ダーク反転（Force Dark）を無効化し、DayNight と地図スタイルを明示同期。
- **Google Maps APIキー管理**：
  - `play` フレーバーのみ `local.properties`（または Secrets Gradle Plugin）から注入し、**Gitリポジトリへ絶対にコミットしない**。
  - `foss` フレーバーは Google Maps APIキーが存在しない環境でもエラーなくビルドできること。

## 4. ビルドバリアント（3次元フレーバー・有効5種限定）
Google Play / F-Droid の審査ポリシー順守と、GitHub Releases での特権・自己更新提供、および署名衝突回避を両立するため、ソースコードの `if` 分岐ではなく **3次元フレーバー境界でバイナリを物理分離** する。

### 4.1 フレーバーディメンション定義
1. **`distribution`**：`play`（GMS / Google Maps + MapLibre / `FusedLocationProviderClient`） / `foss`（GMS完全除外 / MapLibre / 純粋AOSP `LocationManager`）
2. **`privilege`**：`standard`（Root・Shizuku・関連Manifest要素を完全除外） / `privileged`（Shizuku + Root `com.github.topjohnwu.libsu:core` 搭載）
3. **`updater`**：`store`（自己更新なし・`REQUEST_INSTALL_PACKAGES` 完全除外） / `direct`（GitHub Releases 自己更新搭載）

### 4.2 有効バリアント一覧（全8通り中5種のみ許可）
AGP の `androidComponents { beforeVariants { ... } }` で無効な3組み合わせ（`playStandardDirect` / `playPrivilegedStore` / `fossPrivilegedStore`）をビルド対象から明示除外する。

| # | バリアント名 | `applicationId` | 主な配布先 | 特権 (Root/Shizuku) | GMS (Maps/Fused) | 自己更新 (`AppUpdater`) |
| :---: | :--- | :--- | :--- | :---: | :---: | :---: |
| 1 | **`playStandardStore`** | `io.github.myurar1a.moyorie` | Google Play ストア | なし | **あり** | なし (`NoOp`) |
| 2 | **`fossStandardStore`** | `io.github.myurar1a.moyorie.foss` | F-Droid 公式 | なし | なし (`AOSP`) | なし (`NoOp`) |
| 3 | **`fossStandardDirect`** | `io.github.myurar1a.moyorie.foss.direct` | GitHub Releases | なし | なし (`AOSP`) | **あり (`Github`)** |
| 4 | **`playPrivilegedDirect`** | `io.github.myurar1a.moyorie.privileged` | GitHub Releases | **あり** | **あり** | **あり (`Github`)** |
| 5 | **`fossPrivilegedDirect`** | `io.github.myurar1a.moyorie.foss.privileged` | GitHub Releases | **あり** | なし (`AOSP`) | **あり (`Github`)** |

※表中の特権・自己更新はPhase 5の目標構成。現行実装はスタブ（`isSupported = false`）であり、敏感権限（`RECEIVE_BOOT_COMPLETED` / `REQUEST_INSTALL_PACKAGES`）と `libsu` / Shizuku依存は、実際に使うコードと同時に追加するまで宣言しない（最小権限）。

## 5. マルチモジュール＆パッケージ構成
ベースパッケージ：`io.github.myurar1a.moyorie`

```text
moyorie/
├── app/                         # Application, Manifest統合, 3Dフレーバー結合, MainActivity, TileService
├── core/
│   ├── model/                   # [Pure Kotlin] ドメインモデル・列挙型・AppSettings・DeviceLocalState
│   ├── common/                  # [Pure Kotlin] ReadWriteMutex等の並行処理基盤
│   ├── database/                # Room (station.db / user.db), DAO, DBスワップ, AppSettings DataStore, DeviceLocalStateDataSource, JSON/CSV I/O
│   ├── network/                 # OkHttpによる station_database 取得ETLクライアント
│   ├── engine/                  # [Pure Kotlin] 距離計算Strategy, 空間グリッド, ボロノイ, 正規化検索
│   ├── location/                # LocationSource I/F + AospLocationSource
│   ├── map/                     # MapRenderer I/F + MapLibre実装 + Canvasミニレーダー
│   ├── ui/                      # 設定・レイヤーシート共通UI（刻みスライダー＋カスタム、色選択、プレビュー）
│   ├── privilege/               # PrivilegeExecutor I/F + NoOpPrivilegeExecutor + 診断モデル
│   └── updater/                 # AppUpdater I/F + NoOpAppUpdater
├── impl/
│   ├── location-play/           # [play専用] PlayFusedLocationSource
│   ├── map-play/                # [play専用] GoogleMapRenderer
│   ├── privilege-privileged/    # [privileged専用] Root(libsu) + Shizuku UserService + BootCompletedReceiver
│   └── updater-github/          # [direct専用] GithubAppUpdater (manifest取得, SHA256/署名検証, PackageInstaller)
└── feature/
    ├── tracking/                # TrackingForegroundService, TTS, 通知, 他アプリ監視, バナー/HUDオーバーレイ
    ├── home/                    # 探索タブ (全面地図, ステータスバー, 3段階ボトムシート)
    ├── records/                 # 記録タブ (達成率, 検索, 手動記録, バックアップ, 移動記録閲覧)
    └── settings/                # 設定・データ管理タブ (全設定, DB更新, 特権管理/診断, クレジット)