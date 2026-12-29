---
name: moyorie-android17-guide
description: モヨリー（moyorie）固有の実装地雷回避ガイド。Android 17 (API 37) FGS/WIU/TTS、BOOT_COMPLETED制限、3次元フレーバー境界、Room物理分離スワップ、MapLibre 16KB/TextureView/ContextThemeWrapper、libsu/Shizuku、自己更新(PackageInstaller)を実装・レビューするときに必ず参照する。
---

# moyorie Android 17 / アーキテクチャ実装地雷回避スキル

このスキルは、`moyorie` の詳細設計で特定された「AIが古いAndroid知識や見落としでバグを起こしやすい箇所」をまとめた実装チェックリストです。該当領域を触る際は必ず適用してください。

## 1. 3次元フレーバー・依存隔離（Gradle / AGP）
- ディメンション順：`flavorDimensions += listOf("distribution", "privilege", "updater")`
- `androidComponents { beforeVariants { builder -> ... } }` で以下3種を `builder.enable = false` にする：
  - `playStandardDirect`, `playPrivilegedStore`, `fossPrivilegedStore`
- **依存スコープ分離**：`playImplementation`, `privilegedImplementation`, `directImplementation` 等で物理分離し、コード中の `if (BuildConfig.FLAVOR...)` で特権・GMS・自己更新コードを同一モジュール内に混在させない。
- **AGP 9.5.3 Built-in Kotlin**：Android モジュールに `org.jetbrains.kotlin.android` を追加しないこと（ビルドエラーになる）。
- **Compose BOM × compileSdk**：`compileSdk = 37`（37.0）を維持する限り `compose-bom:2026.09.00` 系を使用すること（`2026.12.00` は `37.1` 必須）。
- `play` の Maps APIキーが `local.properties` にない場合でも、`foss` タスクは一切失敗させない。
- **検証方法**：CI / ビルド後にマニフェスト統合結果（`merged_manifests`）と依存ツリー（`dependencies`）を検査し、禁止権限・禁止ライブラリ不在を自動検証する。

## 2. ForegroundService・Android 17 (API 37)・`BOOT_COMPLETED`
- **`location` 単独優先**：
  - Android 17 Background Audio Hardening 要件は `SHORT_SERVICE` 以外の任意 FGS（`targetSdk 37` は WIU 保持必須）で満たされる。まず **`location` 単独の FGS＋TTS** を前提とし、Play Console での `mediaPlayback` リジェクトリスクを回避する。
  - もし実機検証で `mediaPlayback` 併用が必須と判明した場合のみ、マニフェストを `location|mediaPlayback` とし、`StartTrigger` による動的フラグ切替を実装する：
    - `USER_ACTIVITY` / `QUICK_TILE`：`FOREGROUND_SERVICE_TYPE_LOCATION or FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`
    - **`BOOT_COMPLETED`（Android 15+ は `mediaPlayback` 起動全面禁止）**：**`FOREGROUND_SERVICE_TYPE_LOCATION` のみ**＋`isAudioHardeningRestricted = true`（`MainActivity` 前面復帰時の `ACTION_REFRESH_FOREGROUND_CAPABILITY` で昇格・解除）。
- **Pause実装**：`stopForeground()` を呼ばず、`LocationSource` Flow購読のみキャンセルし、WIU・前回駅・クールダウン・接近ヒステリシス（`ConcurrentHashMap<String, TargetStationAlertState>`）を維持する。
- **接近ヒステリシス**：進入は `distance <= effectiveRadius` かつ `60_000L` クールダウン経過、離脱再武装は `distance >= max(effectiveRadius * 1.25f, effectiveRadius + 100f)`。

