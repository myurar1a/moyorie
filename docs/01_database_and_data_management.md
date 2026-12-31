# 01. データ層詳細設計（物理分離DB・更新スワップ・設定・移行）（確定版）

## 1. DB物理分離方針
マスタデータ更新時の安全性確保と将来のクラウド同期（Google連携）を見据え、SQLiteファイルを物理的に2つへ分離する（ともに `:core:database` モジュール内に配置）。
- **マスタDB (`station.db` / `StationDatabase`)**：読み取り主体（Read-Mostly）。**`JournalMode.TRUNCATE` を明示設定**し、更新時はステージングDBを構築してファイルごとアトミック置換する。
- **ユーザーDB (`user.db` / `UserDatabase`)**：読み書き用（Read/Write・WAL有効）。`station.db` への外部キー制約は張らず、バージョン間定常性が保証された有志DBの `id` を論理キー `station_id`（`TEXT`: `id.toString()`）として保持し、記録時スナップショット（駅名・路線名・座標）を併記してマスタ更新や廃駅消滅時でも履歴を消失させない。

## 2. マスタDB：`station.db` スキーマ
※APKビルド時に事前構築した `assets/db/station_seed.db` を同梱し、初回起動時はファイルコピーのみ（数十ms）で初期化する。**APKサイズ削減のため、シードDBは `out/main/` のみで生成する。**
※**重要（Room互換性・再現性）**：Room の `createFromAsset()` は内部の `room_master_table`（`identity_hash`）を厳密検証するため、外部手書きSQLではなく **Room スキーマJSONと完全一致させて生成し、検証テストを通す** こと。また、F-Droid の再現可能ビルド（Reproducible Build）配慮として、シードDB生成時の `updated_at` には固定値（対象データリリース時刻等）を使用する。
※実データ構造と1対1マッピングの詳細は [01_station_db_mapping.md](01_station_db_mapping.md) を参照。

### 2.1 `db_metadata`
| カラム | 型 | 制約 | 説明 |
| :--- | :--- | :--- | :--- |
| `id` | INTEGER | PK (固定値 `1`) | シングルトンID |
| `version_tag` | TEXT | NOT NULL | 例：`v20261225`（`main` データ版） |
| `extra_version_tag` | TEXT | NULL | `NULL`: `main` のみ / `vYYYYMMDD`: `extra` 込み |
| `source_repo` | TEXT | NOT NULL | `Seo-4d696b75/station_database` |
| `license_summary` | TEXT | NOT NULL | `CC BY-SA 4.0 (Seo-4d696b75/station_database)。出典: 駅データ.jp、【駅メモ！】駅の思い出、国土数値情報（`extra` 込み時は `wikipedia - 日本の廃止鉄道路線` を追加）。正確性は保証されず、生命・安全に関わる用途には使用できません。` |
| `station_count` | INTEGER | NOT NULL | 駅メモ収録駅数（`is_ekimemo_active = 1` 件数） |
| `extra_station_count` | INTEGER | NOT NULL DEFAULT 0 | `extra` 独自追加駅数（`is_ekimemo_active = 0` 件数） |
| `line_count` | INTEGER | NOT NULL | 路線数 |
| `updated_at` | INTEGER | NOT NULL | 端末内構築時刻（シード時は固定時刻） |

