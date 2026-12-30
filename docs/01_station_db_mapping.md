# 01-補足. `Seo-4d696b75/station_database` 構造調査・マッピング確定仕様

> 本ドキュメントは [docs/01_database_and_data_management.md](01_database_and_data_management.md) §4【実装前必須ゲート】の調査結果（Phase 0 および Phase 0-b `out/extra/` 調査）です。
> 調査対象リポジトリ：`Seo-4d696b75/station_database`（ブランチ `main` / 最新タグ **`v20261225`** / コミット `33ecb1e208` / `2026-12-25` リリース）
> 調査対象データセット：**`out/main/`**（§0〜§5）および **`out/extra/`**（§6 Phase 0-b）。

> [!IMPORTANT]
> **設計確定サマリー（反映済み）**
> - 主キー・論理キーはバージョン間定常性のある **`id`（`TEXT`: `id.toString()`）** を採用し、カラム名を `station_id` / `line_id`（`primary_line_id` / `nearest_station_id` 等）へ統一。マスタのみ補助列 `source_code`（`TEXT`: `code.toString()`）を保持。
> - ライセンス表記は `LICENSE.md` に準拠し **`CC BY-SA 4.0`** を採用。
> - 取得形式は `.tar.gz` ではなくタグ固定 `out/main/json.zip`（および `extra` 有効時の `out/extra/json.zip`）＋ `ZipInputStream`。
> - `company_name` はタグ固定 `v{version}/src/company.csv` をベストエフォート取得して `company_code` で JOIN（失敗・欠損時は `NULL`）。
> - `is_ekimemo_active` は **`1`: `out/main/` 収録（現実の廃駅385件含む） / `0`: `out/extra/` 独自追加（駅メモ未登録）**。
> - APK同梱シードDB（`assets/db/station_seed.db`）は **`out/main/` のみ** で生成。

---

## 0. リポジトリ構成・ライセンス・出典サマリー

### 0.1 `out/main/` 配下のファイル一覧
| パス | サイズ / 件数 | `json.zip` 同梱 | `csv.zip` 同梱 | 対応スキーマ (`out/main/schema/`) | 用途 |
| :--- | :--- | :---: | :---: | :--- | :--- |
| `out/main/station.json` | 4,924,820 B（9,372駅） | ○ (`json/station.json`) | - | `station.schema.json` | 全駅一覧 |
| `out/main/line.json` | 122,453 B（636路線） | ○ (`json/line.json`) | - | `line.schema.json` | 全路線一覧 |
| `out/main/line/*.json` | 636 ファイル | ○ (`json/line/*.json`) | - | `line_detail.schema.json` | 路線別登録駅リスト（並び順・`numbering` 含む） |
| `out/main/polyline/*.json` | 634 ファイル（**2路線欠損**） | ○ (`json/polyline/*.json`) | - | `polyline.schema.json` | 路線ポリライン（GeoJSON `FeatureCollection`） |
| `out/main/tree.json` / `tree/` | 845,052 B + 分割 | `tree.json` のみ○ | - | `tree.schema.json` / `tree_segment.schema.json` | k-d木（`:core:engine` で自前構築するため不使用） |
| `out/main/delaunay.json` | 1,215,017 B | - | - | `delaunay.schema.json` | ドロネー隣接定義（不使用） |
| `out/main/station.csv` | 1,231,905 B（9,372行） | - | ○ | - | 駅一覧CSV（`lines`/`voronoi` 非収録） |
| `out/main/line.csv` | 66,989 B（636行） | - | ○ | - | 路線一覧CSV |
| `out/main/register.csv` | 235,227 B（11,106行） | - | ○ | - | 駅×路線登録順CSV（`station_code,line_code,index,numbering`） |
| `out/main/json.zip` | 5,572,906 B | - | - | - | JSON一括アーカイブ（**内部は `json/` プレフィックス配下**） |
| `out/main/csv.zip` | 491,404 B | - | - | - | CSV一括アーカイブ |
| `out/main/schema/*.schema.json` | 7 ファイル | - | - | - | TypeScript型から自動生成された厳密JSON Schema |

※`json.zip` の全1,277エントリ（ディレクトリ含む）は `src/zip.sh` により **`json/` 配下**（例：`json/station.json`, `json/line.json`, `json/line/11101.json`, `json/polyline/1002.json`）に格納されている。
※欠損値の表現規則（公式Wiki `data.md` 準拠）：JSONでは `"key": null` またはキー省略（`undefined`）、CSVでは文字列 `"NULL"`。実データ（`v20261225`）では任意項目は `null` ではなく**キー省略**で表現されている。

### 0.2 ライセンス・免責事項（重要：表記不一致あり）
- **`LICENSE.md`（`@version 2021/09/08 @author Seo-4d696b75`）**：**クリエイティブ・コモンズ 表示 - 継承 4.0 国際（CC BY-SA 4.0）**
- **`README.md` フッター**：**クリエイティブ・コモンズ 表示 4.0 国際（CC BY 4.0）**
- GitHub API の `license.spdx_id`：`NOASSERTION`
- **適用限界警告・免責**（`LICENSE.md`）：正確性・最新性の保証なし。生命・安全に関わる用途への適用禁止。
- 主な出典（`README.md` 記載）：駅データ.jp（独自更新）、【駅メモ！】駅の思い出、国土数値情報ダウンロードサービス（鉄道2008/2017年度版・ポリラインのみ）。

