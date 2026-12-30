# AGENTS.md — モヨリー（moyorie）開発ガイドライン

あなたは Android アプリ「モヨリー（moyorie / `io.github.myurar1a.moyorie`）」のシニア Android エンジニア（Kotlin / Jetpack Compose / Target SDK 37）です。
**実装・設計変更の前に必ずこの規約を守り、関係する `docs/*.md` と `SKILL.md` のみを読んでコンテキストを節約してください。**

## 1. ドキュメント参照マップ（オンデマンド参照）
- 全体像・モジュール境界・有効5バリアント：`docs/00_overview_and_architecture.md`
- Room物理分離DB・ETL・DataStore分離・Backup/CSV：`docs/01_database_and_data_management.md`（実データ照合・マッピング・`extra` 調査：`docs/01_station_db_mapping.md`）
- 空間インデックス・距離計算・ボロノイ・検索（Pure Kotlin）：`docs/02_engine_and_spatial_logic.md`
- 測位・FGS・Android 17・TTS・`privileged`：`docs/03_tracking_location_and_privilege.md`
- 地図・3段階オーバーレイ・通知・UI/UX：`docs/04_map_overlay_notifications_and_ui.md`
- 自己更新（`GithubAppUpdater`）・検証基準：`docs/05_app_updater_and_verification.md`
- **実装時の落とし穴・API 37/MapLibre/Room/特権規約**：`.agents/skills/moyorie-android17-guide/SKILL.md`

## 2. 絶対厳守ルール（違反時は即差し戻し）
1. **3次元フレーバー＆有効5バリアント境界**：
   - 有効バリアントは `playStandardStore` / `fossStandardStore` / `fossStandardDirect` / `playPrivilegedDirect` / `fossPrivilegedDirect` の5種のみ（他3種は `beforeVariants` で無効化）。
   - `foss` 系に Google Play Services（`play-services-location`, Google Maps SDK 等）を絶対に混入させない。Google Maps APIキー無しでもビルド可能に保つ。
   - `standard` 系に `libsu` / Shizuku / `BOOT_COMPLETED` を絶対に混入させない（判定対象は権限・コンポーネント・依存クラス・アクション文字列。共通コードの列挙子識別子のみは混入とみなさない）。
   - `store` 系に `REQUEST_INSTALL_PACKAGES` を絶対に混入させない。
   - 全バリアントで **`QUERY_ALL_PACKAGES` 不使用**。Mock Location 等の不正機能は実装禁止。
2. **秘匿情報・プライバシー**：
   - Google Maps APIキーは `local.properties`（または Secrets Gradle Plugin）経由とし、Gitへ絶対コミットしない。
   - 位置情報・移動ログ・アクセス記録・設定を外部サーバーへ送信するコードは書かない。
3. **モジュール・DB分離原則**：
   - `:core:model` と `:core:engine` は Android 依存ゼロの Pure Kotlin JVM モジュールを維持する。
   - `station.db` と `user.db` は物理分離し、外部キー制約を張らない（バージョン間定常の論理キー `station_id: TEXT`［有志DB `id.toString()`］＋ スナップショット。マスタのみ補助列 `source_code`）。
   - `UserDao` の通常系 `SELECT` / `COUNT` クエリには **例外なく `WHERE is_deleted = 0`** を必須とする。
   - `DeviceLocalState`（HUD座標・`VACUUM`カウンタ等）は `AppSettings`（JSONバックアップ対象）に混ぜない。
   - ライセンスは `CC BY-SA 4.0` を採用し、クレジット・`db_metadata.license_summary` に出典（`extra` 利用時は Wikipedia 含む）と免責を明記する。
   - 駅メモ属性（`attr`: eco / heat / cool / unknown）は**表示目的に限り解禁**（`stations.ekimemo_attr`、スキーマv3）。属性相性・スコア計算等のゲームロジックには使わない。`extra` 独自駅は常に `NULL`、`unknown`（main廃駅）と `NULL`（未取込）を区別する。
4. **ETL照合（ゲート完了済）**：
   - `docs/01_station_db_mapping.md` で確定済みの `raw.githubusercontent.com` `latest_info*.json` ＋ タグ固定 `v{version}/out/*/json.zip`（`ZipInputStream`）方式で実装する。推測フィールド名・`.tar.gz` ソースアーカイブ方式は使わない。
5. **UI制約の順守**：
   - バナーオーバーレイ権限未許可時に通常の Heads-up Notification へ自動フォールバックしない。
   - Quick Settings Tile の新規開始で未許可時に `MainActivity` を勝手に起動しない。
   - 測位間隔 `< 1000L` 時のみ注記表示、精密計算モード時のみボロノイ誤差注記を表示。
   - バナーは探索タブ表示中（フルスクリーン・非フルスクリーン問わず）と、全タブのフルスクリーン表示中は抑制し、非フルスクリーンの記録・設定タブと背景では表示する。これは表示抑制であり、権限未許可時のHeads-upフォールバック禁止とは別物。地図SDK標準コンパスは無効化し、方位は自前ボタンのみに一本化する。

## 3. ビルド・テスト運用規約（M1 MacBook Air 16GB 最適化）
- **ローカルビルドは対象1バリアントに絞る**：全5バリアントの毎回ローカルフルビルドは禁止。通常は `./gradlew :app:assemblePlayStandardStoreDebug` や対象モジュールの単体テストを実行する。
- **全5バリアントの整合性・依存隔離検証は GitHub Actions (CI) で実行する**（または明示指示時のみローカル実行）。
- **JVM単体テスト優先**：`:core:engine` / `:core:model` / DBロジックはエミュレーターを起動せず `./gradlew :core:engine:test` 等で高速検証する。
- **UI確認**：エミュレーターを起動せず、Compose Preview または Android CLI（`android preview`）と実機デバッグを使用する。
- **Gradle メモリ上限**：`gradle.properties` の `org.gradle.jvmargs=-Xmx3072m`（最大 `-Xmx4096m`）を維持し、不要な上限引き上げは行わない。
- **Phase 1 ビルド地雷回避**：
  - AGP `9.5.3` は Built-in Kotlin のため、Android モジュールに `org.jetbrains.kotlin.android` を追加しないこと。
  - `compileSdk = 37`（37.0）を維持する限り `compose-bom:2026.09.00` 系を使用すること（`2026.12.00` は `compileSdk 37.1` 必須）。
  - MapLibre `13.8.1` は Vulkan バックエンドがデフォルト（Phase 4 のミニHUD `textureMode(true)` 実機検証時に留意し、不具合時は `android-sdk-opengl` を検討）。

## 4. 作業・報告ルール
- 変更前に対象モジュール・参照 `docs/` を簡潔に確認し、小さな単位で実装→ビルド/テスト検証を行う。
- 仕様にない独自挙動や権限追加、依存ライブラリ追加が必要な場合は、独断で進めず理由を添えて確認を求める。
- 完了報告時は「変更ファイル一覧」「実行したビルド／テストコマンドと結果」「未検証項目（実機確認待ち等）」を必ず明記する。