### 2.2 `lines`（路線マスタ）
| カラム | 型 | 制約 | 説明 |
| :--- | :--- | :--- | :--- |
| `line_id` | TEXT | PK | 路線ID（有志DB `id.toString()`、バージョン間定常） |
| `source_code` | TEXT | NOT NULL | 有志DBの路線コード（`code.toString()`、補助列） |
| `name` | TEXT | NOT NULL | 路線名 |
| `name_kana` | TEXT | NOT NULL | 読み仮名 |
| `company_name` | TEXT | NULL | 鉄道事業者名（`v{version}/src/company.csv` をベストエフォート取得し `company_code` で JOIN。失敗・欠損時は `NULL`） |
| `color_hex` | TEXT | NULL | 路線カラー（`#RRGGBB`。欠損時は `NULL` 保存し、描画時にライト `#546E7A` / ダーク `#90A4AE` へフォールバック） |
| `is_ekimemo_active` | INTEGER | NOT NULL DEFAULT 1 | `1`: `out/main/` 収録（駅メモ上有効） / `0`: `out/extra/` 独自追加（駅メモ未登録） |
| `active_station_count` | INTEGER | NOT NULL DEFAULT 0 | 達成率分母用キャッシュ（`out/main/` 基準で `!closed` 件数） |
| `sort_order` | INTEGER | NOT NULL DEFAULT 0 | 表示順（`line.json` 配列の0始まり順） |
| `name_formal` | TEXT | NULL | 路線正式名（`name` と同一時は上流で省略され `NULL`）。検索ランキング専用（docs/02 §5）。スキーマv2で追加（`MIGRATION_1_2`） |

### 2.3 `stations`（駅マスタ）
| カラム | 型 | 制約 | 説明 |
| :--- | :--- | :--- | :--- |
| `station_id` | TEXT | PK | 駅ID（有志DB `id.toString()`、論理キー・バージョン間定常） |
| `source_code` | TEXT | NOT NULL | 有志DBの駅コード（`code.toString()`、CSV解決・デバッグ用補助列） |
| `group_code` | TEXT | NULL | 乗換グループコード（将来互換用に列維持。実データ不在のため常に `NULL`） |
| `name` | TEXT | NOT NULL | 駅名 |
| `name_kana` | TEXT | NOT NULL | 読み仮名 |
| `search_text` | TEXT | NOT NULL | 正規化済み検索用文字列（`name`＋`original_name`＋`name_kana`） |
| `lat` | REAL | NOT NULL | 緯度（WGS84） |
| `lng` | REAL | NOT NULL | 経度（WGS84） |
| `prefecture_code` | INTEGER | NOT NULL | JIS都道府県コード（1〜47） |
| `is_ekimemo_active` | INTEGER | NOT NULL DEFAULT 1 | `1`: `out/main/` 収録（現実の廃駅385件含む・駅メモ上アクセス可能） / `0`: `out/extra/` 独自追加（駅メモ未登録・判定/ボロノイ/通知/達成率除外） |
| `is_real_closed` | INTEGER | NOT NULL DEFAULT 0 | `1`: 現実の廃駅（`closed == true`） |
| `primary_line_id` | TEXT | NOT NULL | 代表路線ID（登録順先頭 `lines[0]` に対応） |
| `primary_line_name` | TEXT | NOT NULL | 代表路線名キャッシュ |
| `line_count` | INTEGER | NOT NULL DEFAULT 1 | 所属路線数（「ほかN路線」表示用） |
| `ekimemo_attr` | TEXT | NULL | 駅メモ属性（`ECO` / `HEAT` / `COOL` / `UNKNOWN`、enum名で保存）。**表示目的に限り解禁**（駅アイコン色等。属性相性・スコア計算等のゲームロジックは対象外）。`NULL` = 未取込（`extra` 独自駅、またはスキーマv3以前に構築されたDB）で、`UNKNOWN`（main廃駅）とは区別する。スキーマv3で追加（`MIGRATION_2_3`） |
- インデックス：`idx_stations_active_coords(is_ekimemo_active, lat, lng)`, `idx_stations_search(search_text)`, `idx_stations_pref(prefecture_code, is_ekimemo_active)`

### 2.4 `station_lines`（駅×路線 多対多中間テーブル）
| カラム | 型 | 制約 | 説明 |
| :--- | :--- | :--- | :--- |
| `station_id` | TEXT | PK(複合) | `stations.station_id` |
| `line_id` | TEXT | PK(複合) | `lines.line_id` |
| `display_order` | INTEGER | NOT NULL | **`station.json` の `lines[]` 配列0始まり順**（`0` が代表路線） |
| `order_in_line` | INTEGER | NOT NULL DEFAULT 0 | 路線内での駅並び順（`line/{code}.json` の `station_list[]` 0始まり順） |
- インデックス：`idx_station_lines_line(line_id, order_in_line)`