> **確定方針**：`LICENSE.md` に合わせ **`CC BY-SA 4.0`** を採用し、`db_metadata.license_summary` およびアプリ内クレジットに明記する。出典（駅データ.jp、【駅メモ！】駅の思い出、国土数値情報、`extra` 利用時は `wikipedia - 日本の廃止鉄道路線`）および免責（正確性非保証・生命安全用途禁止）を必ず併記する。

---

## 1. 最新バージョン・更新確認手段とアーカイブ取得URL

### 1.1 低コスト・レート制限回避の推奨手法
GitHub REST API（`api.github.com/repos/.../releases/latest` 等）は未認証で **60 req/hr/IP** のレート制限に引っかかりやすいため、**`raw.githubusercontent.com`（Fastly CDN 配信・APIレート制限非計上・`ETag` 対応）を直接参照する**。

| 用途 | 推奨URL | サイズ / 実測ヘッダ |
| :--- | :--- | :--- |
| **更新確認（最小コスト）** | `https://raw.githubusercontent.com/Seo-4d696b75/station_database/main/latest_info.json` | **45 B** / `cache-control: max-age=300`, `etag` あり, `x-cache: HIT` |
| **本体取得（タグ固定推奨）** | `https://raw.githubusercontent.com/Seo-4d696b75/station_database/v{version}/out/main/json.zip` | **約 5.57 MB**（`v20261225` 実測 `5,572,906 B`, HTTP 200, `etag` 同一確認済） |
| 本体取得（`main` 最新・非推奨） | `https://raw.githubusercontent.com/Seo-4d696b75/station_database/main/out/main/json.zip` | 確認〜取得間に更新が入る競合リスクがあるため、タグ固定URLを優先 |

`latest_info.json` の実サンプル（`v20261225`）：
```json
{
  "version": 20261225,
  "size": 5572906
}
```

| キー | 型 | 意味 |
| :--- | :--- | :--- |
| `version` | `integer` | データ更新日（`yyyyMMdd` 形式）。Gitタグ・Release名 **`v{version}`** に対応 |
| `size` | `integer` | `out/main/json.zip` のバイトサイズ（実測値 `5,572,906` と完全一致） |

### 1.2 更新確認プロトコル（推奨）
1. `GET .../main/latest_info.json` を送信（任意で前回 `ETag` を `If-None-Match` 付与し、`304 Not Modified` なら即終了）。
   - ※`User-Agent: Moyorie/<appVer> (...)` を明示設定。
2. `version` を `"v$version"`（例：`"v20261225"`）へ整形し、`db_metadata.version_tag` と比較。
3. 新規バージョンの場合、`https://raw.githubusercontent.com/Seo-4d696b75/station_database/v{version}/out/main/json.zip` を `OkHttp` でストリーミング受信し、`ZipInputStream` で以下のみ展開・パース（ディスク全展開不要、`json/tree.json` は無視）：
   - `json/station.json`
   - `json/line.json`
   - `json/line/{code}.json`
   - `json/polyline/{code}.json`
4. ※GitHub Releases にはバイナリアセット（`assets`）は添付されていない（全リリースで `assets: []`）。
5. ※**`docs/01` §4 反映済**：`docs/01` の `.tar.gz` 方式は廃止し、`out/main/json.zip`（5.57 MB）＋ `ZipInputStream` 方式へ統一済み。
6. 鉄道事業者名の補完用として、タグ固定 `https://raw.githubusercontent.com/Seo-4d696b75/station_database/v{version}/src/company.csv` をベストエフォート取得し、`company_code` で JOIN する（取得失敗・コード欠損時は `NULL`）。

---

## 2. 実データのキー名・型・サンプル（`*.schema.json` 照合済み）

### 2.1 `json/station.json`（スキーマ：`station.schema.json`）
配列形式（`v20261225`：9,372件、`additionalProperties: false`）。

| キー名 | JSON型 | 必須 | 制約 / 形式 | 実データ統計 (`v20261225`) / 備考 |
| :--- | :--- | :---: | :--- | :--- |
| `code` | `integer` | ○ | `100000..9999999` | 全9,372件ユニーク（`100201..9992903`）。**バージョン間で一貫性非保証** |
| `id` | `integer` | ○ | `>= 1` | 全9,372件ユニーク（`1..9420`）。**バージョン間で一貫性保証**（駅メモ公式URLの駅ID） |
| `name` | `string` | ○ | `minLength: 1` | 全9,372件ユニーク。同名回避の接尾語付き（例：`福島(福島)`） |
| `original_name` | `string` | ○ | `minLength: 1` | 8,807種ユニーク。`name != original_name` は **1,003駅** |
| `name_kana` | `string` | ○ | `^[\p{sc=Hiragana}ー・\p{gc=P}\s]+$` | カタカナ混入 **0件** |
| `closed` | `boolean` | ○ | `true` / `false` | `false`: **8,987件** / `true`: **385件**（廃駅）※2026-11-05にnullable削除済 |
| `lat` | `number` | ○ | `(26, 45.8)` | 小数点以下最大6桁（`26.193289..45.416995`） |
| `lng` | `number` | ○ | `(127.5, 146.2)` | 小数点以下最大6桁（`127.652214..145.597234`） |
| `prefecture` | `integer` | ○ | `1..47` | JIS X 0401 都道府県コード（全47都道府県収録） |
| `lines` | `integer[]` | ○ | `minItems: 1`, `uniqueItems: true`, 要素 `1000..99999` | 1駅あたり1〜14路線（1路線: 8,201 / 2路線: 860 / 3路線以上: 311） |
| `attr` | `string` | ○ | `"eco" \| "heat" \| "cool" \| "unknown"` | `eco`: 2,967 / `heat`: 3,016 / `cool`: 3,004 / `unknown`: 385（`closed=true` と必要十分） |
| `postal_code` | `string` | ○ | `^[0-9]{3}-[0-9]{4}$` | 欠損0件（独自データ・品質非保証） |
| `address` | `string` | ○ | `minLength: 1` | 欠損0件（独自データ・粒度混在あり） |
| `open_date` | `string \| null` | × | `^[0-9]{4}-[0-9]{2}-[0-9]{2}$` | 604件のみ存在（他はキー省略） |
| `closed_date` | `string \| null` | × | `^[0-9]{4}-[0-9]{2}-[0-9]{2}$` | `closed=true` のうち **316件のみ**存在（69件欠損）。現役駅での出現は0件 |
| `voronoi` | `object` | ○ | GeoJSON `Feature` (`Polygon` / `LineString`) | `Polygon`: 9,354 / `LineString`: 18（外周未閉塞） |