## 3. Room 物理分離（`station.db` / `user.db`）とスワップ
- **`StationDatabase` 設定**：
  - Read-Mostly のため **`setJournalMode(RoomDatabase.JournalMode.TRUNCATE)`** を明示する。
  - `assets/db/station_seed.db` は **`out/main/` のみ** で生成し、Room スキーマ JSON の `identity_hash`（`room_master_table`）と完全一致させること。手書きSQL生成は初回起動クラッシュするため禁止。F-Droid再現性のためシード時 `updated_at` は固定値にする。
  - 論理キー・PKはバージョン間定常の **`station_id` / `line_id`（`TEXT`: `id.toString()`）** を使用し、マスタのみ補助列 `source_code`（`code.toString()`）を保持する。
  - `encoded_coords`（Google Encoded Polyline）は **`\` を含む** ため、SQLite 保存時は必ず Room のパラメータバインドを使用し、文字列連結SQLを禁止する。
  - ETL は `raw.githubusercontent.com` の `latest_info*.json` ＋ タグ固定 `v{version}/out/{main|extra}/json.zip`（`ZipInputStream`）＋ `v{version}/src/company.csv`（ベストエフォート）を使用する（詳細は `docs/01_station_db_mapping.md`）。
- **アトミック置換**：
  - **`ReentrantReadWriteLock` / `ReentrantLock` を `suspend` 関数越しに保持しないこと**（再開時のスレッド切替で `IllegalMonitorStateException` クラッシュを起こすため、`kotlinx.coroutines.sync.Mutex` 系を使用）。
  - `StationDatabaseHolder` の `Mutex` で **全DAO読み取りクエリとスワップを排他保護**。
  - スワップ時は `WriteLock` 取得 → `close()` → **旧 `station.db-wal` / `-shm` / `-journal` を全削除** → `station_staging.db` をリネーム置換 → 再オープン → `StationDataVersionFlow` 発行。
- **`UserDatabase` 論理削除規約**：
  - 通常系クエリはすべて `WHERE is_deleted = 0`。
  - 論理削除済駅（`is_deleted == 1`）への再アクセス／再登録時は、古い履歴を引き継がず新規初期値で復活させる。
- **`track_points` の `VACUUM`**：
  - 削除累計は `DeviceLocalStateDataSource` に保存。10,000件以上（非Running時）、50,000件以上（Running中メモリキュー退避＋排他ロック）、手動1,000件以上（即時）で実行後にリセット。

## 4. 空間エンジン・ボロノイ（`:core:engine`）
- Pure Kotlin（Android SDK インポート禁止）。
- 重複座標（0.5m未満）クラスタリング時は `VoronoiSeed.memberStationIds: Set<String>` を保持し、ハイライト・タップ候補判定はすべて **`nearestStationId in seed.memberStationIds`** で行う。
- `seeds.size > 450` または `viewportSpanLatDeg > 1.5°` は `VoronoiResult.ZoomOutSuppressed`。

## 5. MapLibre 16KB / Service内オーバーレイ / ダークテーマ
- MapLibre Native 11.13.x 以降（現行 `13.8.1`）、`jniLibs.useLegacyPackaging = false`。
- **Vulkan デフォルト留意**：MapLibre `13.8.1` は Vulkan バックエンドがデフォルト。Phase 4 のミニHUD `textureMode(true)` 実機検証時に表示・クラッシュ不具合が出た場合は `android-sdk-opengl` 切替を検討する。
- **`MapLibre.getInstance(context.applicationContext)` は必ず `HttpRequestUtil.setOkHttpClient()` や `MapView` 生成より先に呼ぶこと**（順序逆転は `HttpRequestImpl.<clinit>` で `MapLibreConfigurationException` クラッシュを起こす）。
- `HttpRequestUtil.setOkHttpClient(...)` で固有 `User-Agent: Moyorie/<ver> (...)` を必ず設定。
- **`android:forceDarkAllowed="false"`** を設定し、`isDarkTheme` と地図スタイルを明示同期。
- **Service内オーバーレイ必須パターン**：
  - `ComposeView` および `MapView` の生成には必ず **`ContextThemeWrapper(serviceContext, R.style.Theme_Moyorie)`** を渡す（`Service` コンテキスト直接渡しは属性解決クラッシュを起こす）。
  - ミニHUD `MapView` は `MapLibreMapOptions.createFromAttributes(themedContext).textureMode(true)` で展開時のみ生成。
  - `ACTION_SCREEN_OFF` は `OverlayLifecycleOwner` の状態遷移（`CREATED`/`STARTED`）へ一元化し、**`MiniMapLifecycleBridge`** が現在状態を追跡して `onCreate(null) -> onStart -> onResume` / `onPause -> onStop -> onDestroy` を重複・逆転なく1回ずつ転送する。`onLowMemory`/`onTrimMemory` も転送。
  - 初期化黒一瞬対策として背景オーバーレイを置き、`addOnDidFinishLoadingStyleListener` 後にフェードアウト＋レイヤー注入。
- ミニHUD座標は `WindowManager.currentWindowMetrics` + `systemBars() or displayCutout()` に対する相対比率（`0.0f..1.0f`）で `DeviceLocalStateDataSource` へ保存・クランプ。

## 6. `privileged` 特権基盤（`libsu` / Shizuku）
- **Root判定**：KernelSU/APatch 隠蔽対策のため `/system/bin/su` 等のファイル存在チェックは絶対禁止。`libsu` の `Shell.getShell()` で実際に `id`（`uid=0`）を実行する。`SHIZUKU_ONLY` / `DISABLED` 時は呼ばない。
- **Shizuku**：非推奨 `newProcess` 禁止。`Shizuku.bindUserService` + AIDL（`IShizukuShellService`）で定数 Action ID のみ許可。
- **`BootCompletedReceiver`**：`LOCKED_BOOT_COMPLETED` 不使用。`goAsync()` + `withTimeout(8_000L)`。起動前チェック（設定ON・権限・Root）＋レシーバー/Serviceの二重 `try-catch`（`ForegroundServiceStartNotAllowedException` 等）。
- **遅延ゼロ他アプリ監視（250ms `dumpsys activity activities`）**：
  - `Running` かつ画面点灯時（`isInteractive`）かつ設定ON時のみ稼働。`ACTION_SCREEN_OFF` で即停止＆キャッシュリセット。
  - 共有シェル競合防止のため **専用の独立シェル** を使用。
  - シェル切断/非0終了/1,000msタイムアウト/完全空出力（**3回連続**で再接続→フォールバック）と、コマンド成功で `mResumedActivity == null`（通常は対象外扱い、**20回連続＝5秒**で仕様変更フォールバック）を明確に分離する。
- **`oom_score_adj`**：目標値 `-500`（`-1000`〜`-800` 禁止）。再適用は①Running遷移 ②Pause/Resume ③`MainActivity.onStop()` ④画面点灯中5分毎。`onDestroy()` では初期値が **`> 0` の場合のみ** 書き戻す（`<= 0` は OS `OomAdjuster` へ委任）。

## 7. 自己更新（`:impl:updater-github`）
- 署名検証は非推奨 `GET_SIGNATURES` 禁止。必ず **`PackageManager.GET_SIGNING_CERTIFICATES`（`signingInfo.apkContentsSigners` / `signingCertificateHistory`）** を使用。
- SHA-256＋`packageName`＋署名一致をすべて検証し、不一致時は即APK削除。
- `PackageInstaller.Session` 結果受信用に `InstallResultReceiver`（`BroadcastReceiver`）を用意し、`STATUS_PENDING_USER_ACTION` 用の `PendingIntent` は **`FLAG_MUTABLE`** を使用。失敗時は「GitHub Releases をブラウザで開く」導線を出す。

## 8. R8 / ProGuard 必須点検対象
Releaseビルド作成時は以下が難読化・削除で壊れていないか検証する：
- Room（Entity/DAO/`room_master_table`）
- `kotlinx.serialization`（`AppSettings` / バックアップJSON / `update-manifest.json`）
- MapLibre Native / Google Maps SDK
- `libsu` / Shizuku AIDL（`IShizukuShellService`）
- `InstallResultReceiver` / `BootCompletedReceiver` / `TrackingTileService`