### 2.5 `line_polylines`（MapLibre自前鉄道路線用）
| カラム | 型 | 制約 | 説明 |
| :--- | :--- | :--- | :--- |
| `id` | INTEGER | PK AUTOINCREMENT | 行ID |
| `line_id` | TEXT | NOT NULL | `lines.line_id`（ポリライン欠損の廃線2路線は行0件を正常系として許容） |
| `segment_index` | INTEGER | NOT NULL | 分岐区間番号（`features[]` 0始まり順） |
| `encoded_coords` | TEXT | NOT NULL | Google Encoded Polyline形式（`\` を含むため必ずRoomパラメータバインドで保存） |
| `min_lat`, `max_lat`, `min_lng`, `max_lng` | REAL | NOT NULL | 可視領域カリング用バウンディングボックス（セグメント単位で算出） |
- インデックス：`idx_polylines_bbox(min_lat, max_lat, min_lng, max_lng)`

## 3. ユーザーDB：`user.db` スキーマ

### 3.1 `station_accesses`（アクセス済み駅記録）
| カラム | 型 | 制約 | 説明 |
| :--- | :--- | :--- | :--- |
| `station_id` | TEXT | PK | 論理キー（有志DB `id.toString()`） |
| `first_accessed_at` | INTEGER | NOT NULL | 初回アクセス日時（Epoch millis）。`0` = 日時不明（日時なしCSV取込） |
| `last_accessed_at` | INTEGER | NOT NULL | 最終アクセス日時。`0` = 日時不明 |
| `access_count` | INTEGER | NOT NULL DEFAULT 1 | アクセス回数 |
| `access_source` | INTEGER | NOT NULL | `0`: 自動測位 / `1`: 手動 / `2`: JSON復元 / `3`: CSV移行 |
| `station_name_snapshot` | TEXT | NOT NULL | 記録時の駅名 |
| `line_name_snapshot` | TEXT | NOT NULL | 記録時の代表路線名 |
| `lat_snapshot` | REAL | NOT NULL | 記録時緯度 |
| `lng_snapshot` | REAL | NOT NULL | 記録時経度 |
| `updated_at` | INTEGER | NOT NULL | 更新時刻（将来クラウド同期用） |
| `is_deleted` | INTEGER | NOT NULL DEFAULT 0 | `0`: 有効 / `1`: 削除済（将来クラウド同期用） |
- インデックス：`idx_accesses_active(is_deleted, last_accessed_at)`

#### 3.1.1 `station_access_months`（月次アクセス記録・赤新/黄新/今日新の推定基盤、user.db v2）
| カラム | 型 | 制約 | 説明 |
| :--- | :--- | :--- | :--- |
| `station_id` | TEXT | PK(複合) | 論理キー |
| `year_month` | TEXT | PK(複合) | アクセスした年月（`yyyy-MM`、Asia/Tokyo固定） |
| `first_accessed_at` | INTEGER | NOT NULL | その月の初回アクセス日時（Epoch millis、常に正） |
| `access_count` | INTEGER | NOT NULL DEFAULT 1 | その月のアクセス回数 |
| `is_inferred` | INTEGER | NOT NULL DEFAULT 0 | `1`: `station_accesses` の初回/最終日時から推定生成した行（中間月は不明で欠落） |
| `is_deleted` | INTEGER | NOT NULL DEFAULT 0 | 親の `station_accesses` と連動する論理削除 |
- インデックス：`idx_access_months_active(is_deleted, year_month)`
- 赤新（初回）・黄新（今月初回）・今日新（今日初回）は **moyorie自身の記録に基づく推定**であり、ゲーム側の記録（再接続アクセス等 moyorie が観測できない事象）とは異なり得る。分類は `core:model` の `NewStationClassifier`（Asia/Tokyo固定、`0` = 日時不明）が担う。日時不明の駅は黄新/赤新に数えず、月次行も持たない。
- v1→v2マイグレーション（`UserDatabase.MIGRATION_1_2`）：既存行から初月・最終月の最大2行を `is_inferred = 1` で生成する（日時 `0` の行は生成しない。同月なら1行に総回数、月が分かれれば各1回）。論理削除済みアクセスの月次行も `is_deleted = 1` で生成し、通常クエリの `WHERE is_deleted = 0` 規約を月次にも適用する。
- 記録（`upsertAccess` / `recordManualAccess`）はアクセス行と月次行を単一トランザクションで更新し、記録前状態から分類した `NewStationEvent`（RED/YELLOW/TODAY/NONE）を返す。削除は月次行も論理削除し、復活時はその月の行を初期化して再生成する（消えた他月は復活しない）。今月集計（`getMonthlyAccessSummary`）は月次行と `first_accessed_at` から算出し、推定行も「その月にアクセスがあった」事実として数えるが、日時不明（`first_accessed_at = 0`）は赤新/黄新から除外する。

### 3.2 `target_stations`（指定駅・接近アラート対象）
| カラム | 型 | 制約 | 説明 |
| :--- | :--- | :--- | :--- |
| `station_id` | TEXT | PK | 論理キー（有志DB `id.toString()`） |
| `alert_enabled` | INTEGER | NOT NULL DEFAULT 1 | アラート有効フラグ |
| `alert_radius_meters` | INTEGER | NULL | 個別通知半径（`NULL` 時は全体設定使用） |
| `memo` | TEXT | NULL | ユーザーメモ |
| `station_name_snapshot`, `lat_snapshot`, `lng_snapshot` | TEXT/REAL | NOT NULL | スナップショット |
| `created_at`, `updated_at` | INTEGER | NOT NULL | 作成・更新日時 |
| `is_deleted` | INTEGER | NOT NULL DEFAULT 0 | 論理削除フラグ |

### 3.3 論理削除カラム（`is_deleted` / `updated_at`）の通常DAO規約
1. **通常系クエリの絶対規約**：`UserDao` における通常機能（地図ピン、達成率、検索、履歴一覧、指定駅監視、JSONエクスポート）の全 `SELECT` / `COUNT` クエリには、**例外なく `WHERE is_deleted = 0` を必須**とする（`is_deleted = 1` の参照は将来のクラウド差分同期専用DAOメソッドのみ）。
2. **`station_accesses` Upsert ルール（復活時は新規初期化）**：
   - 既存なし、または `existing.is_deleted == 1`：`is_deleted = 0`, `first_accessed_at = eventTimestampMs`, `last_accessed_at = eventTimestampMs`, `access_count = importedCountOrOne`（通常`1`）, `access_source = newSource`, 全スナップショット上書き、`updated_at = now`。
   - `existing.is_deleted == 0`：`first_accessed_at` / `access_source` 維持（※JSON/CSVマージ時はより古い `first_accessed_at` を採用）、`last_accessed_at = max(existing, event)`、`access_count += 1`（マージ時は`max`または合算）、スナップショット更新、`updated_at = now`。
   - `eventTimestampMs == 0`（日時不明）はセンチネルとして全ての min/max 比較から除外し、既知の日時を上書きしない。月次行は書かない。アクセス行と月次行の更新・削除連動は §3.1.1 のとおり単一トランザクションで行う。
3. **`target_stations` Upsert ルール**：
   - `existing.is_deleted == 1` の場合は、`is_deleted = 0`, `created_at = now`, `updated_at = now`, `alert_enabled = true`, 新しい半径・メモ・スナップショットで完全初期化して復活させる。

### 3.4 `track_points`（移動記録・GPSログ：オプション）
| カラム | 型 | 制約 | 説明 |
| :--- | :--- | :--- | :--- |
| `id` | INTEGER | PK AUTOINCREMENT | レコードID |
| `session_id` | TEXT | NOT NULL | 測位セッションUUID |
| `recorded_at` | INTEGER | NOT NULL | 測位日時（Epoch millis） |
| `lat`, `lng`, `accuracy_meters` | REAL | NOT NULL | 座標・精度(m) |
| `speed_mps` | REAL | NULL | 速度(m/s) |
| `nearest_station_id` | TEXT | NULL | 時点最寄り駅ID |
- インデックス：`idx_track_recorded_at(recorded_at)`, `idx_track_session(session_id, recorded_at)`

#### 容量上限・自動削除 & `VACUUM` 実行管理
- 容量判定は DBファイル全体ではなく **`track_points` テーブルの推定使用量のみ**（1行＋インデックス2本 ≒ `128L` バイト定数 × `COUNT(*)`）で算出する。
- 保存期間超過（`recorded_at < now - retentionDays * 86_400_000L`）または容量超過（`estimatedBytes > maxSizeMb * 1024 * 1024`）時に古いレコードからバッチ削除（容量超過時は目標の90%まで余裕を持って削除）。
- 削除行数 `deletedRows` を `DeviceLocalState.pendingVacuumDeletedTrackCount` に加算し、以下トリガーで `VACUUM` を実行後、`pendingVacuumDeletedTrackCount = 0`・`lastTrackVacuumAtMs = now` にリセットする：
  1. **通常自動トリガー（`>= 10_000` 件）**：`TrackingState` が `Stopped` / `Paused` へ遷移直後、またはアプリ起動直後アイドル時（`!= Running`）に `Dispatchers.IO` で非同期実行。
  2. **常時稼働向け強制トリガー（`>= 50_000` 件）**：`Running` 中でも書き込みバッファを一時メモリキューへ退避した上で `UserDatabase` 排他ロック取得後に実行し、完了後にキューをフラッシュ。
  3. **手動一括削除直後（`deletedRows >= 1_000` 件）**：同一非同期タスク内でプログレス表示のまま即座に `VACUUM` 完了。

## 4. 駅DBオンライン更新ETL & 安全スワッププロトコル
> **【実装前必須ゲート：完了済み】**
> [01_station_db_mapping.md](01_station_db_mapping.md) にて `Seo-4d696b75/station_database` の `out/main/`・`out/extra/` 実サンプルおよび `*.schema.json` を照合確定済み。

1. `raw.githubusercontent.com` から更新メタ情報を取得（`ETag` / `If-None-Match` 対応、固有 `User-Agent` 付与）し、`db_metadata.version_tag`（`includeExtraDataset == true` 時は `extra_version_tag` も）と比較：
   - 通常：`https://raw.githubusercontent.com/Seo-4d696b75/station_database/main/latest_info.json`
   - `extra` 有効時：`https://raw.githubusercontent.com/Seo-4d696b75/station_database/main/latest_info.extra.json`