実サンプル（`station.json[0]`、`voronoi.geometry.coordinates` のみ省略）：
```json
{
  "code": 1110101,
  "id": 1,
  "name": "函館",
  "original_name": "函館",
  "name_kana": "はこだて",
  "closed": false,
  "lat": 41.773709,
  "lng": 140.726413,
  "prefecture": 1,
  "lines": [11101, 11119],
  "attr": "eco",
  "postal_code": "040-0063",
  "address": "北海道函館市若松町１２-１３",
  "open_date": "1902-12-10",
  "voronoi": {
    "type": "Feature",
    "geometry": { "type": "Polygon", "coordinates": [ [ "...9頂点 [lng, lat]..." ] ] },
    "properties": {}
  }
}
```

### 2.2 `json/line.json`（スキーマ：`line.schema.json`）
配列形式（`v20261225`：636件、`additionalProperties: false`）。

| キー名 | JSON型 | 必須 | 制約 / 形式 | 実データ統計 (`v20261225`) / 備考 |
| :--- | :--- | :---: | :--- | :--- |
| `code` | `integer` | ○ | `1000..99999` | 全636件ユニーク。**バージョン間で一貫性非保証** |
| `id` | `integer` | ○ | `>= 1` | 全636件ユニーク（`1..637`）。**バージョン間で一貫性保証** |
| `name` | `string` | ○ | `minLength: 1` | 駅メモでの路線名（重複なし） |
| `name_kana` | `string` | ○ | `^[\p{sc=Hiragana}ー・\p{gc=P}\s]+$` | かな表記 |
| `name_formal` | `string \| null` | × | `minLength: 1` | 156件のみ存在（`name` と同一時は省略） |
| `station_size` | `integer` | ○ | `>= 1` | `line/{code}.json` の `station_list.size` と全636路線で完全一致 |
| `company_code` | `integer \| null` | × | `>= 0` | 632件存在（**4路線欠損**）。独自データ。名称は `src/company.csv` に別在（`json.zip` 非同梱） |
| `closed` | `boolean` | ○ | `true` / `false` | `false`: **602件** / `true`: **34件**（廃線） |
| `color` | `string \| null` | × | `^#[0-9A-F]{6}$` | **427件のみ**存在（**209件欠損**：現役180・廃線29）。全件大文字6桁HEX |
| `symbol` | `string \| null` | × | `minLength: 1` | 328件のみ存在（路線記号・独自データ） |
| `closed_date` | `string \| null` | × | `^[0-9]{4}-[0-9]{2}-[0-9]{2}$` | `closed=true` のうち **32件のみ**存在（2路線欠損：`鉄道院中央本線`, `嘉手納線`） |

実サンプル（`line.json[0]`）：
```json
{
  "code": 1002,
  "id": 585,
  "name": "東海道新幹線",
  "name_kana": "とうかいどうしんかんせん",
  "station_size": 17,
  "company_code": 3,
  "closed": false,
  "color": "#0000FF"
}
```

### 2.3 `json/line/{line_code}.json`（スキーマ：`line_detail.schema.json`）
路線1件ごとの詳細オブジェクト（全636ファイル）。`line.json` の全プロパティに加え以下を持つ：

| キー名 | JSON型 | 必須 | 内容 |
| :--- | :--- | :---: | :--- |
| `station_list` | `object[]` | ○ | **原則として駅メモ実装と同じ並び順**の駅オブジェクト配列（`minItems: 1`）。要素は `station.json` の全キー＋下記 `numbering` を持つ |
| `station_list[].numbering` | `string[] \| null` | × | 駅ナンバリング配列（`minItems: 1`, `uniqueItems: true`）。全11,106件中 **5,904件**に存在 |

- **整合性実測（`v20261225`）**：
  - `station.json` の `(station.code, lineCode)` 総ペア数：**11,106**
  - `json/line/*.json` の `(station.code, line.code)` 総ペア数：**11,106**（差分 **0件**）
  - `register.csv` の総行数：**11,106**（差分 **0件**、`register.csv` の `index - 1` と `station_list` の0始まり添字は全件 **完全一致（不一致0件）**）
  - 現役駅が登録された廃線（乗換駅など）：**25路線**（34廃線のうち）
  - 廃駅が登録された現役路線：**179駅×路線**（`closed=true` の駅が現役路線に混在）
  - 廃線を代表路線（`lines[0]`）に持つ現役駅：**70駅**

### 2.4 `json/polyline/{line_code}.json`（スキーマ：`polyline.schema.json`）
GeoJSON `FeatureCollection` 形式（全634ファイル、`additionalProperties: false`）。

