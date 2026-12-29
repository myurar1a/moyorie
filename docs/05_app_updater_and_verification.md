# 05. 配布チャネル別自己更新設計 & 品質検証基準（確定版）

## 1. 配布チャネル別自己更新（AppUpdater）アーキテクチャ
Google Play（自己更新禁止）および F-Droid（自己更新権限 `REQUEST_INSTALL_PACKAGES` 制限）のポリシーに抵触せず、GitHub Releases 直接配布版（`direct` バリアント）へ安全な更新通知・更新機能を提供する。

### 1.1 有効5バリアント別分離・マニフェストキー表
| 配布先 | バリアント名 | 実装クラス | `REQUEST_INSTALL_PACKAGES` | `update-manifest.json` キー |
| :--- | :--- | :--- | :---: | :--- |
| Google Play | `playStandardStore` | `NoOpAppUpdater` | なし | — |

※現行の `GithubAppUpdater` はPhase 5未実装スタブ（`isSupported = false`）であり、`REQUEST_INSTALL_PACKAGES` は実装と同時に追加するまで宣言しない。下表の「あり」はPhase 5完了時の目標。
| F-Droid | `fossStandardStore` | `NoOpAppUpdater` | なし | — |
| GitHub Releases | `fossStandardDirect` | `GithubAppUpdater` | **あり** | `"foss-standard-direct"` |
| GitHub Releases | `playPrivilegedDirect` | `GithubAppUpdater` | **あり** | `"play-privileged-direct"` |
| GitHub Releases | `fossPrivilegedDirect` | `GithubAppUpdater` | **あり** | `"foss-privileged-direct"` |

### 1.2 `GithubAppUpdater` 動作仕様（`:impl:updater-github`）
1. **レート制限回避型更新チェック**：
   - GitHub REST API（60回/時制限）を避け、リリースアセット固定URL `https://github.com/myurar1a/moyorie/releases/latest/download/update-manifest.json` を取得。
   - 起動時（24時間クールダウン付き）および設定画面「更新を確認」ボタンでチェックし、新バージョン検出時にリリースノート付き通知/ダイアログ表示（特定バージョン無視可）。
2. **ダウンロード＆暗号学的検証**：
   - 現在のバリアントキー（上表）およびABIに一致するAPK URLを選定し、`OkHttp` ストリーミングで `cacheDir/updates/pending_update.apk` へ保存。
   - インストール前に必ず **① SHA-256 ハッシュ一致検証**、**② `PackageManager.getPackageArchiveInfo` による `packageName` 一致および署名証明書ダイジェスト一致検証** を実施。
     - `minSdk = 31` のため、非推奨の `GET_SIGNATURES` ではなく **`PackageManager.GET_SIGNING_CERTIFICATES`（`signingInfo.apkContentsSigners` / `signingCertificateHistory`）** を使用すること。
     - 不一致時は即APKを削除して中断。
3. **インストール実行＆フォールバック**：
   - **標準フロー**：`canRequestPackageInstalls()` 確認（未許可時は `ACTION_MANAGE_UNKNOWN_APP_SOURCES` へ誘導）後、Android 標準 **`PackageInstaller.Session` API** でインストール実行。
     - 結果受信用に `InstallResultReceiver`（`BroadcastReceiver`）を実装し、`STATUS_PENDING_USER_ACTION` 受信時に確認Intentを起動する（**`PendingIntent.FLAG_MUTABLE` が必須な箇所を厳守**）。
   - **特権補助フロー（`privileged` で Root/Shizuku 有効時任意）**：ユーザー同意のもと `pm install -r` 等でワンタップ更新（再起動後に更新完了通知＆古いAPKキャッシュ削除）。
   - **フォールバック導線**：サイドローディング制限・`PackageInstaller` 失敗時はエラーメッセージとともに **「ブラウザで GitHub Releases ページを開く」** ボタンを提示する。