2. 更新がある場合、タグ固定URLから `json.zip` を `OkHttp` でストリーミング受信し、`ZipInputStream` で `json/` 配下の必要ファイル（`json/station.json`, `json/line.json`, `json/line/*.json`, `json/polyline/*.json`）のみ展開・変換（`json/tree.json` 等は無視）：
   - **正本（`out/main/`）**：`https://raw.githubusercontent.com/Seo-4d696b75/station_database/v{version}/out/main/json.zip`（`is_ekimemo_active = 1`、`active_station_count` は `out/main/` 基準で `!it.closed` を集計）
   - **`extra` 有効時（案B確定：`main` + `extra` 2本取得）**：同バージョンの `https://raw.githubusercontent.com/Seo-4d696b75/station_database/v{version}/out/extra/json.zip` も取得し、**`extra == true` の駅・路線・該当ポリラインのみを追加取込**（`is_ekimemo_active = 0`。判定は必ず `closed` ではなく `extra` フラグを使用。`out/main/` 側の `primary_line_id`・`active_station_count`・`line_count` は変更しない。詳細は [01_station_db_mapping.md](01_station_db_mapping.md) §6.6）。
   - 併せて `https://raw.githubusercontent.com/Seo-4d696b75/station_database/v{version}/src/company.csv` をベストエフォート取得し `company_code` で JOIN（失敗時は `NULL`）。
   - 駅メモ属性 `attr` は同一ZIP内のフィールドで、新規通信・新規出典なしに取り込む。ホワイトリスト検証（`eco` / `heat` / `cool` / `unknown` のみ採用、未知値・欠損は `NULL`）し、`out/main/` の駅のみ `ekimemo_attr` へ保存する。`extra` 独自駅は常に `NULL`。
   - **属性カバレッジと同一バージョン強制再取得**：スキーマv2以前のDB（同梱seed含む）をv3へマイグレーションした直後は全駅 `ekimemo_attr = NULL` で、通常の更新フローは同一バージョンの再取得をスキップする。`StationDatabaseHolder.getEkimemoAttrCoverage()` の `needsSameVersionRefetch`（有効駅あり・属性あり0件）が真のときだけ、UIは明示操作による同一バージョン再取得（`StationDbEtlClient.downloadAndBuildStagingDb(forceRedownload = true)` → `swapFromStaging`）を提示してよい。自動ダウンロードはしない（通信同意）。未取得の間、属性表示は通常色へフォールバックする。