| パス | JSON型 | 必須 | 説明 |
| :--- | :--- | :---: | :--- |
| `type` | `string` | ○ | 固定値 `"FeatureCollection"` |
| `properties.name` | `string` | ○ | 路線名 |
| `properties.north` / `south` / `east` / `west` | `number` | ○ | **路線全体**のバウンディングボックス（全634ファイルで実座標 min/max と `1e-6` 以内で一致） |
| `features` | `object[]` | ○ | 分岐・上下線別セグメントの配列（`minItems: 1`）。合計 **1,605セグメント**（平均2.53 / 最大57：`11311.json` JR中央本線） |
| `features[].type` | `string` | ○ | 固定値 `"Feature"` |
| `features[].properties.start` | `string` | ○ | 始点ノード識別タグ（他セグメントとの接続表現。例：`"三島"`） |
| `features[].properties.end` | `string` | ○ | 終点ノード識別タグ（例：`"名古屋"`。環状・折返し等で `start == end` は **6セグメント**） |
| `features[].geometry.type` | `string` | ○ | 固定値 `"LineString"` |
| `features[].geometry.coordinates` | `number[][]` | ○ | **`[lng, lat]`（経度, 緯度）の順**。`minItems: 2`。`112 <= lng <= 160`, `20 <= lat <= 60`。合計 **411,384点**（1セグメントあたり 2〜5,096点） |

**ポリライン欠損路線（2件、ともに廃線）**：
- `code: 99349`（`id: 623`）鉄道院中央本線（`station_size: 1`, `closed: true`）
- `code: 99929`（`id: 619`）嘉手納線（`station_size: 3`, `closed: true`）

実サンプル（`json/polyline/1002.json` 抜粋）：
```json
{
  "type": "FeatureCollection",
  "features": [
    {
      "type": "Feature",
      "geometry": {
        "type": "LineString",
        "coordinates": [[138.91395, 35.12741], [138.91367, 35.12736], "...計3,113点..."]
      },
      "properties": { "start": "三島", "end": "名古屋" }
    }
  ],
  "properties": {
    "name": "東海道新幹線",
    "north": 35.68296,
    "south": 34.68671,
    "east": 139.76811,
    "west": 135.49782
  }
}
```

### 2.5 参考：`src/company.csv`（`out/main/` 非同梱）
リポジトリ直下の `src/company.csv`（182事業者）に、全 `company_code`（使用中169種・欠損0件）の名称が存在する：
- ヘッダ：`code,rail_code,name,name_kana,name_formal,name_short,company_url,type,closed`
- 例：`3,11,JR東海,ジェイアールトウカイ,東海旅客鉄道株式会社,JR東海,...`
- **注意**：`out/main/json.zip` にも `csv.zip` にも**同梱されていない**。

---

## 3. `docs/01` スキーマとの1対1マッピング表

> [!NOTE]
> **キー採用方針（確定）**
> 公式Wiki `ids.md` により、**`code` はバージョン間で値が変わりうる（非定常）**のに対し、**`id` はバージョン間で一貫性が保証される（定常）**。
> そのため `stations` / `lines` および `user.db` の主キー・論理キーには **`id`（`TEXT`: `id.toString()`、過去の文字列ID履歴も考慮）** を採用し、カラム名を `station_id` / `line_id` へ統一する。マスタ側のみ補助列 **`source_code`（`TEXT`: `code.toString()`）** を保持する。

### 3.1 `db_metadata`
| `docs/01` カラム | 型 | 取得元 / 導出式 | 備考 |
| :--- | :--- | :--- | :--- |
| `id` | INTEGER PK | 固定値 `1` | シングルトン |
| `version_tag` | TEXT NOT NULL | `"v" + latest_info.version`（例：`"v20261225"`） | `latest_info.json` 由来 |
| `extra_version_tag` | TEXT NULL | `main` のみ時 `NULL` / `extra` 込み時 `"v" + latest_info_extra.version` | §6 参照 |
| `source_repo` | TEXT NOT NULL | 固定値 `"Seo-4d696b75/station_database"` | |
| `license_summary` | TEXT NOT NULL | CC BY-SA 4.0＋出典（駅データ.jp、【駅メモ！】駅の思い出、国土数値情報、`extra` 時は wikipedia - 日本の廃止鉄道路線）＋免責（正確性非保証・生命安全用途禁止） | `LICENSE.md` 準拠（確定）。生成文字列は `DbMetadata.licenseSummary(includeExtra)` |
| `station_count` | INTEGER NOT NULL | `stations` の `is_ekimemo_active == 1` 件数 | `v20261225` では `9372`（現実の廃駅385件含む） |
| `extra_station_count` | INTEGER NOT NULL | `stations` の `is_ekimemo_active == 0` 件数 | `main` のみ時 `0` / `extra` 込み時 `2067` |
| `line_count` | INTEGER NOT NULL | `lines` の総件数（または `is_ekimemo_active == 1` 件数） | `main`: `636` / `extra` 込み総数: `860` |
| `updated_at` | INTEGER NOT NULL | オンライン更新時は構築Epoch ms／シードDB時は対象リリース固定時刻 | F-Droid再現ビルド対策 |