## 2. 結合・非機能受け入れチェックリスト（構築・リリース検証用）
- [x] **ETL事前照合**：`Seo-4d696b75/station_database` の `out/main/`・`out/extra/` 実サンプルおよび `*.schema.json` とキー名・ポリライン形式・更新チェック手段の照合が完了していること（[01_station_db_mapping.md](01_station_db_mapping.md)）。
- [ ] **フレーバー安全性 & 秘匿情報**：有効5バリアントのみビルド可能で、禁止対象は**権限名・コンポーネント・依存クラス/パッケージ・Intentアクション文字列**とする（`scripts/verify_variants.sh` がマニフェスト権限allowlist、依存ツリー、Debug APK全種とRelease/AABのDEX文字列、成果物の鮮度を検査する）。具体的には `standard` 系に `libsu` / Shizukuクラス、`RECEIVE_BOOT_COMPLETED`、`android.intent.action.BOOT_COMPLETED`、`BootCompletedReceiver` がなく、`store` 系に `REQUEST_INSTALL_PACKAGES` がなく、全バリアントに `QUERY_ALL_PACKAGES` がなく、`foss` 系にGMS依存が一切なく、Google Maps APIキーなしでビルド可能であること。共通コード内の列挙子識別子（`StartTrigger.BOOT_COMPLETED`、`PrivilegeBackend.SHIZUKU_ONLY`）は能力そのものではないため対象外とする（改名は保存済み設定・バックアップ互換を壊すため行わない）。APIキーがGit管理外であること（CIで秘匿スキャン）。
- [ ] **16KBページサイズ互換**：全ネイティブライブラリ（MapLibre等）が16KBアラインメント済みで、16KB環境でクラッシュしないこと。
- [ ] **DB耐障害性・再現性**：`station_seed.db` が `out/main/` のみから構築され Room `identity_hash` 検証を通過し、決定的ビルド（固定 `updated_at`）になっていること。`station_id` / `line_id`（定常 `id`）＋ `source_code` が全テーブル・バックアップで整合し、`encoded_coords`（`\` 含む）が Room パラメータバインドで安全保存されること。スワップ時に旧 `-wal`/`-shm`/`-journal` 残留がなく、失敗時は旧DBへロールバックされ、破損・空の `station.db` はバックアップ/seedから復旧し、全DAO読み取りが読み書きロック（並行読み取り可）で保護され、`user.db` の記録が1件も失われないこと。`UserDao` 通常クエリに `WHERE is_deleted = 0` が徹底されていること。
- [ ] **ライセンス・高度な設定**：クレジット画面および `db_metadata.license_summary` に **`CC BY-SA 4.0`**・出典（`extra` 利用時は Wikipedia 含む）・免責が明記されていること。「高度な設定」3項目（`showArchivedAccessedStations` / `includeExtraDataset` / `showExtraClosedStations`）のグレーアウト制御と確認ダイアログが期待通り動作すること。
- [ ] **測位＆Pause安定性**：Pause時にFGSが終了せず測位Listenerのみ停止すること。`1000ms` 未満設定時のみ注記表示されること。指定駅接近アラートにヒステリシスと最小クールダウンが効くこと。
- [ ] **Android 17 準拠 & `location` 単独TTS検証**：Android 17 実機で **`location` 単独FGS（WIU保持時）で TTS が鳴るか検証済み** であること（不要なら `mediaPlayback` 削除）。必須で `location|mediaPlayback` とした場合、`BOOT_COMPLETED` 起動時に `FOREGROUND_SERVICE_TYPE_LOCATION` 単独でクラッシュせず起動すること。システムダークテーマ切替時に地図だけ強制反転しないこと。App Bubbles 小窓化で状態消失しないこと。バナー未許可時に通常通知へ自動フォールバックしないこと。
- [ ] **特権フォールバック**：KernelSU/APatchでファイルパスチェックに依存せずRoot判定でき、非Root環境やコマンド失敗時に落ちず標準設定フローへフォールバックすること。遅延ゼロ監視が画面消灯で停止し、`oom_score_adj` が安全復元されること。
- [ ] **Release R8 / ProGuard 検証**：Releaseビルドで Room / kotlinx.serialization / MapLibre / `libsu` / Shizuku AIDL / `InstallResultReceiver` が難読化・削除によってクラッシュしないこと。
- [ ] **Google Play Console 申告準備（`playStandardStore` 向け）**：API 37 対応の `ACCESS_FINE_LOCATION` / `ACCESS_BACKGROUND_LOCATION` / `location` Foreground Service の必須理由説明文・デモ動画が用意されていること。