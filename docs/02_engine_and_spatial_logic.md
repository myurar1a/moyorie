# 02. 空間インデックス・距離計算・ボロノイ・検索エンジン設計（`:core:engine`）（確定版）

`:core:engine` は Android 依存ゼロの Pure Kotlin JVM モジュールとして実装し、全ロジックを高速な単体テストで網羅する。

## 1. インメモリ空間インデックス（`StationSpatialGrid`）
約1万駅に対する高頻度（最短1秒/0.2秒ごと）の判定で SQLite I/O を行わないため、DBロードまたはDB更新スワップ完了時にメモリ上へ不変スナップショット `StationCatalogSnapshot` を構築し、`StateFlow` として共有する。

- **格子サイズ**：`CELL_SIZE_DEG = 0.05°`（日本域 `lat 20.0..46.5`, `lng 122.0..154.5`、1セル約 5.5km × 4.5km）。スパースな `(latCell shl 16) or lngCell` のビットパック `Long` マップで保持（メモリ総量約 1.2 MB）。
- **インデックス分離**：
  - `activeGrid`：`isEkimemoActive == true` の駅のみ。**最寄り駅判定・周辺駅抽出・ボロノイ・通知・自動塗りつぶしは常にこちらのみ参照する**。
  - `inactiveGrid`：`isEkimemoActive == false`（`out/extra/` 独自追加）の駅のみ。「高度な設定」→「駅メモ未登録の廃駅・廃線を地図に表示」（`showExtraClosedStations`）ON時の地図ピン参考描画専用。
- **k-NN（近い順N駅）探索**：
  - 現在地セル `(cx, cy)` から正方形リング半径 `r = 0, 1, 2...` で拡大走査し、サイズ $N$ の最大ヒープを保持。
  - 次のリング境界までの最短下界距離がヒープ内 $N$ 位の距離を超えた時点で Early Exit。下界係数は判定距離のメートル/度を下回る保守値（110,574 m/度）で、実距離系では経度方向に $\cos\phi$ を掛け、ゲーム仕様（$\cos$ 補正なし、経度1度 = 判定距離 111,195m）では掛けない。どちらの場合も下界が真の判定距離を超えることはなく、誤った枝刈りは起きない。
  - リング上限（`r = 30` ≒ 約150km）到達時は全有効駅線形走査へフォールバック。

## 2. 距離計算エンジン（`DistanceCalculator` Strategy パターン）
距離は**判定距離**と**実距離**の二重化で扱う（`DistanceCalculators.judgmentForMode` / `realDistanceForMode`）。

| `distanceMode` | 判定距離（最寄り判定・並び順・検索の近さ順） | 実距離（表示・半径フィルタ・通知） |
|---|---|---|
| `EKIMEMO_GAME`（既定。旧 `SIMPLE_APPROX` は `effective` でこれ扱い） | ゲーム仕様（§2.1） | 簡易近似（§2.2） |
| `GEODESIC_VINCENTY`（精密） | Vincenty（§2.3） | Vincenty（判定と同一） |

`NearbyStation.distanceMeters` は判定距離、`displayDistanceMeters` は実距離。判定距離をユーザーへ実距離として表示してはならない。

### 2.1 `EkimemoGameDistanceCalculator`（ゲーム仕様：経緯度ユークリッド）
駅メモの最寄り判定は、緯度経度をそのまま平面座標とみなしたユークリッド距離で行われる。$\cos\theta$ 補正は**ない**。
- $R = 6,371,000.0\text{ m}$
- $d = R \cdot \sqrt{(\phi_2-\phi_1)^2 + (\lambda_2-\lambda_1)^2}$（角度はラジアン）
- 東西方向の隔たりは実距離の $1/\cos\phi$ 倍（東京付近で約1.23倍）に膨らむため、実距離で近い東の駅より、少し遠い北の駅が最寄り1位になることがある。これがゲーム挙動の再現であり、バグではない。

### 2.2 `SimpleApproxDistanceCalculator`（簡易近似：実距離の表示用）
中点緯度 $\phi_m = (\phi_1 + \phi_2) / 2$ の $\cos\theta$ 補正を用いた平面直角近似（高速）。ゲーム仕様モードの実距離（表示・半径・通知）に使う。判定には使わない。
- $R = 6,371,000.0\text{ m}$
- $\Delta x = R \cdot (\lambda_2 - \lambda_1) \cdot \cos(\phi_m)$, $\Delta y = R \cdot (\phi_2 - \phi_1)$, $d = \sqrt{\Delta x^2 + \Delta y^2}$

### 2.3 `GeodesicDistanceCalculator`（精密計算モード：WGS84 Vincenty法）
- WGS84 楕円体（$a = 6,378,137.0\text{ m}$, $f = 1/298.257223563$）に基づく Vincenty 逆算公式（収束閾値 `1e-12`、最大100回反復）。
- 対蹠点等で非収束時は Haversine 公式（$R = 6,371,008.8\text{ m}$）へフォールバック。