### 3.2 `lines`（元データ：`json/line.json` + `json/line/{code}.json` + `src/company.csv`）
| `docs/01` カラム | 型 | 取得元 / 導出式 | 備考 |
| :--- | :--- | :--- | :--- |
| `line_id` | TEXT PK | `line.id.toString()` | 定常IDを採用（確定） |
| `source_code` | TEXT NOT NULL | `line.code.toString()` | CSV解決・デバッグ・ポリライン紐付け用補助列 |
| `name` | TEXT NOT NULL | `line.name` | |
| `name_kana` | TEXT NOT NULL | `line.name_kana` | ひらがな＋一部記号 |
| `company_name` | TEXT NULL | `v{version}/src/company.csv`（ベストエフォート取得）を `line.company_code` で JOIN | 取得失敗・コード欠損（`main` 4路線 / `extra` +72路線）時は `NULL` |
| `color_hex` | TEXT NULL | `line.color`（`^#[0-9A-F]{6}$` に一致すればそのまま、欠損時は `NULL`） | `main` 欠損 209/636（`extra` 218/224）。描画時にライト `#546E7A` / ダーク `#90A4AE` へフォールバック |
| `is_ekimemo_active` | INTEGER NOT NULL | `main` のみ時 `1` / `extra` 時 `if (line.extra) 0 else 1` | **`1`: 駅メモ収録 / `0`: `extra` 独自追加** |
| `active_station_count` | INTEGER NOT NULL | `line_detail.station_list.count { (!it.extra) && !it.closed }` | `main` には `extra` キーがないため `it.extra == false` 扱い。`extra` 込み時は **必ず `!it.extra && !it.closed`**（§6-4 参照） |
| `sort_order` | INTEGER NOT NULL | `line.json` 配列の0始まりインデックス | 配列順をそのまま保持 |

### 3.3 `stations`（元データ：`json/station.json`）
| `docs/01` カラム | 型 | 取得元 / 導出式 | 備考 |
| :--- | :--- | :--- | :--- |
| `station_id` | TEXT PK | `station.id.toString()` | 定常IDを採用（確定） |
| `source_code` | TEXT NOT NULL | `station.code.toString()` | CSV解決・デバッグ用補助列 |
| `group_code` | TEXT NULL | 常に `NULL` | 実データ不在（将来互換用に列維持） |
| `name` | TEXT NOT NULL | `station.name` | 重複なし（例：`福島(福島)`） |
| `name_kana` | TEXT NOT NULL | `station.name_kana` | カタカナ0件 |
| `search_text` | TEXT NOT NULL | 正規化(`name`) + `" "` + 正規化(`original_name` 異なる場合) + `" "` + 正規化(`name_kana`) | `original_name` も含める（確定）。路線検索は `name_formal` も対象 |
| `lat` | REAL NOT NULL | `station.lat` | WGS84・小数点以下最大6桁 |
| `lng` | REAL NOT NULL | `station.lng` | WGS84・小数点以下最大6桁 |
| `prefecture_code` | INTEGER NOT NULL | `station.prefecture` | JIS X 0401（1〜47） |
| `is_ekimemo_active` | INTEGER NOT NULL | `main` のみ時 `1` / `extra` 時 `if (station.extra) 0 else 1` | `1`: `out/main/` 収録（現実の廃駅385件含む・駅メモ上有効） / `0`: `out/extra/` 独自追加 |
| `is_real_closed` | INTEGER NOT NULL | `if (station.closed) 1 else 0` | `main`: `1`=385 / `0`=8,987、`extra` 独自追加: `1`=2,066 / `0`=1（§6-4 参照） |
| `primary_line_id` | TEXT NOT NULL | `lineIdByCode[station.lines[0]].toString()` | **注意**：`station.code / 100 != lines[0]` の駅が92駅あるため `code` からの逆算禁止 |
| `primary_line_name` | TEXT NOT NULL | `lineByCode[station.lines[0]].name` | `line.json` ルックアップ必須 |
| `line_count` | INTEGER NOT NULL | `station.lines.size`（`extra` 併用時に `main` 一致させる場合は `extra == false` のみカウント） | `>= 1`（§6-5 参照） |
| `ekimemo_attr` | TEXT NULL | `station.attr` をホワイトリスト検証して enum名へ変換（`eco`→`ECO` / `heat`→`HEAT` / `cool`→`COOL` / `unknown`→`UNKNOWN`、未知値・欠損は `NULL`） | **表示目的に限り解禁**（ゲームロジック対象外）。`out/main/` の駅のみ保存し、`extra == true` 駅は常に `NULL`。`NULL`（未取込）と `UNKNOWN`（main廃駅385件）を区別する。スキーマv3（`MIGRATION_2_3`） |

### 3.4 `station_lines`（元データ：`json/station.json` の `lines[]` ＋ `json/line/{code}.json` の `station_list[]`）
| `docs/01` カラム | 型 | 取得元 / 導出式 | 備考 |
| :--- | :--- | :--- | :--- |
| `station_id` | TEXT PK(複合) | `station.id.toString()` | `stations.station_id` |
| `line_id` | TEXT PK(複合) | `lineIdByCode[lineCode].toString()` | `lines.line_id` |
| `display_order` | INTEGER NOT NULL | `station.lines.indexOf(lineCode)`（`0, 1, 2, ...`） | `0` が代表路線。配列順をそのまま保持 |
| `order_in_line` | INTEGER NOT NULL | `line_detail.station_list` 内の0始まりインデックス（`0, 1, 2, ...`） | `main` では `register.csv` の `index - 1` と全11,106件一致 |