3. テンポラリ `station_staging.db` へバッチトランザクション（`encoded_coords` 含め Room パラメータバインド必須）でインポート＆インデックス作成（`room_master_table` 含め Room スキーマ一致）。
4. `stations > 0`, `lines > 0`, `PRAGMA quick_check == "ok"` を検証。
5. `StationDatabaseHolder` による読み書きロック排他制御（`:core:common` の `ReadWriteMutex`。**DAO読み取りは並行実行可・ネスト可**、初期化/スワップ/クローズは書込ロックで直列化）：
   - ETL（ダウンロード〜staging構築）自体もクライアント内Mutexで直列化し、固定stagingパスの競合を防ぐ。同一バージョンの再構築はメモリキャッシュから行いZIPを再取得しない。
   - スワップは書込ロック内で staging検証（件数・メタデータ・`quick_check`）→ 現行DBクローズ → 旧サイドカー（`-wal`/`-shm`/`-journal`）削除 → 現行ファイルを `station.db.bak` へ退避 → stagingをリネーム設置（別ファイルシステム時は同一ディレクトリ内テンポラリへコピーしてからリネームし、現行ファイルを直接上書きコピーしない）→ 新ファイルを開いて再検証 → バックアップ削除 → `stationDataVersion` 発行、の順で行う。設置後の失敗はバックアップからロールバックして旧DBを再オープンし、Holderを使用可能な状態に保つ。検証に落ちた新ファイルは `station.db.corrupt` へ隔離する。
   - 初期化は遅延実行（初回読み取り/スワップ時）で、現行ファイルの検証に失敗した場合は隔離のうえ `station.db.bak` → 同梱seedの順に復旧する。空ファイル・破損ファイルのまま空DBとして運用しない。
   - `latest_info` のETagは、対応バージョンの構築成功後にのみ確定・永続化する（確認時点で確定するとダウンロード失敗が次回「更新なし」に化けるため）。