## 3. 周辺駅抽出ロジック（`NearbyStationResolver`）
- 抽出基準設定（`COUNT` / `RADIUS` / `BOTH`）に従い抽出。`COUNT` はプリセットおよびカスタム駅数入力に対応。
- **並び順は判定距離、半径フィルタは実距離**（§2の二重化）。東の駅が実距離では半径内でも、ゲーム仕様の判定距離が膨らむ理由だけで落とさない。
- **最寄り1位保証**：半径フィルタで周辺リストが0件になる遠隔地でも、最寄り1位駅は必ず先頭要素として別途解決・保持する。

## 4. 平面ボロノイ分割＆クリッピングエンジン（`VoronoiGenerator`）
ボロノイは**二重表示**に対応する。`VoronoiProjection.GAME_SPEC`（$\cos$ 補正なし投影、セル内の点のゲーム仕様最寄り＝母点）と `REAL_DISTANCE`（$\cos(\phi_0)$ 補正投影、実距離の最寄り＝母点）の両方を生成でき（`generateDual` は表示する側だけ生成）、表示可否・境界色は設定（`voronoiShowGameSpec` / `voronoiShowRealDistance` / `voronoiGameColorHex` / `voronoiRealColorHex`）で切り替える。最近傍・選択の強調とアクセス済み塗りは**判定モード側**のセルにのみ適用し（ゲーム仕様モードではゲーム仕様側、精密モードでは実距離側）、もう一方は設定色の境界線のみを重ね描く。
1. **母点抽出セット**：
   $$\text{Seeds} = \text{TopNStations}(\text{currentPos}, N_{\text{setting}}) \cup \text{ActiveStationsInRect}(\text{viewport} + \text{seed margin})$$
   - seed marginは通常+85%（クリップ+65%）とし、画面端の四角い境界を見せない。高密度で母点が450件を超える場合はmarginを+65%→+50%→+35%（クリップは連動して最小+20%）へ段階的に縮め、抑制（`ZoomOutSuppressed`）は+35%でも450件を超える場合のみとする。これにより抑制が始まるズーム水準は設計値（+35%/+20%）どおりに保たれる。
2. **安全弁＆デバウンス**：
   - カメラ移動は `debounce(150ms)` で間引き、`Dispatchers.Default` で非同期計算。
   - 広域ズームアウトにより `seeds.size > 450` または `viewportSpanLatDeg > 1.5°` の場合は生成をスキップし、`VoronoiResult.ZoomOutSuppressed` を返却。（※超遠方の離島駅等による投影歪みは実駅不在のため考慮対象外）
3. **局所平面投影と重複クラスタリング**：
   - 可視領域中心 $(\phi_0, \lambda_0)$ を基準にメートル座標 $(x, y)$ へ投影する。経度方向のスケールは投影種別で切り替える：ゲーム仕様は補正なし（スケール1.0、経緯度ユークリッドと一致）、実距離は $\cos(\phi_0)$ 補正（精密計算モード時は Vincenty との境界付近で微小差が生じ得る旨をUI注記）。
   - 投影距離 `0.5m` 未満の重複・同一座標駅（乗換同位置駅等）は1代表母点へクラスタリングし、所属する全駅IDを `memberStationIds` に保持する。閾値は投影後の距離で測るため、投影種別（ゲーム仕様／実距離）に追随する：
     ```kotlin
     data class VoronoiSeed(
         val clusterId: Int,
         val x: Double,
         val y: Double,
         val lat: Double,
         val lng: Double,
         val representativeStationId: String,
         val memberStationIds: Set<String>
     )
     ```
   - **最寄り駅ハイライト＆タップ判定**：`representativeStationId == nearestStationId` ではなく **`nearestStationId in seed.memberStationIds`** で判定し、同位置乗換駅でのハイライト漏れをゼロにする。地図上のピン・セルタップ時も `memberStationIds` を利用して該当複数駅を詳細候補として表示する。
4. **分割＆クリッピング**：
   - 巨大 Super-Triangle 上で Bowyer-Watson 法による Delaunay 三角形分割 → 外心連結 → Sutherland-Hodgman 法で「可視領域 + クリップマージン（通常+65%、高密度時は最小+20%）」矩形にクリッピング後、経緯度へ逆投影。

## 5. 駅名・読み仮名検索エンジン（`StationSearchNormalizer`）
- 正規化ルール：Unicode NFKC 正規化 → 空白・中黒(`・`)・ハイフン除去 → 英字小文字化 → カタカナをひらがなへ変換。長音符（`ー`）は読みの一部として除去しない（除去すると `カー` と `カ` 等が同一化する）。
- ランキング優先度：①駅名完全一致 → ②駅名/読み仮名 前方一致 → ③駅名部分一致 → ④読み仮名部分一致 → ⑤路線名（`name` / `name_kana` / `name_formal`）一致（同順位内は駅メモ収録駅 `is_ekimemo_active == 1` ＞ 現在地近傍順）。近さ順は判定距離（既定はゲーム仕様。精密モードでは呼び出し側が判定計算機を渡す）で、検索結果の距離を表示に使う場合は実距離で計算し直す。