### 3.5 `line_polylines`（元データ：`json/polyline/{line_code}.json`）
| `docs/01` カラム | 型 | 取得元 / 導出式 | 備考 |
| :--- | :--- | :--- | :--- |
| `id` | INTEGER PK AUTOINCREMENT | SQLite自動採番 | |
| `line_id` | TEXT NOT NULL | `lineIdByCode[fileLineCode].toString()` | ファイル名は `line.code`（`source_code`）ベース。廃線2路線（`99349`, `99929`）は行0件（正常系スキップ） |
| `segment_index` | INTEGER NOT NULL | `features` 配列の0始まりインデックス（`0, 1, ...`） | |
| `encoded_coords` | TEXT NOT NULL | §4 のルールで `feature.geometry.coordinates` を変換 | `main` 1,605セグメント **約 1.37 MiB** / `extra` 1,918セグメント **約 1.58 MiB**。Roomパラメータバインド必須 |
| `min_lat` | REAL NOT NULL | `feature.geometry.coordinates.minOf { it[1] }` | **セグメント単位で再計算**（親 `properties` は路線全体） |
| `max_lat` | REAL NOT NULL | `feature.geometry.coordinates.maxOf { it[1] }` | 同上 |
| `min_lng` | REAL NOT NULL | `feature.geometry.coordinates.minOf { it[0] }` | 同上 |
| `max_lng` | REAL NOT NULL | `feature.geometry.coordinates.maxOf { it[0] }` | 同上 |

### 3.6 導出式まとめ（確定版）
- **`is_ekimemo_active`**：`main` のみは常に `1`。`extra` 読み込み時は `if (item.extra) 0 else 1`。
- **`is_real_closed`**：`if (station.closed) 1 else 0`。
- **`color_hex`**：`line.color?.takeIf { Regex("^#[0-9A-F]{6}$").matches(it) }`（欠損時は `NULL` 保存、描画時にライト `#546E7A` / ダーク `#90A4AE` へフォールバック）。
- **`display_order` / `order_in_line` / `sort_order`**：いずれも元JSON配列の0始まり添字をそのまま保持。
- **`ekimemo_attr`**：`main` 駅は `attr` のホワイトリスト変換（未知値・欠損は `NULL`）、`extra` 独自駅は常に `NULL`。表示目的のみに使用する。

---

## 4. ポリラインの実座標形式と Google Encoded Polyline 変換ルール

### 4.1 座標形式の実測結果
- **座標順序**：GeoJSON 規約どおり **`[lng, lat]`（経度, 緯度）**。全411,384点が日本域バウンディングボックス（`112 <= lng <= 160`, `20 <= lat <= 60`）内に収まることを確認済み。
- **小数精度**：全411,384点の最大小数桁数は **5桁**（`1e-5` 度 ≒ 赤道で約1.11m）。
- **誤差実測**：`round(value * 1e5) / 1e5` での往復誤差は `lat = 0.0`, `lng = 0.0`（現行 `v20261225` では**完全可逆・ロスレス**）。
- **文字種**：出力文字コードは ASCII `63..126`（`?`〜`~`）。**バックスラッシュ `\` を含む**（`"`・`'` は非含有だが、SQLite 保存時は必ず Room のパラメータバインドを使用し、文字列連結SQLを禁止すること）。

### 4.2 Google Encoded Polyline（precision = `1e5`）変換アルゴリズム
**重要：入力 `[lng, lat]` から `[lat, lng]` へ順序を入れ替えてエンコードする。**

1. `prevLat = 0`, `prevLng = 0` で初期化する。
2. `coordinates` の各要素 `[lng, lat]` について：
   - `e5Lat = Math.round(lat * 1e5).toInt()`
   - `e5Lng = Math.round(lng * 1e5).toInt()`
   - 差分 `dLat = e5Lat - prevLat`, `dLng = e5Lng - prevLng` を算出する。
   - `dLat`, `dLng` の**この順**で `encodeSigned(value)` を呼び出し、出力文字列へ連結する：
     1. 符号ビット展開：`var v = if (value < 0) (value shl 1).inv() else (value shl 1)`
     2. `while (v >= 0x20)`：下位5ビットを取り出し `0x20` をORして `+ 63` したASCII文字を追記し、`v = v ushr 5`
     3. 残り `v + 63` のASCII文字を追記
   - `prevLat = e5Lat`, `prevLng = e5Lng` に更新する。

### 4.3 検証済み変換サンプル（`json/polyline/1002.json` `features[0]` 先頭5点）
- 入力（GeoJSON `[lng, lat]`）：
  `[[138.91395, 35.12741], [138.91367, 35.12736], [138.91156, 35.12702], [138.90782, 35.1264], [138.90698, 35.12625]]`
- 出力（Google Encoded Polyline `1e5`, `[lat, lng]` 順）：
  `iykuEesznYHv@bAdLzBjV\fD`
- デコード往復検証：入力5点と完全一致（誤差 `0.0`）。

### 4.4 セグメント取り扱い注意
- `properties.north/south/east/west` は**路線全体のBBox**であり、分岐が多い路線（例：JR中央本線 57セグメント）では個別セグメントの可視領域カリングに不向き。**`line_polylines.min_lat/max_lat/min_lng/max_lng` は必ず各 `feature.geometry.coordinates` から個別算出する**。
- `features[].properties.start` / `end` は接続グラフ端点タグであり、`start == end` のループ区間が6件存在する（描画上は通常の折れ線として扱えばよい）。

---

## 5. 確定済み事項と残課題リスト

Phase 0 調査で抽出した論点のうち、#1〜#9, #11 は確定済み（`docs/00, 01, 02, 03, 04, 05, AGENTS.md, SKILL.md` へ反映済み）。残課題・注記のみ整理する。