## 5. DataStore 分離設計
バックアップ対象の `AppSettings` と、端末ローカル一時UI・内部状態の `DeviceLocalState` を別ファイルに分離する。

### 5.1 `AppSettings`（JSONバックアップ対象）
- **測位・記録**：`minIntervalMs: Long` (`3000L`, 許容 `200L..300_000L`), `minDistanceMeters: Float` (`0f`, 下限 `0f`), `autoFillEnabled` (`true`), `autoFillAllowWarp` (`true`), `autoFillMaxAccuracyMeters` (`100f`), `trackLogEnabled` (`false`), `trackLogMinIntervalMs` (`5000L`), `trackLogSyncIntervalWithLocation` (`false`。ON時は移動記録の最小間隔を測位間隔 `minIntervalMs` と同一化し、実効間隔として記録判定に使う。最小距離・誤差フィルタは別設定のまま), `trackLogMinDistanceMeters` (`20f`), `trackLogAccuracyFilterMeters` (`100f`), `trackRetentionDays` (`30` / `-1`無制限), `trackMaxSizeMb` (`50` / `-1`無制限)
- **計算・抽出**：`distanceMode` (`SIMPLE_APPROX` / `GEODESIC_VINCENTY`), `nearbyLimitType` (`COUNT` / `RADIUS` / `BOTH`), `nearbyStationCount` (`12`), `nearbyRadiusKm` (`10.0`)
- **高度な設定（参考表示・拡張データ）**：`showArchivedAccessedStations` (`false`), `includeExtraDataset` (`false`), `showExtraClosedStations` (`false`)（UI制御は `docs/04` §4 参照）
- **地図・外観**：`mapEngine` (`MAPLIBRE` / `GOOGLE_MAPS`), `lightStyleUrl`, `darkStyleUrl`（MapLibreダーク既定はFiord）, `themeMode` (`SYSTEM` / `LIGHT` / `DARK`), `showVoronoi` (`true`), `showRadarCircles` (`false`。Phase 4.5で既定OFFへ変更), `showLinePolylines` (`true`)
- **通知・TTS・オーバーレイ**：`reNotifyCooldownMinutes` (`5`。クールダウン。リマインダ通知詳細画面内に置くが値はリマインダ通知間隔と独立), `reNotifyMode` (`FIXED` / `RANDOM` / `OFF`、既定 `FIXED`), `reNotifyFixedMinutes` (`5`), `reNotifyRandomMinMinutes` (`3`), `reNotifyRandomMaxMinutes` (`8`), `reNotifyWithBannerAndTts` (`false`), `vibrationPattern` (`DOUBLE` 既定。`NONE` / `SHORT` / `DOUBLE` / `LONG` / `TRIPLE`)、バイブ繰り返し回数（2〜5回、既定2回）, `distinctAccessNotification` (`true`), `defaultTargetRadiusMeters` (`500`), `ttsEnabled` (`false`), `ttsTargetFilter` (`TtsTargetFilter.ALL` / `UNACCESSED_ONLY` / `TARGET_ONLY`), `ttsAlwaysReadTargetAlert` (`true`), `ttsPreferKana` (`true`), `ttsSpeechRate` (`1.0f`), `bannerOverlayEnabled` (`true`), `bannerDurationSec` (`5`)、バナー背景色（文字色は自動決定、プレビュー付き。バナー詳細画面に集約）, `miniHudEnabled` (`false`), `miniHudAlpha` (`0.85f`), `miniHudTapAction` (`OPEN_APP` / `EXPAND_RADAR` / `EXPAND_MAPLIBRE`), `suppressWhenTargetAppForeground` (`true`), `targetAppPackages` (`Set<String>`)
- **特権（`privileged`のみ）**：`privilegeBackend` (`AUTO` / `ROOT_ONLY` / `SHIZUKU_ONLY` / `DISABLED`), `autoStartOnBoot` (`false`), `lmkdProtectionEnabled` (`false`), `realtimeForegroundMonitor` (`false`), `wifiScanThrottleDisabled` (`false`), `stationaryThrottleDisabled` (`false`)
- **自己更新（`direct`のみ）**：`autoCheckAppUpdates` (`true`), `dismissedUpdateVersionCode` (`0`)