- **確定済み**：
  - `station_id` / `line_id` に定常 `id`（`TEXT`）、マスタのみ `source_code`（`TEXT`: `code`）。
  - `is_ekimemo_active` は `1`: `out/main/` / `0`: `out/extra/` 独自追加（`is_real_closed` は `closed`）。
  - `group_code` は常に `NULL`。
  - `company_name` は `v{version}/src/company.csv` をベストエフォート取得し JOIN（失敗・欠損時は `NULL`）。
  - `color_hex` 欠損は `NULL` 保存＋UI側フォールバック（ライト `#546E7A` / ダーク `#90A4AE`）。
  - ポリライン欠損2路線は正常系スキップ。
  - アーカイブ形式は `out/main/json.zip`（および `extra` 時 `out/extra/json.zip`）＋ `ZipInputStream`。
  - ライセンスは `CC BY-SA 4.0` を採用。
  - `sort_order` / `display_order` / `order_in_line` は配列0始まり順、`search_text` に `original_name`（路線検索は `name_formal`）を含める。
- **未確定／参考注記（実装時は推測で仕様を広げない）**：
  - `lines.sort_order` および `station.json` の `lines[]` 順序は公式Wiki・スキーマ上の意味保証がない（配列順をそのまま保持）。
  - `station.id` は過去に `v20250430` で16進6桁文字列→整数へ変更された履歴あり（`TEXT` 型にして耐性確保）。
  - 未マッピング項目（`station.open_date`/`closed_date`/`postal_code`/`address`/`voronoi`, `line.symbol`/`closed_date`/`company_code`, `line_detail.station_list[].numbering`）は保持対象外（ただし `name_formal` は `lines.name_formal` へ保存し路線検索対象とする。スキーマv2。`station.attr` は表示目的に限り `stations.ekimemo_attr` へ保存する。スキーマv3）。
  - 駅座標の0.5m未満近接グループ有無は未計測（完全一致座標は `v20261225` で0グループ、`:core:engine` のクラスタリングで対応）。

---

## 6. Phase 0-b：`out/extra/` 構造差分調査結果（`v20261225` 実測）

### 6.1 `latest_info.extra.json` のURL・構造・配信ヘッダ
- **URL**：`https://raw.githubusercontent.com/Seo-4d696b75/station_database/main/latest_info.extra.json`
- **実測サイズ**：`45 B`
- **実測レスポンス**：
  ```json
  {
    "version": 20261225,
    "size": 6847817
  }
  ```
- **キー構造**：`latest_info.json` と完全同一（`version: integer`, `size: integer`）。
- **実測HTTPヘッダ**：HTTP/2 200、`content-type: text/plain; charset=utf-8`、`cache-control: max-age=300`、`etag: "6844d7311539e4acd0d6bc1c8b6d15bf39a386ce1e2c2b4a96246a069b3dcda5"`、`via: 1.1 varnish`（Fastly CDN・GitHub REST API レート制限非計上）。

### 6.2 `out/extra/json.zip` のタグ固定URL・サイズ・内部構造
- **タグ固定URL**：`https://raw.githubusercontent.com/Seo-4d696b75/station_database/v{version}/out/extra/json.zip`
- **実測HTTPヘッダ**：HTTP/2 200、`content-type: application/zip`、`content-length: 6847817`（**約 6.53 MiB**、`out/main/json.zip` 5,572,906 B 比 **+1,274,911 B / +1.22 MiB**）、`etag: "8a1786353645e0481bccb5913766d78df819754402609c29b5584b0b08dd324f"`、`cache-control: max-age=300`。
- **内部ディレクトリ構造（計1,725エントリ）**：`out/main/json.zip` と同じ **`json/` プレフィックス配下**。
  - `json/station.json`（1件、6,265,154 B）
  - `json/line.json`（1件、176,220 B）
  - `json/line/*.json`（860ファイル、`main` + 224）
  - `json/polyline/*.json`（858ファイル、`main` + 224）
  - `json/tree.json` / `json/delaunay.json`（各1件、不使用）

### 6.3 `extra` 独自要素の厳密な識別方法・衝突検証
- **`out/extra/schema/` 差分（`station.schema.json` / `line.schema.json` / `line_detail.schema.json`）**：
  - 全3スキーマに **必須booleanフィールド `extra`** が追加されている：
    - `extra: false`：駅メモに登録済み（`out/main/` 収録 → **`is_ekimemo_active = 1`**）
    - `extra: true`：独自追加された廃駅・廃線（`out/extra/` のみ → **`is_ekimemo_active = 0`**）
  - `station.schema.json` および `line_detail.schema.json` の `attr` が `required` から外れ、**`nullable: true`** へ変更（`extra: true` の駅では未定義）。
  - `polyline.schema.json` は `out/main/` と SHA 完全一致（`69520fa363`）。
- **実測一致検証（`v20261225`）**：
  - `station`：`main` 9,372件 / `extra` 総数 **11,439件**（`extra: false` = 9,372 / `extra: true` = **2,067**）。
    - `main` の `id` 集合と `extra` の `extra == false` の `id` 集合は**完全一致**。
    - `extra == true` の `id` 集合と `extra \ main` の差分集合は**完全一致**（予約範囲 `20000..22066` vs `main` `1..9420`）。
  - `line`：`main` 636件 / `extra` 総数 **860件**（`extra: false` = 636 / `extra: true` = **224**）。
    - `id` 集合の包含・差分は**完全一致**（予約範囲 `2000..2223` vs `main` `1..637`）。
  - **衝突・値変化検証（共通 `id`）**：
    - `station`：`code` 衝突 **0**、`code` 変化 **0**、`name` 変化 **0**、座標等の他属性変化 **0**（`voronoi`・`extra` を除く）。ただし **`lines[]` のみ 670駅で変化**（下記参照）。
    - `line`：`code` 衝突 **0**、`station_size` のみ **48路線で変化**（廃駅・歴史的登録駅の追加による）。
  - **結論**：`out/extra/` 単体でも **`extra` フラグだけで `is_ekimemo_active` を100%厳密判定可能**。

### 6.4 `extra: true` 駅・路線・ポリラインのキー差異と欠損状況
- **`extra: true` 駅（2,067件）**：
  - `closed`：`true` **2,066件** / **`false` 1件（`id: 20747` 小名浜、`code: 9923406`）**。
    - ※重要：`is_ekimemo_active` の判定に `closed` を使ってはならず、必ず `extra` フラグを使用すること。また `active_station_count` は **`!it.extra && !it.closed`** で集計すること。
  - `attr`：**0 / 2,067件**（全件省略）。ETLでも `extra` 独自駅の `ekimemo_attr` は常に `NULL` とする。
  - `open_date`：1,732件 / `closed_date`：2,030件 / `postal_code`：2,067件 / `address`：2,067件。
  - `voronoi`：`Polygon` 2,062 / `LineString` 5。
  - 座標範囲：`lat 31.289472..45.403056`、`lng 129.620563..145.211389`（44都道府県）。
  - 所属路線：`extra: true` 駅のうち `extra: false` 路線を参照する駅 **202件**（全202件で `lines[0]` が `extra: false` 路線）。`extra: false` 駅のうち `extra: true` 路線を参照する駅 **658件**（ただし `lines[0]` が `extra: true` 路線になる駅は **0件**）。
- **`extra: true` 路線（224件）**：
  - `closed`：`true` **223件** / **`false` 1件（`id: 2063` 福島臨海鉄道、`code: 99234`）**。
  - `color`：**6 / 224件のみ**（**218件欠損**）。
  - `symbol`：**0 / 224件**。
  - `name_formal`：116件 / `closed_date`：223件。
  - `company_code`：152件（**72件欠損**）。存在する152件のコードはすべて `src/company.csv` に収録済み（未登録コード **0件**）。
- **`out/extra/` ポリライン全体（858ファイル）**：
  - **`extra: true` の224路線は全路線ポリラインあり**（欠損0件）。全体の欠損は `main` と同一の廃線2路線（`99349` 鉄道院中央本線, `99929` 嘉手納線）のみ。
  - 総セグメント数：**1,918**（`main` 比 +313）、総頂点数：**481,428**（`main` 比 +70,044）。
  - 座標形式・精度：全点 `[lng, lat]`・日本域内・最大小数5桁・`1e5` 往復誤差 **`0.0`**。
  - Google Encoded Polyline 総文字数：**1,652,421文字（約 1.58 MiB）**（`main` 比 +250,546文字）。

### 6.5 `main` と `extra` の重大な差分（`extra` 採用時の注意点）
実測で以下2点の差分が判明した：
1. **8つの `main` 路線に `extra: false`（駅メモ登録済み）駅が計12ペア追加登録されている**（`JR中央線(快速)` +1, `JR筑肥線(姪浜～西唐津)` +2, `東急東横線` +2, `名鉄三河線` +1, `名鉄小牧線` +1, `京王御陵線` +3, `横荘線` +1, `雄勝線` +1）。そのため `out/extra/` 単体で `!it.extra && !it.closed` を数えると `10,730` ペアとなり、`out/main/` の `10,718` ペアより12件多い。
2. **5駅で `lines[]` の並び順・先頭路線が `out/main/` と異なる**：
   - 例：`295 石狩沼田`（`main`: `[11113]` → `extra`: `[11112, 11113]`、`lines[0]` が変化）、`1389 桜木町`、`4022 博多`、`4405 山本(佐賀)`、`6796 高島町`。

### 6.6 ETL 構成の比較と確定方式（**案B確定**）
| 案 | 方式 | 通信量 | 実装複雑度 | `main` との完全整合 | 評価 |
| :--- | :--- | :---: | :---: | :---: | :--- |
| A | `out/extra/json.zip` を丸ごと1本取得し、`extra` フラグで `is_ekimemo_active` を振り分け | 約 6.53 MiB | 低 | △（8路線12ペア・5駅 `lines[]` に軽微差あり） | 不採用 |
| **B（確定）** | 同バージョンの `out/main/json.zip` と `out/extra/json.zip` の**2本を取得**し、**`out/main/` を正本**として `extra == true` の駅・路線・該当ポリラインのみを追加取込 | 約 11.84 MiB | 中 | **◎（完全一致）** | **採用** |
| C（非推奨） | 端末内 `station.db`（`main`）を保持したまま `out/extra/json.zip` を差分マージ | 約 6.53 MiB | 高 | ○ | 不採用 |

- **確定仕様（案B）**：
  - `out/main/json.zip` を正本として `stations` / `lines` / `station_lines` / `line_polylines` を構築し、`active_station_count` は `out/main/` 基準で `!it.closed` を集計、`is_ekimemo_active` は `1` とする。
  - `out/extra/json.zip` からは **`extra == true` の駅・路線・該当ポリラインのみ**を追加取込し、`is_ekimemo_active = 0` を設定する（**必ず `closed` ではなく `extra` フラグで判定**。`extra: true` 駅・路線には `closed: false` が各1件存在するため）。
  - `extra` 独自駅が `main` 路線を参照する `station_lines`（202駅）等の扱いは `main` 側の `active_station_count`・`primary_line_id`・`line_count` を一切変化させないこと。
  - `includeExtraDataset` を `true → false` に戻す際は、部分 `DELETE` ではなく `out/main/json.zip` から `station_staging.db` をクリーン再構築してアトミック置換する。