### 5.2 `DeviceLocalState`（`DeviceLocalStateDataSource` / `device_local_state.preferences_pb`・バックアップ対象外）
| キー名 | 型 | デフォルト値 | 意味 |
| :--- | :--- | :--- | :--- |
| `miniHudAnchorEdge` | `HudAnchorEdge` (`START` / `END`) | `END` | 左右吸着端 |
| `miniHudPosXRatio` | `Float` (`0.0f..1.0f`) | `1.0f` | 安全領域幅に対する水平比率 |
| `miniHudPosYRatio` | `Float` (`0.0f..1.0f`) | `0.25f` | 安全領域高さに対する垂直比率 |
| `miniHudCollapsed` | `Boolean` | `false` | 折りたたみ状態 |
| `pendingVacuumDeletedTrackCount` | `Int` | `0` | 前回 `VACUUM` 以降の削除累計件数（完了時は観測値の減算で消費し、実行中の加算を失わない） |
| `lastTrackVacuumAtMs` | `Long` | `0L` | 最終 `VACUUM` 実行日時（Epoch millis） |
| `stationDbMainEtag` / `stationDbMainEtagVersionTag` | `String?` | `null` | `latest_info.json` のETagと対応バージョンタグ（構築成功後に保存） |
| `stationDbExtraEtag` / `stationDbExtraEtagVersionTag` | `String?` | `null` | `latest_info.extra.json` のETagと対応バージョンタグ（同上） |

## 6. 一括JSONバックアップ & 汎用CSVインポート
### 6.1 一括JSONバックアップ（`moyorie_backup_v1.json`）
- 対象：`accesses`（`is_deleted = 0` のみ・主キー `station_id`）、`targets`（`is_deleted = 0` のみ・主キー `station_id`）、`access_months`（`is_deleted = 0` のみ・複合キー `station_id` + `year_month`）、`settings`（`AppSettings`）＋ `backup_schema_version = 1`, `station_db_version`, `exported_at_epoch_ms`。（移動記録 `track_points` および `DeviceLocalState` は対象外）。
- `access_months` はスキーマv1のまま追加したキーであり、旧アプリは未知キーとして無視して読める。`access_months` のない旧バックアップの復元時は、各アクセスの初回/最終日時から月次行を推定生成する（§3.1.1）。
- リストア時は「マージ（古い初回日時・新しい最終日時・多い回数採用）」と「上書き復元」を選択可。マージ時の月次は union（`first_accessed_at` は小さい方、`access_count` は大きい方、`is_inferred` は両方推定のときだけ維持）。未知キーは無視（`ignoreUnknownKeys = true`）。

### 6.2 汎用CSVインポート（`CsvStationImporter`）
- UTF-8（BOM有無）および Shift_JIS（CP932）自動判別。
- 先頭5行プレビュー上で柔軟な列マッピングUI（`駅ID`, `駅コード`, `駅名`, `路線名`, `緯度`, `経度`, `アクセス日時`, `アクセス回数`）。
- 駅名解決パイプライン：①`station_id` 一致 → ②`source_code`（駅コード）一致 → ③正規化 `駅名` 一致 → ④`路線名` 部分一致／`緯度・経度` 最近傍（1km以内）→ ⑤未解決複数候補は「要確認UI」へ分離。
- アクセス日時列は `yyyy/MM/dd`・`yyyy-MM-dd`・`yyyy.MM.dd`・`yyyyMMdd`・`yyyy年M月d日`（いずれも `HH:mm[:ss]` 付き可、Asia/Tokyo解釈）、ISO-8601（オフセット/`Z`付き）、epoch millis / 10桁epoch秒を受け付ける。日時なし・解釈不能な行は取込日時で埋めず「日時不明」（`first_accessed_at = last_accessed_at = 0`、月次行なし）として取り込む。同一駅の複数行が異なる月にまたがる場合は月次行を各月生成する。
- ドライランプレビュー後に単一トランザクションで保存（Upsertは3.3規約に従う）。取込結果には赤新/黄新/今日新の駅数と日時不明件数の内訳を含める。